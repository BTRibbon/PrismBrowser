package app.simplifymy.browser.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class OAuthTokenResult(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSeconds: Long,
    val accountEmail: String?,
)

class OAuthFlowException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Pure Kotlin OAuth 2.0 Authorization Code + PKCE (`S256`) loopback client for Google Drive API.
 * Opens an ephemeral `127.0.0.1:<port>` listener, accepts the browser redirect, exchanges the
 * authorization code for `access_token` + `refresh_token`, and supports silent background refresh.
 */
object GoogleOAuthPkceClient {

    const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    const val USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v2/userinfo"
    const val REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"
    const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
    const val DEFAULT_SCOPES = "$DRIVE_APPDATA_SCOPE $EMAIL_SCOPE"

    private const val LOOPBACK_TIMEOUT_MS = 15 * 60 * 1000

    fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return base64UrlNoPadding(bytes)
    }

    fun generateState(): String {
        val bytes = ByteArray(18)
        SecureRandom().nextBytes(bytes)
        return base64UrlNoPadding(bytes)
    }

    /** RFC 7636 S256 code challenge (`BASE64URL-ENCODE(SHA256(ASCII(code_verifier)))`). */
    fun computeCodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return base64UrlNoPadding(digest)
    }

    private fun base64UrlNoPadding(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    class ActiveLoopbackSession internal constructor(
        val authUrl: String,
        private val redirectUri: String,
        private val state: String,
        private val codeVerifier: String,
        private val clientId: String,
        private val clientSecret: String,
        private val server: ServerSocket,
    ) {
        fun cancel() {
            runCatching { server.close() }
        }

        suspend fun awaitResult(onCallbackReceived: () -> Unit = {}): OAuthTokenResult = withContext(Dispatchers.IO) {
            try {
                val params = readCallbackParams(server)
                runCatching { onCallbackReceived() }
                val error = params["error"]
                if (!error.isNullOrBlank()) {
                    throw OAuthFlowException(
                        params["error_description"]?.takeIf { it.isNotBlank() } ?: "Google OAuth error: $error",
                    )
                }
                val returnedState = params["state"]
                if (returnedState != state) {
                    throw OAuthFlowException("Invalid OAuth state mismatch")
                }
                val code = params["code"]?.takeIf { it.isNotBlank() }
                    ?: throw OAuthFlowException("Missing authorization code")
                var lastIoError: IOException? = null
                var token: OAuthTokenResult? = null
                // One UI may briefly restrict background DNS/network while Chrome is foreground;
                // retry up to 180s so returning to PrismBrowser completes exchange seamlessly.
                for (attempt in 1..180) {
                    try {
                        token = exchangeCodeForTokens(
                            clientId = clientId,
                            clientSecret = clientSecret,
                            code = code,
                            codeVerifier = codeVerifier,
                            redirectUri = redirectUri,
                        )
                        break
                    } catch (io: IOException) {
                        lastIoError = io
                        if (attempt < 180) delay(1_000L)
                    }
                }
                val resolvedToken = token ?: throw (lastIoError ?: OAuthFlowException("Token exchange timed out"))
                val email = runCatching { fetchAccountEmail(resolvedToken.accessToken) }.getOrNull()
                resolvedToken.copy(accountEmail = email)
            } finally {
                runCatching { server.close() }
            }
        }
    }

    fun startLoopbackSession(
        clientId: String,
        clientSecret: String,
        scope: String = DEFAULT_SCOPES,
    ): ActiveLoopbackSession {
        val cleanId = clientId.trim()
        if (cleanId.isEmpty()) throw OAuthFlowException("Missing OAuth Client ID")
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = LOOPBACK_TIMEOUT_MS
        }
        val port = server.localPort
        val redirectUri = "http://127.0.0.1:$port/oauth2/callback"
        val verifier = generateCodeVerifier()
        val challenge = computeCodeChallenge(verifier)
        val state = generateState()
        val authUrl = buildString {
            append(AUTH_ENDPOINT).append('?')
            append("client_id=").append(enc(cleanId))
            append("&redirect_uri=").append(enc(redirectUri))
            append("&response_type=code")
            append("&scope=").append(enc(scope))
            append("&access_type=offline")
            append("&prompt=consent")
            append("&code_challenge=").append(enc(challenge))
            append("&code_challenge_method=S256")
            append("&state=").append(enc(state))
        }
        return ActiveLoopbackSession(
            authUrl = authUrl,
            redirectUri = redirectUri,
            state = state,
            codeVerifier = verifier,
            clientId = cleanId,
            clientSecret = clientSecret.trim(),
            server = server,
        )
    }

    private fun readCallbackParams(server: ServerSocket): Map<String, String> {
        while (true) {
            val socket = server.accept()
            socket.use { s ->
                s.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine().orEmpty()
                // Drain remaining request headers briefly
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val pathAndQuery = requestLine.split(' ').getOrNull(1).orEmpty()
                if (!pathAndQuery.startsWith("/oauth2/callback")) {
                    val notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    s.getOutputStream().write(notFound.toByteArray(Charsets.UTF_8))
                    s.getOutputStream().flush()
                    continue
                }
                val query = pathAndQuery.substringAfter('?', "")
                val params = LinkedHashMap<String, String>()
                query.split('&').forEach { pair ->
                    val idx = pair.indexOf('=')
                    if (idx > 0) {
                        val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                        val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                        params[k] = v
                    }
                }
                val ok = !params["code"].isNullOrBlank()
                val html = buildCompletionHtml(ok)
                val body = html.toByteArray(Charsets.UTF_8)
                val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                s.getOutputStream().write(resp.toByteArray(Charsets.UTF_8))
                s.getOutputStream().write(body)
                s.getOutputStream().flush()
                return params
            }
        }
    }

    private fun buildCompletionHtml(success: Boolean): String {
        val title = if (success) "Đã kết nối Google Drive!" else "Đăng nhập không thành công"
        val subtitle = if (success) {
            "Bạn có thể đóng thẻ này và quay lại PrismBrowser. Dữ liệu sẽ tự đồng bộ vào kho ẩn AppData."
        } else {
            "Vui lòng quay lại PrismBrowser và thử lại."
        }
        val color = if (success) "#0A84FF" else "#FF453A"
        val returnBtn = if (success) {
            """<a class="btn" href="prismbrowser://oauth-done">Quay lại PrismBrowser</a>"""
        } else ""
        val autoRedirect = if (success) {
            """<script>setTimeout(function(){window.location.href="prismbrowser://oauth-done";},180);</script>"""
        } else ""
        return """
            <!doctype html>
            <html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>PrismBrowser Sync</title>
            <style>
              body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#09090B;color:#F5F5F7;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;padding:24px;box-sizing:border-box}
              .card{max-width:420px;width:100%;background:rgba(255,255,255,0.08);border:1px solid rgba(255,255,255,0.14);border-radius:24px;padding:28px;text-align:center}
              .dot{width:14px;height:14px;border-radius:50%;background:$color;margin:0 auto 14px}
              h2{margin:0 0 10px;font-size:20px;font-weight:600}
              p{margin:0;font-size:14px;line-height:1.5;color:rgba(245,245,247,0.74)}
              .btn{display:inline-block;margin-top:20px;padding:12px 22px;border-radius:999px;background:#0A84FF;color:#fff;text-decoration:none;font-weight:600;font-size:14px}
            </style></head>
            <body><div class="card"><div class="dot"></div><h2>$title</h2><p>$subtitle</p>$returnBtn</div>$autoRedirect</body></html>
        """.trimIndent()
    }

    private fun exchangeCodeForTokens(
        clientId: String,
        clientSecret: String,
        code: String,
        codeVerifier: String,
        redirectUri: String,
    ): OAuthTokenResult {
        val form = buildString {
            append("client_id=").append(enc(clientId))
            if (clientSecret.isNotEmpty()) append("&client_secret=").append(enc(clientSecret))
            append("&code=").append(enc(code))
            append("&code_verifier=").append(enc(codeVerifier))
            append("&grant_type=authorization_code")
            append("&redirect_uri=").append(enc(redirectUri))
        }
        val json = postForm(TOKEN_ENDPOINT, form)
        val accessToken = json.optString("access_token").takeIf { it.isNotBlank() }
            ?: throw OAuthFlowException("Token endpoint did not return access_token")
        return OAuthTokenResult(
            accessToken = accessToken,
            refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() },
            expiresInSeconds = json.optLong("expires_in", 3600L),
            accountEmail = null,
        )
    }

    suspend fun refreshAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
    ): OAuthTokenResult = withContext(Dispatchers.IO) {
        val form = buildString {
            append("client_id=").append(enc(clientId.trim()))
            if (clientSecret.isNotBlank()) append("&client_secret=").append(enc(clientSecret.trim()))
            append("&refresh_token=").append(enc(refreshToken.trim()))
            append("&grant_type=refresh_token")
        }
        val json = postForm(TOKEN_ENDPOINT, form)
        val accessToken = json.optString("access_token").takeIf { it.isNotBlank() }
            ?: throw OAuthFlowException("Refresh endpoint did not return access_token")
        OAuthTokenResult(
            accessToken = accessToken,
            refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() } ?: refreshToken,
            expiresInSeconds = json.optLong("expires_in", 3600L),
            accountEmail = null,
        )
    }

    suspend fun fetchAccountEmail(accessToken: String): String? = withContext(Dispatchers.IO) {
        val conn = (URL(USERINFO_ENDPOINT).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            if (conn.responseCode in 200..299) {
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                JSONObject(text).optString("email").takeIf { it.isNotBlank() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun revokeToken(token: String) = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("$REVOKE_ENDPOINT?token=${enc(token)}").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            try {
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun postForm(endpoint: String, formBody: String): JSONObject {
        val bytes = formBody.toByteArray(Charsets.UTF_8)
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val errMsg = runCatching {
                    val o = JSONObject(body)
                    o.optString("error_description").ifBlank { o.optString("error") }
                }.getOrNull().orEmpty().ifBlank { "HTTP $code" }
                throw OAuthFlowException(errMsg)
            }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
