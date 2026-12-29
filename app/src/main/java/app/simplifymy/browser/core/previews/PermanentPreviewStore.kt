package app.simplifymy.browser.core.previews

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Permanent on-disk preview vault backed by `filesDir/tab_previews/` and `filesDir/live_tab_previews/`.
 * NEVER uses `cacheDir` and NEVER auto-evicts saved tab previews from disk.
 */
class PermanentPreviewStore(private val context: Context) {

    private val savedDir: File by lazy { File(context.filesDir, "tab_previews").apply { mkdirs() } }
    private val liveDir: File by lazy { File(context.filesDir, "live_tab_previews").apply { mkdirs() } }
    private val faviconDir: File by lazy { File(context.filesDir, "tab_favicons").apply { mkdirs() } }

    private val _versions = MutableStateFlow<Map<String, Int>>(emptyMap())
    val versions: StateFlow<Map<String, Int>> = _versions.asStateFlow()

    private val memoryCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 10).toInt().coerceAtLeast(8 * 1024 * 1024)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun savedFile(previewKey: String): File = File(savedDir, "${safeKey(previewKey)}.webp")

    fun liveFile(tabId: String): File = File(liveDir, "${safeKey(tabId)}.webp")

    fun faviconFile(domain: String): File = File(faviconDir, "${sha256Short(domain.lowercase())}.png")

    fun hasSavedPreview(previewKey: String): Boolean {
        val file = savedFile(previewKey)
        return file.exists() && file.length() > 0L
    }

    /** Zero-IO synchronous cache lookup for instant 120fps card->fullscreen morph animations. */
    fun peekCachedSavedBitmap(previewKey: String): Bitmap? {
        val prefix = "$previewKey:"
        return memoryCache.snapshot().entries
            .filter { (k, v) -> k.startsWith(prefix) && !v.isRecycled }
            .maxByOrNull { it.value.width }
            ?.value
    }

    /** Zero-IO synchronous cache lookup for live tab thumbnails. */
    fun peekCachedLiveBitmap(tabId: String): Bitmap? {
        val prefix = "live_$tabId:"
        return memoryCache.snapshot().entries
            .filter { (k, v) -> k.startsWith(prefix) && !v.isRecycled }
            .maxByOrNull { it.value.width }
            ?.value
    }

    /** Populates memory cache when a thumbnail is fetched from Mozilla ThumbnailStorage. */
    fun putLiveMemoryCache(tabId: String, bitmap: Bitmap, targetWidthPx: Int = 480) {
        if (bitmap.isRecycled) return
        val bucket = widthBucket(targetWidthPx)
        memoryCache.put("live_$tabId:$bucket", bitmap)
    }

    suspend fun saveTabPreview(previewKey: String, bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
        val ok = writeBitmapAtomic(savedFile(previewKey), bitmap, MAX_SAVED_WIDTH_PX)
        if (ok) {
            evictMemoryPrefix(previewKey)
            bumpVersion(previewKey)
        }
        ok
    }

    suspend fun saveLivePreview(tabId: String, bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
        val ok = writeBitmapAtomic(liveFile(tabId), bitmap, MAX_SAVED_WIDTH_PX)
        if (ok) {
            evictMemoryPrefix("live_$tabId")
            bumpVersion("live_$tabId")
        }
        ok
    }

    suspend fun copyLiveToSaved(tabId: String, previewKey: String): Boolean = withContext(Dispatchers.IO) {
        val src = liveFile(tabId)
        if (!src.exists() || src.length() == 0L) return@withContext false
        val dst = savedFile(previewKey)
        val tmp = File(savedDir, "${safeKey(previewKey)}.tmp")
        val ok = runCatching {
            src.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
            true
        }.getOrElse {
            tmp.delete()
            false
        }
        if (ok) {
            evictMemoryPrefix(previewKey)
            bumpVersion(previewKey)
        }
        ok
    }

    suspend fun saveCroppedPreview(
        previewKey: String,
        source: Bitmap,
        leftNorm: Float,
        topNorm: Float,
        rightNorm: Float,
        bottomNorm: Float,
    ): Boolean = withContext(Dispatchers.IO) {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return@withContext false
        val left = (leftNorm.coerceIn(0f, 0.98f) * w).roundToInt().coerceIn(0, w - 1)
        val top = (topNorm.coerceIn(0f, 0.98f) * h).roundToInt().coerceIn(0, h - 1)
        val right = (rightNorm.coerceIn(0.02f, 1f) * w).roundToInt().coerceIn(left + 1, w)
        val bottom = (bottomNorm.coerceIn(0.02f, 1f) * h).roundToInt().coerceIn(top + 1, h)
        val rect = Rect(left, top, right, bottom)
        val cropped = Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height())
        try {
            saveTabPreview(previewKey, cropped)
        } finally {
            if (cropped !== source) cropped.recycle()
        }
    }

    suspend fun saveCustomImageFromUri(previewKey: String, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
        }.getOrNull()
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext false

        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, MAX_SAVED_WIDTH_PX)
        }
        val decoded = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull() ?: return@withContext false

        try {
            saveTabPreview(previewKey, decoded)
        } finally {
            decoded.recycle()
        }
    }

    suspend fun loadSavedPreview(previewKey: String, targetWidthPx: Int = 480): Bitmap? {
        val bucket = widthBucket(targetWidthPx)
        val cacheKey = "$previewKey:$bucket"
        memoryCache.get(cacheKey)?.takeUnless { it.isRecycled }?.let { return it }
        return withContext(Dispatchers.IO) {
            decodeScaled(savedFile(previewKey), bucket)?.also { memoryCache.put(cacheKey, it) }
        }
    }

    suspend fun loadSavedPreviewFull(previewKey: String): Bitmap? = withContext(Dispatchers.IO) {
        decodeScaled(savedFile(previewKey), MAX_SAVED_WIDTH_PX)
    }

    suspend fun loadLivePreview(tabId: String, targetWidthPx: Int = 480): Bitmap? {
        val bucket = widthBucket(targetWidthPx)
        val cacheKey = "live_$tabId:$bucket"
        memoryCache.get(cacheKey)?.takeUnless { it.isRecycled }?.let { return it }
        return withContext(Dispatchers.IO) {
            decodeScaled(liveFile(tabId), bucket)?.also { memoryCache.put(cacheKey, it) }
        }
    }

    suspend fun saveFavicon(domain: String, bitmap: Bitmap): String? = withContext(Dispatchers.IO) {
        if (domain.isBlank()) return@withContext null
        val file = faviconFile(domain)
        val tmp = File(faviconDir, "${file.name}.tmp")
        val ok = runCatching {
            FileOutputStream(tmp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            true
        }.getOrElse {
            tmp.delete()
            false
        }
        if (ok) file.absolutePath else null
    }

    suspend fun deleteSavedPreview(previewKey: String) = withContext(Dispatchers.IO) {
        savedFile(previewKey).delete()
        evictMemoryPrefix(previewKey)
        bumpVersion(previewKey)
    }

    suspend fun deleteLivePreview(tabId: String) = withContext(Dispatchers.IO) {
        liveFile(tabId).delete()
        evictMemoryPrefix("live_$tabId")
    }

    fun listSavedPreviewFiles(): List<File> =
        savedDir.listFiles { file -> file.isFile && file.name.endsWith(".webp") && file.length() > 0L }.orEmpty().toList()

    suspend fun importSavedPreviewBytes(fileName: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext false
        val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\')
        if (!cleanName.endsWith(".webp")) return@withContext false
        val safeKey = safeKey(cleanName.removeSuffix(".webp"))
        val target = File(savedDir, "$safeKey.webp")
        val tmp = File(savedDir, "$safeKey.tmp")
        val ok = runCatching {
            FileOutputStream(tmp).use { it.write(bytes) }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        }.getOrElse {
            tmp.delete()
            false
        }
        if (ok) {
            evictMemoryPrefix(safeKey)
            bumpVersion(safeKey)
        }
        ok
    }

    private fun writeBitmapAtomic(target: File, bitmap: Bitmap, maxWidthPx: Int): Boolean {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return false
        val scaled = if (bitmap.width > maxWidthPx) {
            val ratio = maxWidthPx.toFloat() / bitmap.width.toFloat()
            val targetHeight = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, maxWidthPx, targetHeight, true)
        } else {
            bitmap
        }
        val tmp = File(target.parentFile, "${target.name}.tmp")
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        return try {
            FileOutputStream(tmp).use { out ->
                scaled.compress(format, WEBP_QUALITY, out)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        } catch (_: Throwable) {
            tmp.delete()
            false
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    private fun decodeScaled(file: File, targetWidthPx: Int): Bitmap? {
        if (!file.exists() || file.length() == 0L) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, targetWidthPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    private fun evictMemoryPrefix(prefix: String) {
        val snapshot = memoryCache.snapshot()
        snapshot.keys.filter { it.startsWith("$prefix:") }.forEach { memoryCache.remove(it) }
    }

    private fun bumpVersion(key: String) {
        _versions.update { it + (key to (it[key] ?: 0) + 1) }
    }

    private fun widthBucket(widthPx: Int): Int = when {
        widthPx <= 200 -> 180
        widthPx <= 340 -> 320
        widthPx <= 520 -> 480
        else -> 720
    }

    private fun computeSampleSize(outWidth: Int, outHeight: Int, reqWidth: Int): Int {
        var inSampleSize = 1
        val maxDim = max(reqWidth, 1)
        if (outWidth > maxDim) {
            val halfWidth = outWidth / 2
            while (halfWidth / inSampleSize >= maxDim) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    companion object {
        const val MAX_SAVED_WIDTH_PX = 720
        private const val WEBP_QUALITY = 82

        fun previewKeyFor(normalizedUrl: String): String = "p_${sha256Short(normalizedUrl)}"

        private fun safeKey(raw: String): String = raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80)

        private fun sha256Short(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return bytes.take(12).joinToString("") { "%02x".format(it) }
        }
    }
}
