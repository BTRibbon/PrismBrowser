package app.simplifymy.browser.core.manga

import android.content.Context
import android.util.Log
import app.simplifymy.browser.core.settings.MangaOnDeviceModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ModelDownloadProgress(
    val isDownloading: Boolean = false,
    val currentFile: String = "",
    val overallDownloadedBytes: Long = 0L,
    val overallTotalBytes: Long = 0L,
    val error: String? = null,
) {
    val percent: Int
        get() = if (overallTotalBytes > 0L) {
            ((overallDownloadedBytes * 100L) / overallTotalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }
}

class OnDeviceMangaModelManager(private val context: Context) {

    data class ModelFileSpec(
        val fileName: String,
        val url: String,
        val expectedBytes: Long,
    )

    val modelsDir: File
        get() {
            val ext = context.getExternalFilesDir("manga_models")
            val dir = ext ?: File(context.filesDir, "manga_models")
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

    private val _downloadProgress = MutableStateFlow(ModelDownloadProgress())
    val downloadProgress: StateFlow<ModelDownloadProgress> = _downloadProgress.asStateFlow()

    private val _installedVersion = MutableStateFlow(0)
    val installedVersion: StateFlow<Int> = _installedVersion.asStateFlow()

    @Volatile
    private var downloadJob: Job? = null

    fun fileFor(fileName: String): File = File(modelsDir, fileName)

    fun isOcrPackInstalled(): Boolean =
        OCR_FILES.all { spec ->
            val f = fileFor(spec.fileName)
            f.exists() && f.length() >= (spec.expectedBytes * 0.85).toLong()
        }

    fun llmFileFor(preset: MangaOnDeviceModel): File =
        fileFor(llmSpecFor(preset).fileName)

    fun mmprojFileFor(preset: MangaOnDeviceModel): File? =
        mmprojSpecFor(preset)?.let { fileFor(it.fileName) }

    fun isLlmInstalled(preset: MangaOnDeviceModel): Boolean {
        val spec = llmSpecFor(preset)
        val f = fileFor(spec.fileName)
        return f.exists() && f.length() >= (spec.expectedBytes * 0.90).toLong()
    }

    fun isMmprojInstalled(preset: MangaOnDeviceModel): Boolean {
        val spec = mmprojSpecFor(preset) ?: return false
        val f = fileFor(spec.fileName)
        return f.exists() && f.length() >= (spec.expectedBytes * 0.90).toLong()
    }

    fun isReady(preset: MangaOnDeviceModel): Boolean =
        isOcrPackInstalled() && isLlmInstalled(preset)

    fun installedSizeBytes(): Long =
        modelsDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    fun missingSpecs(preset: MangaOnDeviceModel, includeVision: Boolean): List<ModelFileSpec> {
        val specs = buildList {
            addAll(OCR_FILES)
            add(llmSpecFor(preset))
            if (includeVision) mmprojSpecFor(preset)?.let { add(it) }
        }
        return specs.filter { spec ->
            val f = fileFor(spec.fileName)
            !f.exists() || f.length() < (spec.expectedBytes * 0.90).toLong()
        }
    }

    fun startDownload(
        scope: CoroutineScope,
        preset: MangaOnDeviceModel,
        includeVision: Boolean,
        onComplete: () -> Unit = {},
    ) {
        if (downloadJob?.isActive == true) return
        val pending = missingSpecs(preset, includeVision)
        if (pending.isEmpty()) {
            _installedVersion.value++
            onComplete()
            return
        }

        val totalBytes = pending.sumOf { it.expectedBytes }
        downloadJob = scope.launch(Dispatchers.IO) {
            var completedBytes = 0L
            try {
                for (spec in pending) {
                    val dest = fileFor(spec.fileName)
                    val part = File(modelsDir, "${spec.fileName}.part")
                    downloadFileResumable(spec, dest, part) { fileBytes ->
                        _downloadProgress.value = ModelDownloadProgress(
                            isDownloading = true,
                            currentFile = spec.fileName,
                            overallDownloadedBytes = completedBytes + fileBytes,
                            overallTotalBytes = totalBytes,
                        )
                    }
                    completedBytes += dest.length().coerceAtLeast(spec.expectedBytes)
                }
                _downloadProgress.value = ModelDownloadProgress(isDownloading = false)
                _installedVersion.value++
                withContext(Dispatchers.Main) { onComplete() }
            } catch (_: CancellationException) {
                _downloadProgress.value = ModelDownloadProgress(isDownloading = false)
            } catch (e: Throwable) {
                Log.e(TAG, "Model download failed: ${e.message}", e)
                _downloadProgress.value = ModelDownloadProgress(
                    isDownloading = false,
                    error = e.message ?: "Lỗi tải mô hình",
                )
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _downloadProgress.value = ModelDownloadProgress(isDownloading = false)
    }

    fun deleteAllModels(): Long {
        cancelDownload()
        var freed = 0L
        modelsDir.listFiles()?.forEach { f ->
            if (f.isFile) {
                freed += f.length()
                f.delete()
            }
        }
        _installedVersion.value++
        return freed
    }

    fun notifyModelsChanged() {
        _installedVersion.value++
    }

    private fun downloadFileResumable(
        spec: ModelFileSpec,
        dest: File,
        part: File,
        onBytes: (Long) -> Unit,
    ) {
        val existing = if (part.exists()) part.length() else 0L
        val conn = (URL(spec.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 45_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "PrismBrowser/2.8")
            if (existing > 0L) {
                setRequestProperty("Range", "bytes=$existing-")
            }
        }
        try {
            val code = conn.responseCode
            val resuming = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code khi tải ${spec.fileName}")
            }
            var downloaded = if (resuming) existing else 0L
            val buf = ByteArray(64 * 1024)
            var lastEmit = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part, resuming).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 180L) {
                            lastEmit = now
                            onBytes(downloaded)
                        }
                    }
                    out.flush()
                }
            }
            onBytes(downloaded)
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TAG = "PrismMangaModels"

        const val CTD_FILE = "comic-text-detector.onnx"
        const val OCR_ENCODER_FILE = "encoder_model_int8.onnx"
        const val OCR_DECODER_FILE = "decoder_model_int8.onnx"
        const val OCR_VOCAB_FILE = "vocab.txt"

        val OCR_FILES = listOf(
            ModelFileSpec(
                fileName = CTD_FILE,
                url = "https://huggingface.co/mayocream/comic-text-detector-onnx/resolve/main/comic-text-detector.onnx",
                expectedBytes = 94_669_756L,
            ),
            ModelFileSpec(
                fileName = OCR_ENCODER_FILE,
                url = "https://huggingface.co/onnx-community/manga-ocr-base-ONNX/resolve/main/onnx/encoder_model_int8.onnx",
                expectedBytes = 86_967_767L,
            ),
            ModelFileSpec(
                fileName = OCR_DECODER_FILE,
                url = "https://huggingface.co/onnx-community/manga-ocr-base-ONNX/resolve/main/onnx/decoder_model_int8.onnx",
                expectedBytes = 29_627_936L,
            ),
            ModelFileSpec(
                fileName = OCR_VOCAB_FILE,
                url = "https://huggingface.co/mayocream/manga-ocr-onnx/resolve/main/vocab.txt",
                expectedBytes = 30_216L,
            ),
        )

        fun llmSpecFor(preset: MangaOnDeviceModel): ModelFileSpec = when (preset) {
            MangaOnDeviceModel.Gemma4_E2B_Uncensored -> ModelFileSpec(
                fileName = "gemma-4-E2B-it-ultra-uncensored-heretic-Q4_K_M.gguf",
                url = "https://huggingface.co/JMingo/gemma-4-E2B-it-ultra-uncensored-heretic-UD-GGUF/resolve/main/gemma-4-E2B-it-ultra-uncensored-heretic-Q4_K_M.gguf",
                expectedBytes = 3_094_874_720L,
            )
            MangaOnDeviceModel.Qwen35_4B_Uncensored -> ModelFileSpec(
                fileName = "Qwen3.5-4B-Uncensored-HauhauCS-Aggressive-Q4_K_M.gguf",
                url = "https://huggingface.co/HauhauCS/Qwen3.5-4B-Uncensored-HauhauCS-Aggressive/resolve/main/Qwen3.5-4B-Uncensored-HauhauCS-Aggressive-Q4_K_M.gguf",
                expectedBytes = 2_707_513_696L,
            )
            MangaOnDeviceModel.Qwen35_2B_Uncensored -> ModelFileSpec(
                fileName = "Qwen3.5-2B-Uncensored-HauhauCS-Aggressive-Q4_K_M.gguf",
                url = "https://huggingface.co/HauhauCS/Qwen3.5-2B-Uncensored-HauhauCS-Aggressive/resolve/main/Qwen3.5-2B-Uncensored-HauhauCS-Aggressive-Q4_K_M.gguf",
                expectedBytes = 1_270_800_000L,
            )
        }

        fun mmprojSpecFor(preset: MangaOnDeviceModel): ModelFileSpec? = when (preset) {
            MangaOnDeviceModel.Gemma4_E2B_Uncensored -> null
            MangaOnDeviceModel.Qwen35_4B_Uncensored -> ModelFileSpec(
                fileName = "mmproj-Qwen3.5-4B-Uncensored-HauhauCS-Aggressive-BF16.gguf",
                url = "https://huggingface.co/HauhauCS/Qwen3.5-4B-Uncensored-HauhauCS-Aggressive/resolve/main/mmproj-Qwen3.5-4B-Uncensored-HauhauCS-Aggressive-BF16.gguf",
                expectedBytes = 675_600_000L,
            )
            MangaOnDeviceModel.Qwen35_2B_Uncensored -> ModelFileSpec(
                fileName = "mmproj-Qwen3.5-2B-Uncensored-HauhauCS-Aggressive-f16.gguf",
                url = "https://huggingface.co/HauhauCS/Qwen3.5-2B-Uncensored-HauhauCS-Aggressive/resolve/main/mmproj-Qwen3.5-2B-Uncensored-HauhauCS-Aggressive-f16.gguf",
                expectedBytes = 668_200_000L,
            )
        }
    }
}
