package app.simplifymy.browser.core.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ImageContextRequest(
    val id: Long,
    val imageUrl: String,
    val referer: String,
    val alt: String,
    val leftNorm: Float,
    val topNorm: Float,
    val widthNorm: Float,
    val heightNorm: Float,
    val naturalWidth: Int,
    val naturalHeight: Int,
    val previewBitmap: Bitmap?,
)

class ImageContextMenuController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val client: Client,
) {
    private val _activeRequest = MutableStateFlow<ImageContextRequest?>(null)
    val activeRequest: StateFlow<ImageContextRequest?> = _activeRequest.asStateFlow()

    @Volatile
    private var connectedPort: Port? = null
    private var seq = 0L

    fun attachExtension(extension: WebExtension) {
        extension.registerBackgroundMessageHandler(
            NATIVE_APP_NAME,
            object : MessageHandler {
                override fun onPortConnected(port: Port) {
                    connectedPort = port
                    Log.i(TAG, "Native port connected: $NATIVE_APP_NAME")
                }

                override fun onPortDisconnected(port: Port) {
                    if (connectedPort === port) connectedPort = null
                }

                override fun onPortMessage(message: Any, port: Port) {
                    connectedPort = port
                    val json = when (message) {
                        is JSONObject -> message
                        is String -> runCatching { JSONObject(message) }.getOrNull()
                        else -> null
                    } ?: return
                    if (json.optString("type") == "image_long_press") {
                        handleLongPress(json)
                    }
                }
            },
        )
    }

    private fun handleLongPress(json: JSONObject) {
        val url = json.optString("imageUrl").trim()
        val low = url.lowercase()
        if (url.isEmpty() || !(low.startsWith("http://") || low.startsWith("https://") || low.startsWith("data:image/"))) {
            return
        }
        Log.i(TAG, "image_long_press received: ${url.take(80)} (hasDataUrl=${json.optString("dataUrl").isNotEmpty()})")
        val referer = json.optString("referer").trim()
        val dataUrl = json.optString("dataUrl").trim()
        val initialBmp = decodeDataUrl(dataUrl)
        val reqId = ++seq
        val req = ImageContextRequest(
            id = reqId,
            imageUrl = url,
            referer = referer,
            alt = json.optString("alt").trim(),
            leftNorm = json.optDouble("left", 0.1).toFloat().coerceIn(-0.5f, 1.5f),
            topNorm = json.optDouble("top", 0.2).toFloat().coerceIn(-0.5f, 1.5f),
            widthNorm = json.optDouble("width", 0.8).toFloat().coerceIn(0.05f, 1.5f),
            heightNorm = json.optDouble("height", 0.4).toFloat().coerceIn(0.05f, 1.5f),
            naturalWidth = json.optInt("naturalWidth", 0),
            naturalHeight = json.optInt("naturalHeight", 0),
            previewBitmap = initialBmp,
        )
        _activeRequest.value = req

        if (initialBmp == null && url.startsWith("http")) {
            scope.launch(Dispatchers.IO) {
                val bytes = fetchImageBytes(url, referer) ?: return@launch
                val bmp = decodeScaledBitmap(bytes, 1440) ?: return@launch
                val cur = _activeRequest.value
                if (cur != null && cur.id == reqId) {
                    _activeRequest.value = cur.copy(
                        previewBitmap = bmp,
                        naturalWidth = if (cur.naturalWidth > 0) cur.naturalWidth else bmp.width,
                        naturalHeight = if (cur.naturalHeight > 0) cur.naturalHeight else bmp.height,
                    )
                } else {
                    bmp.recycle()
                }
            }
        }
    }

    fun dismiss() {
        _activeRequest.value = null
        scope.launch(Dispatchers.Main) {
            runCatching { connectedPort?.postMessage(JSONObject().put("type", "dismiss_image_menu")) }
        }
    }

    suspend fun downloadImageToGallery(req: ImageContextRequest): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanRef = req.referer.substringBefore('#')
            val rawBytes = if (req.imageUrl.startsWith("http")) {
                fetchImageBytes(req.imageUrl, cleanRef)
            } else null

            val ext: String
            val mime: String
            val outBytes: ByteArray
            if (rawBytes != null && rawBytes.isNotEmpty()) {
                val (detectedExt, detectedMime) = detectImageFormat(req.imageUrl, rawBytes)
                ext = detectedExt
                mime = detectedMime
                outBytes = rawBytes
            } else {
                val bmp = req.previewBitmap ?: error("Không tải được dữ liệu ảnh")
                val bos = java.io.ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 94, bos)
                ext = "jpg"
                mime = "image/jpeg"
                outBytes = bos.toByteArray()
            }

            val fileName = "Prism_${System.currentTimeMillis()}.$ext"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PrismBrowser")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Không tạo được tệp ảnh")
            resolver.openOutputStream(uri)?.use { it.write(outBytes) }
                ?: error("Không ghi được tệp ảnh")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            fileName
        }
    }

    suspend fun copyImageToClipboard(req: ImageContextRequest): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = req.previewBitmap ?: run {
                val bytes = fetchImageBytes(req.imageUrl, req.referer.substringBefore('#')) ?: return@runCatching false
                decodeScaledBitmap(bytes, 2048) ?: return@runCatching false
            }
            val uri = writeTempShareImage(bmp) ?: return@runCatching false
            withContext(Dispatchers.Main) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newUri(context.contentResolver, "Image", uri))
            }
            true
        }.getOrDefault(false)
    }

    suspend fun shareImage(req: ImageContextRequest): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = req.previewBitmap ?: run {
                val bytes = fetchImageBytes(req.imageUrl, req.referer.substringBefore('#')) ?: return@runCatching false
                decodeScaledBitmap(bytes, 2048) ?: return@runCatching false
            }
            val uri = writeTempShareImage(bmp) ?: return@runCatching false
            withContext(Dispatchers.Main) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, "Chia sẻ ảnh").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            true
        }.getOrDefault(false)
    }

    private fun writeTempShareImage(bitmap: Bitmap): Uri? = runCatching {
        val dir = File(context.cacheDir, "shared_images").apply { mkdirs() }
        // Keep cache tidy
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
        val file = File(dir, "prism_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out) }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()

    private fun fetchImageBytes(url: String, referer: String): ByteArray? {
        val cleanRef = referer.substringBefore('#')
        val viaGecko = runCatching {
            val headers = MutableHeaders()
            if (cleanRef.isNotEmpty()) headers.set("Referer", cleanRef)
            client.fetch(Request(url = url, headers = headers, referrerUrl = cleanRef.takeIf { it.isNotEmpty() })).use { resp ->
                if (resp.status in 200..299) resp.body.useStream { readBoundedBytes(it, MAX_IMAGE_BYTES) } else null
            }
        }.getOrNull()
        if (viaGecko != null && viaGecko.isNotEmpty()) return viaGecko

        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android 15; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0")
                setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8")
                if (cleanRef.isNotEmpty()) setRequestProperty("Referer", cleanRef)
            }
            try {
                if (conn.responseCode in 200..299) conn.inputStream.use { readBoundedBytes(it, MAX_IMAGE_BYTES) } else null
            } finally {
                conn.disconnect()
            }
        }.onFailure { Log.w(TAG, "fetchImageBytes failed: ${it.message}") }.getOrNull()
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                Log.w(TAG, "Image exceeded max cap (${maxBytes / (1024 * 1024)} MiB), aborting")
                return null
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun detectImageFormat(url: String, bytes: ByteArray): Pair<String, String> {
        val low = url.substringBefore('?').lowercase()
        return when {
            bytes.size >= 12 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "png" to "image/png"
            bytes.size >= 12 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() -> "gif" to "image/gif"
            bytes.size >= 12 && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() -> "webp" to "image/webp"
            bytes.size >= 12 && bytes[4] == 'f'.code.toByte() && bytes[8] == 'a'.code.toByte() -> "avif" to "image/avif"
            low.endsWith(".png") -> "png" to "image/png"
            low.endsWith(".webp") -> "webp" to "image/webp"
            low.endsWith(".avif") -> "avif" to "image/avif"
            low.endsWith(".gif") -> "gif" to "image/gif"
            else -> "jpg" to "image/jpeg"
        }
    }

    private fun decodeDataUrl(dataUrl: String): Bitmap? {
        if (dataUrl.isEmpty()) return null
        val comma = dataUrl.indexOf(',')
        val b64 = if (comma >= 0) dataUrl.substring(comma + 1) else dataUrl
        return runCatching {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            decodeScaledBitmap(bytes, 1440)
        }.getOrNull()
    }

    private fun decodeScaledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()

    companion object {
        private const val TAG = "PrismImgMenu"
        const val NATIVE_APP_NAME = "prism_image_menu"
        private const val MAX_IMAGE_BYTES = 25 * 1024 * 1024
    }
}
