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
import app.simplifymy.browser.core.previews.PermanentPreviewStore
import app.simplifymy.browser.core.tabgroups.UrlNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.engine.HitResult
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
import java.net.URI
import java.net.URL

enum class ContextTargetKind {
    IMAGE,
    LINK,
    LINKED_IMAGE,
    EMAIL,
    PHONE,
    MEDIA,
}

data class HtmlLinkMeta(
    val title: String = "",
    val description: String = "",
    val ogImageUrl: String = "",
)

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
    val kind: ContextTargetKind = ContextTargetKind.IMAGE,
    val linkUrl: String = "",
    val linkText: String = "",
    val resolvedTitle: String = "",
    val previewDescription: String = "",
    val webPreviewBitmap: Bitmap? = null,
    val isLoadingWebPreview: Boolean = false,
    val webLoadProgress: Int = 0,
    val isPrivate: Boolean = false,
)

class ImageContextMenuController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val client: Client,
    private val previewStore: PermanentPreviewStore? = null,
) {
    private val _activeRequest = MutableStateFlow<ImageContextRequest?>(null)
    val activeRequest: StateFlow<ImageContextRequest?> = _activeRequest.asStateFlow()

    @Volatile
    private var connectedPort: Port? = null
    @Volatile
    private var lastDomTriggerMs = 0L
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
                    when (json.optString("type")) {
                        "image_long_press", "web_context_press" -> handleDomContextPress(json)
                    }
                }
            },
        )
    }

    private fun handleDomContextPress(json: JSONObject) {
        val rawKind = json.optString("kind").trim().lowercase()
        val kind = when (rawKind) {
            "link" -> ContextTargetKind.LINK
            "linked_image" -> ContextTargetKind.LINKED_IMAGE
            "email" -> ContextTargetKind.EMAIL
            "phone" -> ContextTargetKind.PHONE
            "media" -> ContextTargetKind.MEDIA
            else -> ContextTargetKind.IMAGE
        }
        val imageUrl = json.optString("imageUrl").trim()
        val linkUrl = json.optString("linkUrl").trim()
        val referer = json.optString("referer").trim()

        val validImg = isSafeImageUrl(imageUrl)
        val validLink = isSafeLinkUrl(linkUrl)
        when (kind) {
            ContextTargetKind.IMAGE -> if (!validImg) return
            ContextTargetKind.LINK, ContextTargetKind.EMAIL, ContextTargetKind.PHONE, ContextTargetKind.MEDIA -> if (!validLink) return
            ContextTargetKind.LINKED_IMAGE -> if (!validLink && !validImg) return
        }

        val effectiveKind = when {
            kind == ContextTargetKind.LINKED_IMAGE && !validLink -> ContextTargetKind.IMAGE
            kind == ContextTargetKind.LINKED_IMAGE && !validImg -> ContextTargetKind.LINK
            else -> kind
        }

        val dataUrl = json.optString("dataUrl").trim()
        val initialImgBmp = if (validImg) decodeDataUrl(dataUrl) else null
        val reqId = ++seq
        lastDomTriggerMs = System.currentTimeMillis()
        Log.i(TAG, "web_context_press kind=$effectiveKind link=${linkUrl.take(60)} img=${imageUrl.take(60)}")

        val isWebTarget = effectiveKind == ContextTargetKind.LINK || effectiveKind == ContextTargetKind.LINKED_IMAGE
        val req = ImageContextRequest(
            id = reqId,
            imageUrl = if (validImg) imageUrl else "",
            referer = referer,
            alt = json.optString("alt").trim(),
            leftNorm = json.optDouble("left", 0.1).toFloat().coerceIn(-0.5f, 1.5f),
            topNorm = json.optDouble("top", 0.2).toFloat().coerceIn(-0.5f, 1.5f),
            widthNorm = json.optDouble("width", 0.8).toFloat().coerceIn(0.05f, 1.5f),
            heightNorm = json.optDouble("height", 0.4).toFloat().coerceIn(0.05f, 1.5f),
            naturalWidth = json.optInt("naturalWidth", 0),
            naturalHeight = json.optInt("naturalHeight", 0),
            previewBitmap = initialImgBmp,
            kind = effectiveKind,
            linkUrl = if (validLink) linkUrl else "",
            linkText = json.optString("linkText").trim(),
            isLoadingWebPreview = isWebTarget && linkUrl.lowercase().startsWith("http"),
        )
        _activeRequest.value = req

        if (initialImgBmp == null && validImg && imageUrl.lowercase().startsWith("http")) {
            scope.launch(Dispatchers.IO) {
                val bytes = fetchImageBytes(imageUrl, referer) ?: return@launch
                val bmp = decodeScaledBitmap(bytes, 1440) ?: return@launch
                val cur = _activeRequest.value
                if (cur != null && cur.id == reqId) {
                    _activeRequest.value = cur.copy(
                        previewBitmap = bmp,
                        naturalWidth = if (cur.naturalWidth > 0) cur.naturalWidth else bmp.width,
                        naturalHeight = if (cur.naturalHeight > 0) cur.naturalHeight else bmp.height,
                    )
                }
            }
        }
        if (isWebTarget && validLink && linkUrl.lowercase().startsWith("http")) {
            startWebPreviewBootstrap(reqId, linkUrl, referer)
        }
    }

    /**
     * Fallback entry point wired from BrowserStore `tab.content.hitResult`.
     * Handles Shadow DOM links, iframes, `<video>`, `<audio>`, and any target missed by content.js.
     */
    fun submitHitResult(hitResult: HitResult, referer: String, isPrivate: Boolean) {
        val now = System.currentTimeMillis()
        if (_activeRequest.value != null || now - lastDomTriggerMs < 850L) return
        val mapped = mapHitResult(hitResult) ?: return
        val (kind, linkUrl, imageUrl) = mapped
        val reqId = ++seq
        val isWebTarget = kind == ContextTargetKind.LINK || kind == ContextTargetKind.LINKED_IMAGE
        Log.i(TAG, "hitResult fallback kind=$kind link=${linkUrl.take(60)} img=${imageUrl.take(60)}")

        _activeRequest.value = ImageContextRequest(
            id = reqId,
            imageUrl = imageUrl,
            referer = referer,
            alt = "",
            leftNorm = 0.14f,
            topNorm = 0.34f,
            widthNorm = 0.72f,
            heightNorm = 0.24f,
            naturalWidth = 0,
            naturalHeight = 0,
            previewBitmap = null,
            kind = kind,
            linkUrl = linkUrl,
            linkText = "",
            isLoadingWebPreview = isWebTarget && linkUrl.lowercase().startsWith("http"),
            isPrivate = isPrivate,
        )

        if (imageUrl.lowercase().startsWith("http")) {
            scope.launch(Dispatchers.IO) {
                val bytes = fetchImageBytes(imageUrl, referer) ?: return@launch
                val bmp = decodeScaledBitmap(bytes, 1440) ?: return@launch
                val cur = _activeRequest.value
                if (cur != null && cur.id == reqId) {
                    _activeRequest.value = cur.copy(
                        previewBitmap = bmp,
                        naturalWidth = bmp.width,
                        naturalHeight = bmp.height,
                    )
                }
            }
        }
        if (isWebTarget && linkUrl.lowercase().startsWith("http")) {
            startWebPreviewBootstrap(reqId, linkUrl, referer)
        }
    }

    private fun startWebPreviewBootstrap(reqId: Long, linkUrl: String, referer: String) {
        scope.launch(Dispatchers.IO) {
            // Stage 0: Instant 0ms cached permanent preview if the user already saved/visited this URL!
            val cachedBmp = runCatching {
                val norm = UrlNormalizer.normalize(linkUrl)
                val key = PermanentPreviewStore.previewKeyFor(norm)
                previewStore?.loadSavedPreview(key, 960)
            }.getOrNull()
            if (cachedBmp != null && !cachedBmp.isRecycled) {
                val cur = _activeRequest.value
                if (cur != null && cur.id == reqId && cur.webPreviewBitmap == null) {
                    _activeRequest.value = cur.copy(webPreviewBitmap = cachedBmp)
                }
            }

            // Stage 1: Bounded 96 KB HTML metadata fetch for fast title, description & og:image
            val meta = fetchHtmlLinkMeta(linkUrl, referer) ?: return@launch
            val curAfterMeta = _activeRequest.value
            if (curAfterMeta == null || curAfterMeta.id != reqId) return@launch
            _activeRequest.value = curAfterMeta.copy(
                resolvedTitle = if (curAfterMeta.resolvedTitle.isBlank()) meta.title else curAfterMeta.resolvedTitle,
                previewDescription = if (curAfterMeta.previewDescription.isBlank()) meta.description else curAfterMeta.previewDescription,
            )

            if (meta.ogImageUrl.isNotBlank() && isSafeImageUrl(meta.ogImageUrl)) {
                val latest = _activeRequest.value
                if (latest != null && latest.id == reqId && latest.webPreviewBitmap == null) {
                    val bytes = fetchImageBytes(meta.ogImageUrl, linkUrl) ?: return@launch
                    val ogBmp = decodeScaledBitmap(bytes, 960) ?: return@launch
                    val cur = _activeRequest.value
                    if (cur != null && cur.id == reqId && cur.webPreviewBitmap == null) {
                        _activeRequest.value = cur.copy(webPreviewBitmap = ogBmp)
                    }
                }
            }
        }
    }

    /**
     * Called by the live offscreen GeckoView capturer inside `SafariImageContextOverlay`
     * to stream progress, resolved page title, and live rendered webpage bitmap.
     */
    fun updateLiveWebPreview(
        requestId: Long,
        bitmap: Bitmap? = null,
        title: String? = null,
        progress: Int? = null,
        done: Boolean = false,
    ) {
        val cur = _activeRequest.value ?: return
        if (cur.id != requestId) return
        val nextTitle = if (!title.isNullOrBlank()) title.trim() else cur.resolvedTitle
        val nextBmp = if (bitmap != null && !bitmap.isRecycled) bitmap else cur.webPreviewBitmap
        val nextProgress = progress?.coerceIn(0, 100) ?: cur.webLoadProgress
        _activeRequest.value = cur.copy(
            resolvedTitle = nextTitle,
            webPreviewBitmap = nextBmp,
            webLoadProgress = nextProgress,
            isLoadingWebPreview = if (done) false else cur.isLoadingWebPreview,
        )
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

    fun shareUrl(url: String, title: String = "") {
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
                if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
            }
            context.startActivity(
                Intent.createChooser(intent, title.ifBlank { "Chia sẻ liên kết" }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun openExternalUri(rawUri: String): Boolean = runCatching {
        if (!isSafeLinkUrl(rawUri)) return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    private fun writeTempShareImage(bitmap: Bitmap): Uri? = runCatching {
        val dir = File(context.cacheDir, "shared_images").apply { mkdirs() }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
        val file = File(dir, "prism_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out) }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()

    private fun fetchHtmlLinkMeta(url: String, referer: String): HtmlLinkMeta? {
        val cleanRef = referer.substringBefore('#')
        val html = runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android 15; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.5")
                if (cleanRef.isNotEmpty()) setRequestProperty("Referer", cleanRef)
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val ct = conn.contentType.orEmpty().lowercase()
                if (ct.isNotEmpty() && !ct.contains("html") && !ct.contains("xhtml") && !ct.contains("text/")) {
                    return@runCatching null
                }
                val bytes = conn.inputStream.use { readBoundedBytes(it, MAX_META_HTML_BYTES, returnPartial = true) }
                    ?: return@runCatching null
                String(bytes, Charsets.UTF_8)
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return null
        return parseHtmlLinkMeta(html, url)
    }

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

    private fun readBoundedBytes(
        stream: java.io.InputStream,
        maxBytes: Int,
        returnPartial: Boolean = false,
    ): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val remaining = maxBytes - total
            if (remaining <= 0) {
                return if (returnPartial) out.toByteArray() else {
                    Log.w(TAG, "Response exceeded max cap (${maxBytes / (1024 * 1024)} MiB), aborting")
                    null
                }
            }
            val n = stream.read(buf, 0, minOf(buf.size, remaining))
            if (n <= 0) break
            total += n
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
        private const val MAX_META_HTML_BYTES = 96 * 1024

        private val TITLE_REGEX = Regex("""<title[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
        private val META_TAG_REGEX = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val ATTR_REGEX = Regex("""([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")

        internal fun isSafeLinkUrl(url: String): Boolean {
            val low = url.trim().lowercase()
            return low.startsWith("http://") ||
                low.startsWith("https://") ||
                low.startsWith("mailto:") ||
                low.startsWith("tel:")
        }

        internal fun isSafeImageUrl(url: String): Boolean {
            val low = url.trim().lowercase()
            return low.startsWith("http://") ||
                low.startsWith("https://") ||
                low.startsWith("data:image/")
        }

        internal fun mapHitResult(hitResult: HitResult): Triple<ContextTargetKind, String, String>? = when (hitResult) {
            is HitResult.IMAGE_SRC -> {
                val link = hitResult.uri.trim()
                val img = hitResult.src.trim()
                when {
                    isSafeLinkUrl(link) && isSafeImageUrl(img) -> Triple(ContextTargetKind.LINKED_IMAGE, link, img)
                    isSafeImageUrl(img) -> Triple(ContextTargetKind.IMAGE, "", img)
                    isSafeLinkUrl(link) -> Triple(ContextTargetKind.LINK, link, "")
                    else -> null
                }
            }
            is HitResult.IMAGE -> hitResult.src.trim().takeIf(::isSafeImageUrl)?.let {
                Triple(ContextTargetKind.IMAGE, "", it)
            }
            is HitResult.EMAIL -> hitResult.src.trim().let { raw ->
                val uri = if (raw.startsWith("mailto:", ignoreCase = true)) raw else "mailto:$raw"
                if (raw.isNotBlank()) Triple(ContextTargetKind.EMAIL, uri, "") else null
            }
            is HitResult.PHONE -> hitResult.src.trim().let { raw ->
                val uri = if (raw.startsWith("tel:", ignoreCase = true)) raw else "tel:$raw"
                if (raw.isNotBlank()) Triple(ContextTargetKind.PHONE, uri, "") else null
            }
            is HitResult.VIDEO -> hitResult.src.trim().takeIf(::isSafeLinkUrl)?.let {
                Triple(ContextTargetKind.MEDIA, it, "")
            }
            is HitResult.AUDIO -> hitResult.src.trim().takeIf(::isSafeLinkUrl)?.let {
                Triple(ContextTargetKind.MEDIA, it, "")
            }
            is HitResult.UNKNOWN -> hitResult.src.trim().takeIf(::isSafeLinkUrl)?.let {
                val low = it.lowercase()
                val kind = when {
                    low.startsWith("mailto:") -> ContextTargetKind.EMAIL
                    low.startsWith("tel:") -> ContextTargetKind.PHONE
                    else -> ContextTargetKind.LINK
                }
                Triple(kind, it, "")
            }
            else -> null
        }

        internal fun parseHtmlLinkMeta(html: String, baseUrl: String): HtmlLinkMeta {
            var ogTitle = ""
            var twitterTitle = ""
            var ogDesc = ""
            var metaDesc = ""
            var ogImage = ""

            for (match in META_TAG_REGEX.findAll(html)) {
                val tag = match.value
                var key = ""
                var content = ""
                for (attr in ATTR_REGEX.findAll(tag)) {
                    val name = attr.groupValues[1].lowercase()
                    val value = attr.groupValues[2].ifEmpty { attr.groupValues[3] }.ifEmpty { attr.groupValues[4] }
                    when (name) {
                        "property", "name" -> if (key.isEmpty()) key = value.lowercase()
                        "content" -> content = value
                    }
                }
                if (content.isBlank()) continue
                when (key) {
                    "og:title" -> if (ogTitle.isEmpty()) ogTitle = content
                    "twitter:title" -> if (twitterTitle.isEmpty()) twitterTitle = content
                    "og:description" -> if (ogDesc.isEmpty()) ogDesc = content
                    "description" -> if (metaDesc.isEmpty()) metaDesc = content
                    "og:image", "twitter:image" -> if (ogImage.isEmpty()) ogImage = content
                }
            }

            val rawTitle = ogTitle.ifBlank { twitterTitle }.ifBlank {
                TITLE_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
            }
            val resolvedOgImg = ogImage.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                runCatching { URI(baseUrl).resolve(raw).toString() }.getOrDefault(raw)
            }.orEmpty()

            return HtmlLinkMeta(
                title = decodeHtmlEntities(rawTitle).replace(Regex("\\s+"), " ").trim().take(180),
                description = decodeHtmlEntities(ogDesc.ifBlank { metaDesc }).replace(Regex("\\s+"), " ").trim().take(240),
                ogImageUrl = resolvedOgImg.takeIf(::isSafeImageUrl).orEmpty(),
            )
        }

        private fun decodeHtmlEntities(input: String): String {
            if (!input.contains('&')) return input
            return input
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ")
                .replace(Regex("&#(\\d+);")) { m ->
                    m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
                }
                .replace(Regex("&#x([0-9a-fA-F]+);")) { m ->
                    m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
                }
        }
    }
}
