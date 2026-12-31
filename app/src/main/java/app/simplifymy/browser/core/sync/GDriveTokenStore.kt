package app.simplifymy.browser.core.sync

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secure token and metadata store for Google Drive `appDataFolder` sync.
 * Sensitive credentials (`clientSecret`, `accessToken`, `refreshToken`) are encrypted at rest
 * with an Android Keystore AES-256-GCM key before being written to SharedPreferences.
 */
class GDriveTokenStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun getOrCreateDeviceId(): String = synchronized(lock) {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "dev_${UUID.randomUUID().toString().take(12)}"
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        created
    }

    fun getDeviceName(): String =
        listOfNotNull(Build.MANUFACTURER?.trim(), Build.MODEL?.trim())
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" ")
            .ifBlank { "Android Device" }

    fun getClientId(): String = prefs.getString(KEY_CLIENT_ID, "").orEmpty()

    fun getClientSecret(): String = decrypt(prefs.getString(KEY_CLIENT_SECRET_ENC, null)).orEmpty()

    fun saveOAuthConfig(clientId: String, clientSecret: String) = synchronized(lock) {
        val cleanId = clientId.trim()
        val cleanSecret = clientSecret.trim()
        prefs.edit()
            .putString(KEY_CLIENT_ID, cleanId)
            .putString(KEY_CLIENT_SECRET_ENC, if (cleanSecret.isNotEmpty()) encrypt(cleanSecret) else null)
            .apply()
    }

    fun isConfigured(): Boolean = getClientId().isNotBlank()

    fun getAccessToken(): String? = decrypt(prefs.getString(KEY_ACCESS_TOKEN_ENC, null))?.takeIf { it.isNotBlank() }

    fun getRefreshToken(): String? = decrypt(prefs.getString(KEY_REFRESH_TOKEN_ENC, null))?.takeIf { it.isNotBlank() }

    fun getExpiresAtMs(): Long = prefs.getLong(KEY_EXPIRES_AT_MS, 0L)

    fun getAccountEmail(): String = prefs.getString(KEY_ACCOUNT_EMAIL, "").orEmpty()

    fun isSignedIn(): Boolean = !getRefreshToken().isNullOrBlank() || !getAccessToken().isNullOrBlank()

    fun saveTokens(
        accessToken: String,
        refreshToken: String?,
        expiresInSeconds: Long,
        accountEmail: String? = null,
    ) = synchronized(lock) {
        val expiresAt = System.currentTimeMillis() + (expiresInSeconds.coerceAtLeast(60L) - 60L) * 1000L
        val editor = prefs.edit()
            .putString(KEY_ACCESS_TOKEN_ENC, encrypt(accessToken))
            .putLong(KEY_EXPIRES_AT_MS, expiresAt)
        if (!refreshToken.isNullOrBlank()) {
            editor.putString(KEY_REFRESH_TOKEN_ENC, encrypt(refreshToken))
        }
        if (!accountEmail.isNullOrBlank()) {
            editor.putString(KEY_ACCOUNT_EMAIL, accountEmail.trim())
        }
        editor.putString(KEY_LAST_SYNC_ERROR, "")
        editor.apply()
    }

    fun clearTokens() = synchronized(lock) {
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN_ENC)
            .remove(KEY_REFRESH_TOKEN_ENC)
            .remove(KEY_EXPIRES_AT_MS)
            .remove(KEY_ACCOUNT_EMAIL)
            .remove(KEY_LAST_SYNC_ERROR)
            .apply()
    }

    fun getLastSyncAtMs(): Long = prefs.getLong(KEY_LAST_SYNC_AT_MS, 0L)

    fun getLastSyncSummary(): String = prefs.getString(KEY_LAST_SYNC_SUMMARY, "").orEmpty()

    fun getLastSyncError(): String = prefs.getString(KEY_LAST_SYNC_ERROR, "").orEmpty()

    fun getAppDataUsageBytes(): Long = prefs.getLong(KEY_APPDATA_USAGE_BYTES, 0L)

    fun getSettingsUpdatedAtMs(): Long = prefs.getLong(KEY_SETTINGS_UPDATED_AT_MS, 0L)

    fun setSettingsUpdatedAtMs(ts: Long) {
        prefs.edit().putLong(KEY_SETTINGS_UPDATED_AT_MS, ts).apply()
    }

    fun recordSyncSuccess(summary: String, appDataUsageBytes: Long, atMs: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putLong(KEY_LAST_SYNC_AT_MS, atMs)
            .putString(KEY_LAST_SYNC_SUMMARY, summary)
            .putString(KEY_LAST_SYNC_ERROR, "")
            .putLong(KEY_APPDATA_USAGE_BYTES, appDataUsageBytes.coerceAtLeast(0L))
            .apply()
    }

    fun recordSyncError(message: String) {
        prefs.edit().putString(KEY_LAST_SYNC_ERROR, message.take(280)).apply()
    }

    fun getRemoteChapterIds(): Set<String> =
        prefs.getStringSet(KEY_REMOTE_CHAPTER_IDS, emptySet()).orEmpty().toSet()

    fun setRemoteChapterIds(ids: Set<String>) {
        prefs.edit().putStringSet(KEY_REMOTE_CHAPTER_IDS, ids.toSet()).apply()
    }

    fun getLocallyEvictedChapterIds(): Set<String> =
        prefs.getStringSet(KEY_LOCALLY_EVICTED_CHAPTER_IDS, emptySet()).orEmpty().toSet()

    fun addLocallyEvictedChapterId(chapterId: String) = synchronized(lock) {
        val next = getLocallyEvictedChapterIds().toMutableSet()
        if (next.add(chapterId)) {
            prefs.edit().putStringSet(KEY_LOCALLY_EVICTED_CHAPTER_IDS, next).apply()
        }
    }

    fun removeLocallyEvictedChapterId(chapterId: String) = synchronized(lock) {
        val next = getLocallyEvictedChapterIds().toMutableSet()
        if (next.remove(chapterId)) {
            prefs.edit().putStringSet(KEY_LOCALLY_EVICTED_CHAPTER_IDS, next).apply()
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val enc = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + enc.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(enc, 0, combined, 1 + iv.size, enc.size)
            ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrElse {
            throw IllegalStateException("Keystore encryption failed: ${it.message}", it)
        }
    }

    private fun decrypt(stored: String?): String? {
        if (stored.isNullOrBlank()) return null
        if (!stored.startsWith(ENC_PREFIX)) return null
        return runCatching {
            val combined = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen !in 12..16 || combined.size <= 1 + ivLen) return@runCatching null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val data = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "prism_gdrive_sync_v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "prism_gdrive_sync_aes_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ENC_PREFIX = "v1:"

        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_CLIENT_SECRET_ENC = "client_secret_enc"
        private const val KEY_ACCESS_TOKEN_ENC = "access_token_enc"
        private const val KEY_REFRESH_TOKEN_ENC = "refresh_token_enc"
        private const val KEY_EXPIRES_AT_MS = "expires_at_ms"
        private const val KEY_ACCOUNT_EMAIL = "account_email"
        private const val KEY_LAST_SYNC_AT_MS = "last_sync_at_ms"
        private const val KEY_LAST_SYNC_SUMMARY = "last_sync_summary"
        private const val KEY_LAST_SYNC_ERROR = "last_sync_error"
        private const val KEY_APPDATA_USAGE_BYTES = "appdata_usage_bytes"
        private const val KEY_SETTINGS_UPDATED_AT_MS = "settings_updated_at_ms"
        private const val KEY_REMOTE_CHAPTER_IDS = "remote_chapter_ids"
        private const val KEY_LOCALLY_EVICTED_CHAPTER_IDS = "locally_evicted_chapter_ids"

        /**
         * Parses a Google Cloud Console OAuth 2.0 client JSON snippet (`"installed"`, `"web"`,
         * or flat `{"client_id": ..., "client_secret": ...}`). Returns `clientId to clientSecret`.
         */
        fun parseGoogleOAuthClientJson(raw: String): Pair<String, String>? {
            val trimmed = raw.trim().trimStart('\uFEFF')
            if (trimmed.isEmpty()) return null
            return runCatching {
                val root = JSONObject(trimmed)
                val target = root.optJSONObject("installed")
                    ?: root.optJSONObject("web")
                    ?: root
                val id = target.optString("client_id").ifBlank { target.optString("clientId") }.trim()
                val secret = target.optString("client_secret").ifBlank { target.optString("clientSecret") }.trim()
                if (id.isNotBlank() && id.contains('.')) id to secret else null
            }.getOrNull()
        }

        fun buildShareConfigJson(clientId: String, clientSecret: String): String =
            JSONObject()
                .put("client_id", clientId.trim())
                .put("client_secret", clientSecret.trim())
                .toString()
    }
}
