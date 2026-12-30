package app.simplifymy.browser.core.manga

import android.util.Log
import app.simplifymy.browser.core.settings.MangaEngineMode
import app.simplifymy.browser.core.settings.MangaGeminiModel
import app.simplifymy.browser.core.settings.MangaTargetLang
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class MangaTextTranslator {

    private val translatorMutex = Mutex()
    private val cachedTranslators = mutableMapOf<String, Translator>()
    private val readyModels = mutableSetOf<String>()

    suspend fun translateBatch(
        clusters: List<TextCluster>,
        targetLang: MangaTargetLang,
        engineMode: MangaEngineMode,
        geminiApiKey: String,
        geminiModel: MangaGeminiModel,
        customEndpoint: String = "",
        customModel: String = "",
        onStatus: (MangaTranslatorStatus) -> Unit = {},
    ): TranslationBatchResult {
        if (clusters.isEmpty()) return TranslationBatchResult(emptyMap(), "None")

        val cleanEndpoint = customEndpoint.trim()
        if (cleanEndpoint.isNotEmpty() && engineMode != MangaEngineMode.Offline) {
            val localResult = runCatching {
                translateWithOpenAiCompatible(clusters, targetLang, cleanEndpoint, customModel.trim(), geminiApiKey.trim())
            }
            if (localResult.isSuccess) {
                val map = localResult.getOrThrow()
                if (map.isNotEmpty()) {
                    val missing = clusters.filter { it.id !in map }
                    if (missing.isEmpty()) {
                        return TranslationBatchResult(map, "Local AI")
                    }
                    val fallback = runCatching {
                        translateWithMlKit(missing, targetLang, onStatus)
                    }.getOrDefault(emptyMap())
                    return TranslationBatchResult(fallback + map, "Local AI")
                }
            } else {
                Log.w(TAG, "Local AI failed (${localResult.exceptionOrNull()?.message}), falling back if Auto")
                if (engineMode == MangaEngineMode.Gemini) {
                    throw localResult.exceptionOrNull() ?: IllegalStateException("Local AI translation failed")
                }
            }
        }

        val canUseGemini = geminiApiKey.isNotBlank() && engineMode != MangaEngineMode.Offline
        if (canUseGemini) {
            val aiResult = runCatching {
                translateWithGemini(clusters, targetLang, geminiApiKey, geminiModel)
            }
            if (aiResult.isSuccess) {
                val map = aiResult.getOrThrow()
                if (map.isNotEmpty()) {
                    val missing = clusters.filter { it.id !in map }
                    if (missing.isEmpty()) {
                        return TranslationBatchResult(map, geminiModel.apiModel)
                    }
                    val fallback = runCatching {
                        translateWithMlKit(missing, targetLang, onStatus)
                    }.getOrDefault(emptyMap())
                    return TranslationBatchResult(fallback + map, geminiModel.apiModel)
                }
            } else {
                Log.w(TAG, "Gemini failed (${aiResult.exceptionOrNull()?.message}), falling back if Auto")
                if (engineMode == MangaEngineMode.Gemini) {
                    throw aiResult.exceptionOrNull() ?: IllegalStateException("Gemini translation failed")
                }
            }
        }

        val offlineMap = translateWithMlKit(clusters, targetLang, onStatus)
        return TranslationBatchResult(offlineMap, "ML Kit Offline")
    }

    private fun buildSystemPrompt(targetLang: MangaTargetLang): String = buildString {
        val langName = if (targetLang == MangaTargetLang.Vietnamese) "Vietnamese" else "English"
        append("You are an elite manga scanlation translator translating Japanese to natural, idiomatic $langName. ")
        append("Keep dialogue concise so it fits inside comic speech bubbles. ")
        if (targetLang == MangaTargetLang.Vietnamese) {
            append("Use natural Vietnamese manga pronouns (tôi/cậu/anh/em/mình/ngươi/ta) matching tone and emotion. ")
            append("Translate Japanese SFX expressively (e.g., ドキッ -> Thình thịch!, ドン -> RẦM!, バン -> ĐÙNG!, ハァ -> Hộc...). ")
        } else {
            append("Translate Japanese SFX expressively (e.g., ドキッ -> BA-DUMP!, ドン -> BOOM!, バン -> BANG!). ")
        }
        append("Do not add translator notes, explanations, or quotes. Return ONLY valid JSON: {\"translations\":[{\"id\":0,\"text\":\"...\"}]}.")
    }

    private fun buildItemsJson(clusters: List<TextCluster>): String {
        val itemsArray = JSONArray().apply {
            for (c in clusters) {
                put(
                    JSONObject()
                        .put("id", c.id)
                        .put("text", c.text)
                        .put("type", if (c.backgroundStyle == BackgroundStyle.ON_ARTWORK) "sfx_or_floating" else "bubble"),
                )
            }
        }
        return JSONObject().put("items", itemsArray).toString()
    }

    private suspend fun translateWithOpenAiCompatible(
        clusters: List<TextCluster>,
        targetLang: MangaTargetLang,
        rawEndpoint: String,
        modelName: String,
        apiKey: String,
    ): Map<Int, String> = withContext(Dispatchers.IO) {
        val resolvedUrl = resolveChatCompletionsUrl(rawEndpoint)
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", buildSystemPrompt(targetLang)))
            .put(JSONObject().put("role", "user").put("content", buildItemsJson(clusters)))
        val body = JSONObject()
            .put("model", modelName.ifBlank { "local-model" })
            .put("temperature", 0.2)
            .put("messages", messages)

        val headers = LinkedHashMap<String, String>()
        if (apiKey.isNotBlank()) headers["Authorization"] = "Bearer $apiKey"

        val (code, respBody) = postJson(resolvedUrl, body.toString(), headers, connectTimeoutMs = 10_000, readTimeoutMs = 25_000)
        if (code !in 200..299) {
            throw IllegalStateException("Local AI HTTP $code: ${respBody.take(240)}")
        }
        parseOpenAiCompatibleResponseJson(respBody)
    }

    private suspend fun translateWithGemini(
        clusters: List<TextCluster>,
        targetLang: MangaTargetLang,
        apiKey: String,
        model: MangaGeminiModel,
    ): Map<Int, String> = withContext(Dispatchers.IO) {
        val sysPrompt = buildSystemPrompt(targetLang)
        val itemsPayload = buildItemsJson(clusters)

        val schema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject().put(
                    "translations",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("id", JSONObject().put("type", "integer"))
                                        .put("text", JSONObject().put("type", "string")),
                                )
                                .put("required", JSONArray().put("id").put("text")),
                        ),
                ),
            )
            .put("required", JSONArray().put("translations"))

        val baseBody = JSONObject()
            .put("model", model.apiModel)
            .put("store", false)
            .put("system_instruction", sysPrompt)
            .put("input", itemsPayload)
            .put(
                "response_format",
                JSONObject()
                    .put("type", "text")
                    .put("mime_type", "application/json")
                    .put("schema", schema),
            )

        val withThinking = JSONObject(baseBody.toString()).put(
            "generation_config",
            JSONObject()
                .put("max_output_tokens", 2048)
                .put("thinking_level", "minimal"),
        )

        val headers = mapOf("x-goog-api-key" to apiKey)
        val firstResp = postJson(GEMINI_INTERACTIONS_URL, withThinking.toString(), headers, connectTimeoutMs = 10_000, readTimeoutMs = 18_000)
        val responseBody = if (firstResp.first == 400 && firstResp.second.contains("thinking_level", ignoreCase = true)) {
            val withoutThinking = JSONObject(baseBody.toString()).put(
                "generation_config",
                JSONObject().put("max_output_tokens", 2048),
            )
            val retry = postJson(GEMINI_INTERACTIONS_URL, withoutThinking.toString(), headers, connectTimeoutMs = 10_000, readTimeoutMs = 18_000)
            if (retry.first !in 200..299) {
                throw IllegalStateException("Gemini HTTP ${retry.first}: ${retry.second.take(240)}")
            }
            retry.second
        } else {
            if (firstResp.first !in 200..299) {
                throw IllegalStateException("Gemini HTTP ${firstResp.first}: ${firstResp.second.take(240)}")
            }
            firstResp.second
        }

        parseGeminiResponseJson(responseBody)
    }

    private fun postJson(
        url: String,
        jsonBody: String,
        extraHeaders: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            for ((k, v) in extraHeaders) setRequestProperty(k, v)
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(jsonBody)
                writer.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use(BufferedReader::readText) }.orEmpty()
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun translateWithMlKit(
        clusters: List<TextCluster>,
        targetLang: MangaTargetLang,
        onStatus: (MangaTranslatorStatus) -> Unit,
    ): Map<Int, String> {
        val targetCode = if (targetLang == MangaTargetLang.Vietnamese) {
            TranslateLanguage.VIETNAMESE
        } else {
            TranslateLanguage.ENGLISH
        }

        val translator = translatorMutex.withLock {
            cachedTranslators.getOrPut(targetCode) {
                val options = TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.JAPANESE)
                    .setTargetLanguage(targetCode)
                    .build()
                Translation.getClient(options)
            }
        }

        val needsDownload = translatorMutex.withLock { targetCode !in readyModels }
        if (needsDownload) {
            val remoteModel = TranslateRemoteModel.Builder(targetCode).build()
            val alreadyDownloaded = runCatching {
                RemoteModelManager.getInstance().isModelDownloaded(remoteModel).awaitResult()
            }.getOrDefault(false)

            if (!alreadyDownloaded) {
                onStatus(MangaTranslatorStatus.DownloadingModel)
                withTimeout(MODEL_DOWNLOAD_TIMEOUT_MS) {
                    translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitResult()
                }
            }
            translatorMutex.withLock { readyModels += targetCode }
        }

        val out = LinkedHashMap<Int, String>(clusters.size)
        for (c in clusters) {
            val override = lookupSfxOverride(c.text, targetLang)
            if (override != null) {
                out[c.id] = override
                continue
            }
            val translated = runCatching {
                translator.translate(c.text).awaitResult()
            }.getOrDefault(c.text)
            out[c.id] = polishTranslatedLine(translated)
        }
        return out
    }

    companion object {
        private const val TAG = "PrismManga"
        private const val GEMINI_INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1/interactions"
        private const val MODEL_DOWNLOAD_TIMEOUT_MS = 20_000L

        internal fun resolveChatCompletionsUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            return when {
                trimmed.endsWith("/chat/completions") -> trimmed
                trimmed.endsWith("/v1") -> "$trimmed/chat/completions"
                else -> "$trimmed/v1/chat/completions"
            }
        }

        internal fun parseOpenAiCompatibleResponseJson(rawJson: String): Map<Int, String> {
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyMap()
            val choices = root.optJSONArray("choices") ?: return emptyMap()
            if (choices.length() == 0) return emptyMap()
            val first = choices.optJSONObject(0) ?: return emptyMap()
            val content = first.optJSONObject("message")?.optString("content", "").orEmpty()
            if (content.isBlank()) return emptyMap()
            return parseTranslationsJsonPayload(content)
        }

        internal fun parseGeminiResponseJson(rawInteractionJson: String): Map<Int, String> {
            val root = runCatching { JSONObject(rawInteractionJson) }.getOrNull() ?: return emptyMap()
            val textPayload = extractOutputText(root) ?: return emptyMap()
            return parseTranslationsJsonPayload(textPayload)
        }

        internal fun parseTranslationsJsonPayload(textPayload: String): Map<Int, String> {
            val cleaned = stripMarkdownFences(textPayload).trim()
            if (cleaned.isEmpty()) return emptyMap()

            val result = LinkedHashMap<Int, String>()
            runCatching {
                if (cleaned.startsWith("[")) {
                    val arr = JSONArray(cleaned)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optInt("id", -1)
                        val text = obj.optString("text", "").trim()
                        if (id >= 0 && text.isNotEmpty()) result[id] = text
                    }
                } else {
                    val obj = JSONObject(cleaned)
                    val arr = obj.optJSONArray("translations") ?: obj.optJSONArray("items") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optInt("id", -1)
                        val text = item.optString("text", "").trim()
                        if (id >= 0 && text.isNotEmpty()) result[id] = text
                    }
                }
            }
            return result
        }

        private fun extractOutputText(root: JSONObject): String? {
            val steps = root.optJSONArray("steps") ?: return root.optString("output_text").takeIf { it.isNotBlank() }
            val parts = mutableListOf<String>()
            for (i in steps.length() - 1 downTo 0) {
                val step = steps.optJSONObject(i) ?: continue
                if (step.optString("type") != "model_output") {
                    if (parts.isNotEmpty()) break
                    continue
                }
                val content = step.optJSONArray("content") ?: continue
                val stepParts = mutableListOf<String>()
                for (j in 0 until content.length()) {
                    val c = content.optJSONObject(j) ?: continue
                    if (c.optString("type") == "text") {
                        val t = c.optString("text", "")
                        if (t.isNotEmpty()) stepParts += t
                    }
                }
                if (stepParts.isNotEmpty()) {
                    parts.addAll(0, stepParts)
                }
            }
            return parts.joinToString("").takeIf { it.isNotBlank() }
        }

        private fun stripMarkdownFences(text: String): String {
            var s = text.trim()
            if (s.startsWith("```")) {
                val firstNl = s.indexOf('\n')
                if (firstNl != -1) s = s.substring(firstNl + 1)
                if (s.endsWith("```")) s = s.substring(0, s.length - 3)
            }
            return s.trim()
        }

        internal fun polishTranslatedLine(raw: String): String {
            return raw
                .replace("  ", " ")
                .replace(" !", "!")
                .replace(" ?", "?")
                .replace(" .", ".")
                .replace(" ,", ",")
                .trim()
        }

        private fun lookupSfxOverride(rawJp: String, targetLang: MangaTargetLang): String? {
            val norm = rawJp.replace(Regex("[\\s!！?？…・。.、〜～ー―]"), "")
            val vi = targetLang == MangaTargetLang.Vietnamese
            return when (norm) {
                "ドキドキ" -> if (vi) "Thình thịch…" else "Ba-dump…"
                "ドキッ", "ドキ" -> if (vi) "Thình thịch!" else "Ba-dump!"
                "ドン" -> if (vi) "RẦM!" else "BOOM!"
                "ドーン" -> if (vi) "OÀM!" else "KABOOM!"
                "バン" -> if (vi) "ĐÙNG!" else "BANG!"
                "バシッ" -> if (vi) "BỐP!" else "SLAP!"
                "ガチャン" -> if (vi) "LOẢNG XOẢNG!" else "CRASH!"
                "ゴゴゴ" -> if (vi) "ẦM ẦM…" else "RUMBLE…"
                "ハァ", "ハァハァ" -> if (vi) "Hộc… hộc…" else "Huff… huff…"
                "うっ" -> if (vi) "Ư…" else "Urgh…"
                "くっ" -> if (vi) "Khự…" else "Guh…"
                "えっ" -> if (vi) "Hả?!" else "Huh?!"
                "なに" -> if (vi) "Cái gì?!" else "What?!"
                "おい" -> if (vi) "Này!" else "Hey!"
                "待て", "待って" -> if (vi) "Đợi đã!" else "Wait!"
                "やった" -> if (vi) "Tuyệt quá!" else "Yes!"
                else -> null
            }
        }
    }
}
