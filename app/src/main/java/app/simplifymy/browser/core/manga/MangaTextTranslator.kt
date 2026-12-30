package app.simplifymy.browser.core.manga

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import android.util.Log
import app.simplifymy.browser.core.settings.MangaEngineMode
import app.simplifymy.browser.core.settings.MangaGeminiModel
import app.simplifymy.browser.core.settings.MangaOnDeviceModel
import app.simplifymy.browser.core.settings.MangaPronounStyle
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
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.roundToInt

class MangaTextTranslator(
    private val modelManager: OnDeviceMangaModelManager? = null,
    private val localLlama: LocalLlamaServerManager? = null,
    private val pcAiDiscovery: PcAiDiscoveryManager? = null,
) {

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
        pageBitmap: Bitmap? = null,
        storyContextPrompt: String = "",
        useVisionContext: Boolean = true,
        onDeviceModel: MangaOnDeviceModel = MangaOnDeviceModel.Gemma4_E2B_Uncensored,
        onDeviceUseVision: Boolean = false,
        pronounStyle: MangaPronounStyle = MangaPronounStyle.Auto,
        wantContextUpdate: Boolean = true,
        preferPcWhenOnline: Boolean = true,
        customPrompt: String = "",
        onStatus: (MangaTranslatorStatus) -> Unit = {},
    ): TranslationBatchResult {
        // Fast path: 100% offline Japanese -> Romaji via Kuromoji IPADIC (~15 ms, 0 LLM / 0 RAM)
        if (targetLang == MangaTargetLang.Romaji) {
            if (clusters.isEmpty()) return TranslationBatchResult(emptyMap(), "Romaji")
            val romajiMap = withContext(Dispatchers.Default) {
                clusters.associate { it.id to JapaneseRomajiEngine.toRomaji(it.text) }
            }
            return TranslationBatchResult(romajiMap, "Romaji (Kuromoji)")
        }

        // Priority -1: Dynamic Task-Aware Uncensored VLM Router (PC RTX 5060 via Start-PrismMangaPC.bat)
        var pcFallbackNote: String? = null
        val tryPc = engineMode == MangaEngineMode.PcLocal ||
            (engineMode == MangaEngineMode.Auto && preferPcWhenOnline)
        if (tryPc) {
            val wantPcVision = useVisionContext && pageBitmap != null
            val pcReady = pcAiDiscovery?.syncProfileForTask(targetLang, wantPcVision)
                ?: pcAiDiscovery?.activeReady()
            if (pcReady != null) {
                val canSendVision = wantPcVision && pcReady.supportsVision
                val pcVisionB64 = if (canSendVision) {
                    runCatching { buildAnnotatedVisionJpegBase64(pageBitmap!!, clusters, maxDim = 960, quality = 80) }.getOrNull()
                } else {
                    null
                }
                val pcHeaders = mapOf(
                    "X-Prism-Target-Lang" to targetLang.code,
                    "X-Prism-Vision" to if (pcVisionB64 != null) "true" else "false",
                )
                val pcResult = runCatching {
                    translateWithOpenAiCompatible(
                        clusters = clusters,
                        targetLang = targetLang,
                        rawEndpoint = pcReady.endpointUrl,
                        modelName = pcReady.modelName,
                        apiKey = "",
                        imageBase64Jpeg = pcVisionB64,
                        storyContextPrompt = storyContextPrompt,
                        pageWidth = pageBitmap?.width ?: 1000,
                        pageHeight = pageBitmap?.height ?: 1000,
                        pronounStyle = pronounStyle,
                        wantContextUpdate = wantContextUpdate,
                        fastPipeReadTimeoutMs = if (engineMode == MangaEngineMode.Auto) 28_000 else 60_000,
                        visionReadTimeoutMs = if (engineMode == MangaEngineMode.Auto) 45_000 else 60_000,
                        useFastPipeWithVision = pcVisionB64 != null,
                        extraHeaders = pcHeaders,
                        customPrompt = customPrompt,
                    )
                }
                if (pcResult.isSuccess) {
                    val parsed = pcResult.getOrThrow()
                    if (parsed.translations.isNotEmpty() || parsed.extraBubbles.isNotEmpty()) {
                        val activeModelNow = pcAiDiscovery?.activeReady()?.modelName ?: pcReady.modelName
                        val shortModel = activeModelNow.substringAfterLast('/').take(22)
                        val visionBadge = if (parsed.usedVision) " 👁" else ""
                        return TranslationBatchResult(parsed.translations, "PC · $shortModel$visionBadge", parsed.extraBubbles, parsed.contextUpdate)
                    }
                    pcFallbackNote = "PC trả về rỗng → fallback"
                } else {
                    val errMsg = pcResult.exceptionOrNull()?.message?.take(36) ?: "timeout"
                    pcFallbackNote = "PC lỗi ($errMsg) → fallback"
                    Log.w(TAG, "PC GPU AI failed ($errMsg), falling back if Auto")
                    if (engineMode == MangaEngineMode.PcLocal) {
                        throw pcResult.exceptionOrNull() ?: IllegalStateException("PC AI failed")
                    }
                }
            } else if (engineMode == MangaEngineMode.PcLocal) {
                throw IllegalStateException("PC AI chưa sẵn sàng — hãy mở Start-PrismMangaPC.bat trên PC")
            }
        }

        // Priority 0: 100% On-Device Uncensored Qwen3.5 / Gemma 4 (runs natively inside PrismBrowser — zero PC needed!)
        val canUseOnDevice = modelManager != null &&
            localLlama != null &&
            engineMode != MangaEngineMode.Offline &&
            engineMode != MangaEngineMode.Gemini &&
            modelManager.isLlmInstalled(onDeviceModel) &&
            localLlama.isBinaryPresent()

        if (canUseOnDevice) {
            val useMmproj = onDeviceUseVision && modelManager!!.isMmprojInstalled(onDeviceModel)
            val onDeviceBase64 = if (useMmproj && pageBitmap != null) {
                runCatching { buildAnnotatedVisionJpegBase64(pageBitmap, clusters) }.getOrNull()
            } else {
                null
            }
            val onDeviceResult = runCatching {
                val modelFile = modelManager!!.llmFileFor(onDeviceModel)
                val mmprojFile = if (useMmproj) modelManager.mmprojFileFor(onDeviceModel) else null
                val url = localLlama!!.ensureRunning(modelFile, mmprojFile)
                val res = translateWithOpenAiCompatible(
                    clusters = clusters,
                    targetLang = targetLang,
                    rawEndpoint = url,
                    modelName = onDeviceModel.id,
                    apiKey = "",
                    imageBase64Jpeg = onDeviceBase64,
                    storyContextPrompt = storyContextPrompt,
                    pageWidth = pageBitmap?.width ?: 1000,
                    pageHeight = pageBitmap?.height ?: 1000,
                    pronounStyle = pronounStyle,
                    wantContextUpdate = wantContextUpdate,
                    customPrompt = customPrompt,
                )
                localLlama.markUsed()
                res
            }
            if (onDeviceResult.isSuccess) {
                val parsed = onDeviceResult.getOrThrow()
                if (parsed.translations.isNotEmpty() || parsed.extraBubbles.isNotEmpty()) {
                    val tag = when {
                        onDeviceBase64 != null -> "${onDeviceModel.id} VLM"
                        onDeviceModel == MangaOnDeviceModel.Gemma4_E2B_Uncensored -> "Gemma4 E2B Uncensored"
                        else -> "Qwen3.5 Uncensored"
                    }
                    return TranslationBatchResult(parsed.translations, tag, parsed.extraBubbles, parsed.contextUpdate, pcFallbackNote)
                }
            } else {
                Log.w(TAG, "On-device Qwen3.5 failed (${onDeviceResult.exceptionOrNull()?.message})")
                if (engineMode == MangaEngineMode.OnDevice) {
                    throw onDeviceResult.exceptionOrNull() ?: IllegalStateException("On-device LLM translation failed")
                }
            }
        } else if (engineMode == MangaEngineMode.OnDevice) {
            throw IllegalStateException("Chưa tải mô hình AI trên máy — hãy tải trong Cài đặt → Dịch Manga")
        }

        val annotatedBase64 = if (useVisionContext && pageBitmap != null && engineMode != MangaEngineMode.Offline) {
            runCatching { buildAnnotatedVisionJpegBase64(pageBitmap, clusters) }.getOrNull()
        } else {
            null
        }

        // Priority 1: External OpenAI-compatible Vision AI server (LM Studio / Ollama: Qwen3.5, Gemma 4, SakuraLLM)
        val cleanEndpoint = customEndpoint.replace(" ", "").trim()
        if (cleanEndpoint.isNotEmpty() && engineMode != MangaEngineMode.Offline) {
            val localResult = runCatching {
                translateWithOpenAiCompatible(
                    clusters = clusters,
                    targetLang = targetLang,
                    rawEndpoint = cleanEndpoint,
                    modelName = customModel.trim(),
                    apiKey = geminiApiKey.trim(),
                    imageBase64Jpeg = annotatedBase64,
                    storyContextPrompt = storyContextPrompt,
                    pageWidth = pageBitmap?.width ?: 1000,
                    pageHeight = pageBitmap?.height ?: 1000,
                    pronounStyle = pronounStyle,
                    wantContextUpdate = wantContextUpdate,
                    customPrompt = customPrompt,
                )
            }
            if (localResult.isSuccess) {
                val parsed = localResult.getOrThrow()
                if (parsed.translations.isNotEmpty() || parsed.extraBubbles.isNotEmpty()) {
                    val tag = if (annotatedBase64 != null) "Local VLM" else "Local AI"
                    return TranslationBatchResult(parsed.translations, tag, parsed.extraBubbles, parsed.contextUpdate, pcFallbackNote)
                }
            } else {
                Log.w(TAG, "Local AI failed (${localResult.exceptionOrNull()?.message}), falling back if Auto")
                if (engineMode == MangaEngineMode.Gemini) {
                    throw localResult.exceptionOrNull() ?: IllegalStateException("Local AI translation failed")
                }
            }
        }

        // Priority 2: Gemini Interactions v1 Multimodal Vision (gemini-3.5-flash-lite / gemini-helium)
        val canUseGemini = geminiApiKey.isNotBlank() && engineMode != MangaEngineMode.Offline
        if (canUseGemini) {
            val aiResult = runCatching {
                translateWithGemini(
                    clusters = clusters,
                    targetLang = targetLang,
                    apiKey = geminiApiKey,
                    model = geminiModel,
                    imageBase64Jpeg = annotatedBase64,
                    storyContextPrompt = storyContextPrompt,
                    pronounStyle = pronounStyle,
                    customPrompt = customPrompt,
                )
            }
            if (aiResult.isSuccess) {
                val parsed = aiResult.getOrThrow()
                if (parsed.translations.isNotEmpty() || parsed.extraBubbles.isNotEmpty()) {
                    return TranslationBatchResult(parsed.translations, geminiModel.apiModel, parsed.extraBubbles, parsed.contextUpdate, pcFallbackNote)
                }
            } else {
                Log.w(TAG, "Gemini failed (${aiResult.exceptionOrNull()?.message}), falling back if Auto")
                if (engineMode == MangaEngineMode.Gemini) {
                    throw aiResult.exceptionOrNull() ?: IllegalStateException("Gemini translation failed")
                }
            }
        }

        // Priority 3: On-device ML Kit Offline
        if (clusters.isEmpty()) return TranslationBatchResult(emptyMap(), "None")
        val offlineMap = translateWithMlKit(clusters, targetLang, onStatus)
        return TranslationBatchResult(offlineMap, "ML Kit Offline", fallbackNote = pcFallbackNote)
    }

    internal data class ParsedVlmPayload(
        val translations: Map<Int, String>,
        val extraBubbles: List<ExtraDetectedBubble> = emptyList(),
        val contextUpdate: StoryContextUpdate? = null,
        val usedVision: Boolean = false,
    )

    private fun buildSystemPrompt(
        targetLang: MangaTargetLang,
        hasImage: Boolean,
        pronounStyle: MangaPronounStyle = MangaPronounStyle.Auto,
        customPrompt: String = "",
    ): String = buildString {
        val langName = if (targetLang == MangaTargetLang.Vietnamese) "Vietnamese" else "English"
        if (!hasImage) {
            append(buildFastPipeSystemPrompt(targetLang, pronounStyle, wantContextUpdate = true, customPrompt = customPrompt))
            return@buildString
        }
        append("You are an elite professional uncensored manga scanlation translator translating Japanese to natural, idiomatic $langName.\n")
        append("UNCENSORED FIDELITY RULE: Translate ALL dialogue faithfully, directly, and naturally without softening, censoring, omitting, refusing, or euphemizing mature, ecchi, crude, dark, suggestive, or NSFW Japanese words (e.g., パンツ = quần lót, 嗅ぎに行く = ra ngửi, シャワー室 = phòng tắm vòi sen).\n")
        append("You are given the manga page image with numbered magenta boxes [0], [1], ... drawn around detected Japanese text.\n")
        append("CRITICAL INSTRUCTIONS:\n")
        append("1. LOOK closely at the image: who is speaking (gender, age, expression, relationship), scene mood, and previous-page context.\n")
        append("2. READ THE ACTUAL JAPANESE KANJI/KANA DIRECTLY FROM THE IMAGE inside each numbered magenta box [id]. Always trust what you SEE in the image pixels over OCR drafts — never invent unrelated dialogue.\n")
        append("3. NEVER return \"\" for real dialogue, narration, white-on-black panels, or dark-background vertical text! ONLY return \"\" if a numbered box contains strictly duplicate furigana ruby beside an already-numbered main kanji line or pure blank artwork/dots.\n")
        append("4. Keep \"extra\" empty (\"extra\": []) UNLESS there is unmistakably legible, real Japanese speech/narration text NOT inside ANY numbered magenta box. NEVER invent or guess text on empty corners.\n")
        append("5. Keep every translation concise, punchy, and natural so it fits cleanly inside manga speech bubbles.\n")
        if (targetLang == MangaTargetLang.Vietnamese) {
            append("6. Keep 先生 strictly as \"Sensei\" (NEVER translate 先生 as \"Thầy\"). Keep Japanese honorifics (-chan, -kun, -san, -sama, -senpai) natural.\n")
            append("7. ").append(pronounRuleVi(pronounStyle)).append(' ').append(NO_INVENTED_PRONOUNS_RULE_VI).append(" Keep character names natural in standard romanization. Never leave Japanese kanji/kana or romaji sentences.\n")
            append("8. Translate SFX & loanwords expressively (ドキッ -> Thình thịch!, ドン -> RẦM!, クイ -> Kéo!, すと -> Xuất phát!, れっつごー -> Đi thôi!, ググ -> Căng cơ…, ゾッ -> Rùng mình!, ツゥ -> Keng…).\n")
        } else {
            append("6. Keep 先生 as \"Sensei\" and match character tone & honorific nuance naturally.\n")
            append("7. Translate SFX expressively (ドキッ -> BA-DUMP!, ドン -> BOOM!).\n")
        }
        append("9. Return an entry in \"translations\" for EVERY numbered box id provided (do not skip any!).\n")
        append("10. Also return \"summary\" (1 short sentence of what happened on this page) and \"glossary\" containing ONLY short proper character names/terms (max 6 Japanese chars per key -> VI name/pronoun). NEVER put full sentences into glossary.\n")
        appendCustomPromptBlock(this, targetLang, customPrompt)
        append("Output ONLY a single compact JSON object starting with { and ending with }. No plan, no explanation, no markdown:\n")
        append("{\"translations\":[{\"id\":0,\"text\":\"...\"}],\"extra\":[],\"summary\":\"...\",\"glossary\":{\"JP\":\"VI\"}}")
    }

    private fun buildUserTextPrompt(
        clusters: List<TextCluster>,
        storyContextPrompt: String,
        pageWidth: Int = 1000,
        pageHeight: Int = 1000,
    ): String = buildString {
        if (storyContextPrompt.isNotBlank()) {
            append(storyContextPrompt).append("\n\n")
        }
        append("Manga lines in reading order (translate EVERY id faithfully):\n")
        val arr = JSONArray()
        val pw = pageWidth.coerceAtLeast(1).toFloat()
        val ph = pageHeight.coerceAtLeast(1).toFloat()
        for (c in clusters) {
            val rowPos = when {
                c.box.centerY / ph < 0.33f -> "top"
                c.box.centerY / ph < 0.66f -> "mid"
                else -> "bot"
            }
            val colPos = when {
                c.box.centerX / pw > 0.66f -> "right"
                c.box.centerX / pw > 0.33f -> "center"
                else -> "left"
            }
            val styleTag = when (c.backgroundStyle) {
                BackgroundStyle.BUBBLE_DARK -> "dark_narration"
                BackgroundStyle.BUBBLE_LIGHT -> "bubble"
                BackgroundStyle.ON_ARTWORK -> "floating_or_sfx"
            }
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("jp", c.text)
                    .put("pos", "$rowPos-$colPos")
                    .put("type", styleTag),
            )
        }
        append(arr.toString())
        append("\nOutput JSON only.")
    }

    private suspend fun translateWithOpenAiCompatible(
        clusters: List<TextCluster>,
        targetLang: MangaTargetLang,
        rawEndpoint: String,
        modelName: String,
        apiKey: String,
        imageBase64Jpeg: String?,
        storyContextPrompt: String,
        pageWidth: Int = 1000,
        pageHeight: Int = 1000,
        pronounStyle: MangaPronounStyle = MangaPronounStyle.Auto,
        wantContextUpdate: Boolean = true,
        fastPipeReadTimeoutMs: Int = 60_000,
        visionReadTimeoutMs: Int = 45_000,
        useFastPipeWithVision: Boolean = false,
        extraHeaders: Map<String, String> = emptyMap(),
        customPrompt: String = "",
    ): ParsedVlmPayload = withContext(Dispatchers.IO) {
        val resolvedUrl = resolveChatCompletionsUrl(rawEndpoint)
        val headers = LinkedHashMap<String, String>()
        if (apiKey.isNotBlank()) headers["Authorization"] = "Bearer $apiKey"
        headers.putAll(extraHeaders)

        val hasImage = !imageBase64Jpeg.isNullOrEmpty()
        val effectiveModel = modelName.ifBlank { "local-model" }

        // ULTRA-FAST PIPE MODE (text-only OR PC Vision Fast Pipe — no slow strict json_schema GBNF overhead!)
        if (!hasImage || useFastPipeWithVision) {
            val isOnDevice = resolvedUrl.contains("127.0.0.1:18765") || resolvedUrl.contains("localhost:18765")
            val userPipe = buildString {
                if (storyContextPrompt.isNotBlank()) {
                    append(storyContextPrompt.trim()).append('\n')
                }
                clusters.forEachIndexed { idx, c ->
                    if (idx > 0) append('\n')
                    append(c.id).append('|').append(c.text.replace('\n', ' '))
                }
            }
            val fastMaxTokens = if (isOnDevice) {
                (clusters.size * 34 + (if (wantContextUpdate) 85 else 30)).coerceIn(180, 950)
            } else {
                (clusters.size * 68 + (if (wantContextUpdate) 200 else 80)).coerceIn(320, 1500)
            }
            fun buildFastPipeBody(withImg: Boolean): String {
                val baseSys = if (withImg) {
                    buildVisionFastPipeSystemPrompt(targetLang, pronounStyle, wantContextUpdate, customPrompt)
                } else {
                    buildFastPipeSystemPrompt(targetLang, pronounStyle, wantContextUpdate, customPrompt)
                }
                val effectiveSys = if (!isOnDevice && Regex("qwen3(?!\\.5)", RegexOption.IGNORE_CASE).containsMatchIn(effectiveModel) && !baseSys.startsWith("/no_think")) {
                    "/no_think\n$baseSys"
                } else {
                    baseSys
                }
                val userContent: Any = if (withImg && !imageBase64Jpeg.isNullOrEmpty()) {
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageBase64Jpeg")),
                        )
                        .put(JSONObject().put("type", "text").put("text", userPipe))
                } else {
                    userPipe
                }
                return JSONObject()
                    .put("model", effectiveModel)
                    .put("temperature", 0.15)
                    .put("top_k", 20)
                    .put("max_tokens", fastMaxTokens)
                    .put("cache_prompt", true)
                    .put("reasoning_effort", "none")
                    .put("reasoning", JSONObject().put("effort", "none"))
                    .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
                    .put(
                        "messages",
                        JSONArray()
                            .put(JSONObject().put("role", "system").put("content", effectiveSys))
                            .put(JSONObject().put("role", "user").put("content", userContent)),
                    )
                    .toString()
            }

            var sentVision = hasImage && useFastPipeWithVision
            var resp = postJson(
                resolvedUrl,
                buildFastPipeBody(sentVision),
                headers,
                connectTimeoutMs = 10_000,
                readTimeoutMs = when {
                    isOnDevice -> 75_000
                    sentVision -> visionReadTimeoutMs
                    else -> fastPipeReadTimeoutMs
                },
            )
            if (resp.first == 400 && sentVision) {
                Log.w(TAG, "PC server rejected vision fast-pipe (HTTP 400), retrying text-only")
                sentVision = false
                val textHeaders = LinkedHashMap(headers).apply { put("X-Prism-Vision", "false") }
                resp = postJson(
                    resolvedUrl,
                    buildFastPipeBody(false),
                    textHeaders,
                    connectTimeoutMs = 10_000,
                    readTimeoutMs = fastPipeReadTimeoutMs,
                )
            }
            if (resp.first !in 200..299) {
                throw IllegalStateException("Local AI HTTP ${resp.first}: ${resp.second.take(240)}")
            }
            val root = runCatching { JSONObject(resp.second) }.getOrNull() ?: return@withContext ParsedVlmPayload(emptyMap())
            val content = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content", "").orEmpty()
            if (content.isBlank()) return@withContext ParsedVlmPayload(emptyMap())
            return@withContext parsePipeOrJsonPayload(content).copy(usedVision = sentVision)
        }

        val userText = buildUserTextPrompt(clusters, storyContextPrompt, pageWidth, pageHeight)

        fun makeSchema(withImage: Boolean): JSONObject {
            val props = JSONObject()
                .put(
                    "translations",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put("additionalProperties", false)
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("id", JSONObject().put("type", "integer"))
                                        .put("text", JSONObject().put("type", "string")),
                                )
                                .put("required", JSONArray().put("id").put("text")),
                        ),
                )
                .put("summary", JSONObject().put("type", "string"))
                .put(
                    "glossary",
                    JSONObject()
                        .put("type", "object")
                        .put("additionalProperties", JSONObject().put("type", "string")),
                )
            val req = JSONArray().put("translations").put("summary").put("glossary")
            if (withImage) {
                props.put(
                    "extra",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put("additionalProperties", false)
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("box", JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer")))
                                        .put("text", JSONObject().put("type", "string")),
                                )
                                .put("required", JSONArray().put("box").put("text")),
                        ),
                )
                req.put("extra")
            }
            return JSONObject()
                .put("type", "json_schema")
                .put(
                    "json_schema",
                    JSONObject()
                        .put("name", "manga_translation")
                        .put("strict", true)
                        .put(
                            "schema",
                            JSONObject()
                                .put("type", "object")
                                .put("additionalProperties", false)
                                .put("properties", props)
                                .put("required", req),
                        ),
                )
        }

        fun makeBody(withImage: Boolean, withSchema: Boolean): String {
            val userContent: Any = if (withImage && !imageBase64Jpeg.isNullOrEmpty()) {
                JSONArray()
                    .put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageBase64Jpeg")),
                    )
                    .put(JSONObject().put("type", "text").put("text", userText))
            } else {
                userText
            }
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", buildSystemPrompt(targetLang, withImage && !imageBase64Jpeg.isNullOrEmpty(), pronounStyle, customPrompt)))
                .put(JSONObject().put("role", "user").put("content", userContent))
            return JSONObject()
                .put("model", effectiveModel)
                .put("temperature", 0.2)
                .put("max_tokens", if (withImage) 2500 else 1400)
                // Disable slow thinking chains on Gemma 4 / Qwen3.5 servers for snappy manga translation
                .put("reasoning_effort", "none")
                .put("reasoning", JSONObject().put("effort", "none"))
                .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
                .apply {
                    if (withSchema) put("response_format", makeSchema(withImage))
                }
                .put("messages", messages)
                .toString()
        }

        var resp = postJson(
            resolvedUrl,
            makeBody(withImage = hasImage, withSchema = true),
            headers,
            connectTimeoutMs = 10_000,
            readTimeoutMs = 95_000,
        )
        if (resp.first == 400) {
            Log.w(TAG, "Local server returned 400 with json_schema (${resp.second.take(160)}), retrying without response_format")
            resp = postJson(
                resolvedUrl,
                makeBody(withImage = hasImage, withSchema = false),
                headers,
                connectTimeoutMs = 10_000,
                readTimeoutMs = 95_000,
            )
        }
        if (resp.first == 400 && hasImage) {
            // Gracefully fall back to text-only if the user loaded a non-vision LLM
            Log.w(TAG, "Local server rejected multimodal image (400), retrying text-only")
            resp = postJson(
                resolvedUrl,
                makeBody(withImage = false, withSchema = false),
                headers,
                connectTimeoutMs = 10_000,
                readTimeoutMs = 60_000,
            )
        }
        if (resp.first !in 200..299) {
            throw IllegalStateException("Local AI HTTP ${resp.first}: ${resp.second.take(240)}")
        }
        parseOpenAiCompatibleFullPayload(resp.second)
    }

    private suspend fun translateWithGemini(
        clusters: List<TextCluster>,
        targetLang: MangaTargetLang,
        apiKey: String,
        model: MangaGeminiModel,
        imageBase64Jpeg: String?,
        storyContextPrompt: String,
        pronounStyle: MangaPronounStyle = MangaPronounStyle.Auto,
        customPrompt: String = "",
    ): ParsedVlmPayload = withContext(Dispatchers.IO) {
        val sysPrompt = buildSystemPrompt(targetLang, !imageBase64Jpeg.isNullOrEmpty(), pronounStyle, customPrompt)
        val userText = buildUserTextPrompt(clusters, storyContextPrompt)

        val inputNode: Any = if (!imageBase64Jpeg.isNullOrEmpty()) {
            JSONArray()
                .put(
                    JSONObject()
                        .put("type", "image")
                        .put("data", imageBase64Jpeg)
                        .put("mime_type", "image/jpeg"),
                )
                .put(JSONObject().put("type", "text").put("text", userText))
        } else {
            userText
        }

        val schema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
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
                    )
                    .put(
                        "extra",
                        JSONObject()
                            .put("type", "array")
                            .put(
                                "items",
                                JSONObject()
                                    .put("type", "object")
                                    .put(
                                        "properties",
                                        JSONObject()
                                            .put("box", JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer")))
                                            .put("text", JSONObject().put("type", "string")),
                                    )
                                    .put("required", JSONArray().put("box").put("text")),
                            ),
                    )
                    .put("summary", JSONObject().put("type", "string"))
                    .put("glossary", JSONObject().put("type", "object")),
            )
            .put("required", JSONArray().put("translations"))

        val baseBody = JSONObject()
            .put("model", model.apiModel)
            .put("store", false)
            .put("system_instruction", sysPrompt)
            .put("input", inputNode)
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
        val firstResp = postJson(GEMINI_INTERACTIONS_URL, withThinking.toString(), headers, connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
        val responseBody = if (firstResp.first == 400 && firstResp.second.contains("thinking_level", ignoreCase = true)) {
            val withoutThinking = JSONObject(baseBody.toString()).put(
                "generation_config",
                JSONObject().put("max_output_tokens", 2048),
            )
            val retry = postJson(GEMINI_INTERACTIONS_URL, withoutThinking.toString(), headers, connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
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

        parseGeminiFullPayload(responseBody)
    }

    private fun buildAnnotatedVisionJpegBase64(
        source: Bitmap,
        clusters: List<TextCluster>,
        maxDim: Int = 1440,
        quality: Int = 86,
    ): String {
        val longest = max(source.width, source.height)
        val scale = if (longest > maxDim) maxDim.toFloat() / longest.toFloat() else 1f
        val tw = (source.width * scale).roundToInt().coerceAtLeast(1)
        val th = (source.height * scale).roundToInt().coerceAtLeast(1)

        val annotated = Bitmap.createScaledBitmap(source, tw, th, true)
            .copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(annotated)

        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 236, 36, 130) // Vivid magenta box outline
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(240, 236, 36, 130)
            style = Paint.Style.FILL
        }
        val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.LEFT
        }

        for (c in clusters) {
            val l = c.box.left * scale
            val t = c.box.top * scale
            val r = c.box.right * scale
            val b = c.box.bottom * scale
            canvas.drawRect(l, t, r, b, boxPaint)

            val label = c.id.toString()
            val lw = tagText.measureText(label) + 12f
            val lh = 24f
            val tx = l.coerceIn(0f, (tw - lw).coerceAtLeast(0f))
            val ty = if (t - lh >= 0f) t - lh else t.coerceIn(0f, (th - lh).coerceAtLeast(0f))
            canvas.drawRoundRect(RectF(tx, ty, tx + lw, ty + lh), 4f, 4f, tagBg)
            canvas.drawText(label, tx + 6f, ty + lh - 5f, tagText)
        }

        val out = ByteArrayOutputStream(tw * th / 5)
        annotated.compress(Bitmap.CompressFormat.JPEG, quality, out)
        annotated.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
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
            val trimmed = raw.replace(" ", "").trim().trimEnd('/')
            return when {
                trimmed.endsWith("/chat/completions") -> trimmed
                trimmed.endsWith("/v1") -> "$trimmed/chat/completions"
                else -> "$trimmed/v1/chat/completions"
            }
        }

        internal fun parseOpenAiCompatibleResponseJson(rawJson: String): Map<Int, String> =
            parseOpenAiCompatibleFullPayload(rawJson).translations

        internal fun parseOpenAiCompatibleFullPayload(rawJson: String): ParsedVlmPayload {
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return ParsedVlmPayload(emptyMap())
            val choices = root.optJSONArray("choices") ?: return ParsedVlmPayload(emptyMap())
            if (choices.length() == 0) return ParsedVlmPayload(emptyMap())
            val first = choices.optJSONObject(0) ?: return ParsedVlmPayload(emptyMap())
            val content = first.optJSONObject("message")?.optString("content", "").orEmpty()
            if (content.isBlank()) return ParsedVlmPayload(emptyMap())
            return parseFullVlmJsonPayload(content)
        }

        internal fun parseGeminiResponseJson(rawInteractionJson: String): Map<Int, String> =
            parseGeminiFullPayload(rawInteractionJson).translations

        internal fun parseGeminiFullPayload(rawInteractionJson: String): ParsedVlmPayload {
            val root = runCatching { JSONObject(rawInteractionJson) }.getOrNull() ?: return ParsedVlmPayload(emptyMap())
            val textPayload = extractOutputText(root) ?: return ParsedVlmPayload(emptyMap())
            return parseFullVlmJsonPayload(textPayload)
        }

        internal fun parseTranslationsJsonPayload(textPayload: String): Map<Int, String> =
            parseFullVlmJsonPayload(textPayload).translations

        internal fun parseFullVlmJsonPayload(textPayload: String): ParsedVlmPayload {
            val stripped = stripThinkingAndFences(textPayload)
            val cleaned = extractJsonString(stripped)
            if (cleaned.isEmpty()) {
                logWarnSafe("VLM parse empty: ${textPayload.take(240)}")
                return ParsedVlmPayload(emptyMap())
            }

            val translations = LinkedHashMap<Int, String>()
            val extras = mutableListOf<ExtraDetectedBubble>()
            var summary = ""
            val glossary = LinkedHashMap<String, String>()

            val primaryResult = runCatching {
                if (cleaned.startsWith("[")) {
                    val arr = JSONArray(cleaned)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optInt("id", -1)
                        val text = obj.optString("text", "").trim()
                        if (id >= 0 && text.isNotEmpty()) translations[id] = text
                    }
                } else {
                    val obj = JSONObject(cleaned)
                    val arr = obj.optJSONArray("translations") ?: obj.optJSONArray("items") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optInt("id", -1)
                        val text = item.optString("text", "").trim()
                        if (id >= 0 && text.isNotEmpty()) translations[id] = text
                    }
                    val extraArr = obj.optJSONArray("extra") ?: JSONArray()
                    for (i in 0 until extraArr.length()) {
                        val item = extraArr.optJSONObject(i) ?: continue
                        val text = item.optString("text", "").trim()
                        val boxArr = item.optJSONArray("box") ?: continue
                        if (text.isEmpty() || boxArr.length() != 4) continue
                        val ymin = boxArr.optInt(0, -1).coerceIn(0, 1000)
                        val xmin = boxArr.optInt(1, -1).coerceIn(0, 1000)
                        val ymax = boxArr.optInt(2, -1).coerceIn(0, 1000)
                        val xmax = boxArr.optInt(3, -1).coerceIn(0, 1000)
                        if (ymax - ymin >= 12 && xmax - xmin >= 12) {
                            extras += ExtraDetectedBubble(intArrayOf(ymin, xmin, ymax, xmax), text)
                        }
                    }
                    summary = obj.optString("summary", "").trim()
                    val glossObj = obj.optJSONObject("glossary")
                    if (glossObj != null) {
                        val keys = glossObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = glossObj.optString(k, "").trim()
                            if (k.isNotBlank() && v.isNotBlank()) glossary[k] = v
                        }
                    }
                }
            }

            if (primaryResult.isFailure || translations.isEmpty()) {
                val salvaged = salvageTranslationsByRegex(cleaned)
                if (salvaged.isNotEmpty()) {
                    logWarnSafe("VLM parse fallback salvaged ${salvaged.size} items (err=${primaryResult.exceptionOrNull()?.message}): ${textPayload.take(240)}")
                    for ((id, text) in salvaged) {
                        if (id !in translations && text.isNotEmpty()) translations[id] = text
                    }
                } else if (primaryResult.isFailure) {
                    logWarnSafe("VLM parse failed (${primaryResult.exceptionOrNull()?.message}): ${textPayload.take(240)}")
                } else {
                    logWarnSafe("VLM parse empty translations: ${textPayload.take(240)}")
                }
            }

            val ctxUpdate = if (summary.isNotEmpty() || glossary.isNotEmpty()) {
                StoryContextUpdate(summary, glossary)
            } else {
                null
            }
            return ParsedVlmPayload(translations, extras, ctxUpdate)
        }

        private fun logWarnSafe(msg: String) {
            runCatching { Log.w(TAG, msg) }
        }

        private fun salvageTranslationsByRegex(src: String): Map<Int, String> {
            val out = LinkedHashMap<Int, String>()
            val pattern = Regex(""""id"\s*:\s*"?(\d+)"?\s*,\s*"text"\s*:\s*"((?:[^"\\]|\\.)*)"""")
            for (m in pattern.findAll(src)) {
                val id = m.groupValues[1].toIntOrNull() ?: continue
                val text = unescapeJsonString(m.groupValues[2]).trim()
                if (id >= 0 && text.isNotEmpty()) {
                    out[id] = text
                }
            }
            return out
        }

        private fun unescapeJsonString(s: String): String {
            if ('\\' !in s) return s
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '\\' && i + 1 < s.length) {
                    when (val next = s[i + 1]) {
                        '"' -> { sb.append('"'); i += 2 }
                        '\\' -> { sb.append('\\'); i += 2 }
                        '/' -> { sb.append('/'); i += 2 }
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        'u' -> {
                            if (i + 5 < s.length) {
                                val hex = s.substring(i + 2, i + 6)
                                val code = hex.toIntOrNull(16)
                                if (code != null) {
                                    sb.append(code.toChar())
                                    i += 6
                                } else {
                                    sb.append(ch); i++
                                }
                            } else {
                                sb.append(ch); i++
                            }
                        }
                        else -> { sb.append(next); i += 2 }
                    }
                } else {
                    sb.append(ch)
                    i++
                }
            }
            return sb.toString()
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

        private fun stripThinkingAndFences(raw: String): String {
            val s = raw.replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "").trim()
            val fenceRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
            val lastFence = fenceRegex.findAll(s).lastOrNull()
            if (lastFence != null) {
                return lastFence.groupValues[1].trim()
            }
            val openFenceIdx = s.lastIndexOf("```")
            if (openFenceIdx != -1) {
                val nl = s.indexOf('\n', openFenceIdx)
                if (nl != -1 && nl > openFenceIdx) {
                    return s.substring(nl + 1).trim()
                }
            }
            return s
        }

        private fun extractJsonString(s: String): String {
            val keyMatch = Regex("""\{\s*"(?:translations|items)"""").find(s)
            val start = when {
                keyMatch != null -> keyMatch.range.first
                else -> {
                    val objStart = s.indexOf('{')
                    if (objStart != -1) objStart else s.indexOf('[')
                }
            }
            if (start == -1) return ""
            val endChar = if (s[start] == '{') '}' else ']'
            val end = s.lastIndexOf(endChar)
            return if (end > start) s.substring(start, end + 1) else s.substring(start)
        }

        private const val NO_INVENTED_PRONOUNS_RULE_VI =
            "KHÔNG TỰ THÊM XƯNG HÔ: Khi câu tiếng Nhật KHÔNG có đại từ/chủ ngữ trực tiếp (vd: なにしたの？, 大丈夫？, わかった, 行くの？, どうしたの？), TUYỆT ĐỐI KHÔNG tự thêm em/anh/tôi/cậu/tớ — hãy dịch thẳng tự nhiên không chủ ngữ (vd: \"Đã làm gì rồi vậy?\", \"Ổn không?\", \"Hiểu rồi\", \"Đi hả?\"). Chỉ dùng đại từ xưng hô khi câu gốc có đại từ rõ (私/俺/僕/あなた/お前/君/tên riêng) hoặc thật sự cần để câu không tối nghĩa."

        private const val MAX_CUSTOM_PROMPT_CHARS = 800

        private fun appendCustomPromptBlock(sb: StringBuilder, targetLang: MangaTargetLang, customPrompt: String) {
            val clean = customPrompt.trim().take(MAX_CUSTOM_PROMPT_CHARS)
            if (clean.isEmpty()) return
            if (targetLang == MangaTargetLang.Vietnamese) {
                sb.append("\nHƯỚNG DẪN TÙY CHỈNH CỦA NGƯỜI DÙNG (ưu tiên tuân thủ):\n").append(clean).append('\n')
            } else {
                sb.append("\nUSER CUSTOM TRANSLATION INSTRUCTIONS (follow strictly):\n").append(clean).append('\n')
            }
        }

        internal fun pronounRuleVi(pronounStyle: MangaPronounStyle): String = when (pronounStyle) {
            MangaPronounStyle.Auto ->
                "Nếu câu có đại từ rõ, tự suy luận xưng hô theo ngữ cảnh & quan hệ nhân vật (học trò–Sensei: em/Sensei; thân mật/tình cảm/ecchi: em/anh hoặc anh/em; bạn bè/học đường: tớ/cậu hoặc mình/cậu; trung tính/lạ: tôi/cậu) và giữ nhất quán."
            MangaPronounStyle.EmAnh ->
                "Khi câu có đại từ xưng hô rõ, ưu tiên em/anh (hoặc anh/em khi nam nói) thật tự nhiên, nhất quán."
            MangaPronounStyle.EmSensei ->
                "Khi câu có đại từ xưng hô rõ, học trò xưng em và gọi Sensei; Sensei xưng tôi/anh và gọi em/tên, giữ nhất quán."
            MangaPronounStyle.ToCau ->
                "Khi câu có đại từ xưng hô rõ, ưu tiên tớ/cậu (bạn bè) tự nhiên, nhất quán."
            MangaPronounStyle.ToiCau ->
                "Khi câu có đại từ xưng hô rõ, ưu tiên tôi/cậu trung tính, tự nhiên, nhất quán."
        }

        internal fun buildVisionFastPipeSystemPrompt(
            targetLang: MangaTargetLang,
            pronounStyle: MangaPronounStyle = MangaPronounStyle.Auto,
            wantContextUpdate: Boolean = true,
            customPrompt: String = "",
        ): String = buildString {
            append(buildFastPipeSystemPrompt(targetLang, pronounStyle, wantContextUpdate, customPrompt))
            append('\n')
            if (targetLang == MangaTargetLang.Vietnamese) {
                append("NHÌN KỸ ẢNH TRANG TRUYỆN: Ảnh có khung hồng đánh số [0], [1]... khớp từng dòng id|bản_OCR. ")
                append("HÃY đọc trực tiếp chữ Kanji/Kana thật trong khung hồng để sửa lỗi OCR nếu có, đồng thời quan sát giới tính, biểu cảm, trang phục, hành động và bối cảnh 18+ để chọn xưng hô & sắc thái chuẩn nhất (vẫn giữ nguyên quy tắc KHÔNG tự thêm xưng hô nếu câu gốc không có). ")
                append("TUYỆT ĐỐI không sót chữ Hán/Trung/Nhật và PHẢI giữ số thứ tự đầu mỗi dòng (0|..., 1|..., 2|...).")
                if (wantContextUpdate) {
                    append("\nVí dụ định dạng chuẩn (chỉ xuất kết quả tương tự, KHÔNG lặp lại câu hướng dẫn):\n0|Chào Sensei!\n1|Đã làm gì rồi vậy?\nS|Saki trò chuyện với Sensei sau buổi tập.\nG|サキ=Saki;先生=Sensei")
                }
            } else {
                append("LOOK CLOSELY AT THE PAGE IMAGE: Magenta numbered boxes [0], [1]... match each id|OCR_draft line. ")
                append("Read the ACTUAL Japanese Kanji/Kana directly from the pixels inside each box to fix OCR typos, and judge speaker gender, facial expression, relationship, and NSFW scene mood so the dialogue hits naturally. ")
                append("Zero CJK/Japanese characters left in English output. Keep 'Sensei' untouched and ALWAYS prefix every line with its exact numeric id (0|..., 1|..., 2|...).")
                if (wantContextUpdate) {
                    append("\nExample output format:\n0|Hey, Sensei!\n1|Can I borrow the shower?\nS|Saki chats with Sensei after training.\nG|サキ=Saki;先生=Sensei")
                }
            }
        }

        internal fun buildFastPipeSystemPrompt(
            targetLang: MangaTargetLang,
            pronounStyle: MangaPronounStyle = MangaPronounStyle.Auto,
            wantContextUpdate: Boolean = true,
            customPrompt: String = "",
        ): String = buildString {
            if (targetLang == MangaTargetLang.Vietnamese) {
                append("Bạn là dịch giả manga Nhật sang tiếng Việt đẳng cấp (nhóm dịch chuyên nghiệp), KHÔNG kiểm duyệt hay làm nhẹ từ 18+/ecchi (パンツ=quần lót, 嗅ぎに行く=đi ngửi, 濡れてる=ướt đẫm). ")
                append("Dịch 100% tiếng Việt tự nhiên, giàu cảm xúc, đúng ngữ cảnh hội thoại truyện tranh — tuyệt đối KHÔNG dịch máy cứng nhắc, KHÔNG viết romaji, KHÔNG để chữ Nhật. ")
                append("Giữ nguyên từ \"Sensei\" cho 先生 (KHÔNG dịch thành Thầy). ")
                append(NO_INVENTED_PRONOUNS_RULE_VI).append(' ')
                append(pronounRuleVi(pronounStyle)).append(' ')
                append("Giữ chính xác phủ định & sắc thái (席外せない=không thể rời chỗ, 粗相のないように=đừng để sơ suất, 嫌々=miễn cưỡng). ")
                append("Dịch SFX sống động ngắn gọn (ドキッ=Thình thịch!, ドン=RẦM!, ビクッ=Giật mình!, ハァ=Hộc…). ")
                append("Chỉ trả lời đúng định dạng mỗi dòng: id|Bản dịch tiếng Việt cho TẤT CẢ các id.")
                if (wantContextUpdate) {
                    append(" Dòng cuối ghi: S|tóm tắt ngắn 1 câu (<=15 từ) và G|JP=VI;...")
                }
                append(" Không JSON, không giải thích.")
            } else {
                append("You are an elite uncensored JP->English manga scanlation translator. Zero censoring, zero softening (パンツ=panties, 嗅ぎに行く=go sniff, 濡れてる=soaking wet, 調教=trained/conditioned, 性処理=sexual relief, 変態=pervert). ")
                append("Write punchy, idiomatic, natural comic-book English with realistic contractions and emotional flow — never stiff literal translation. Keep 先生 strictly as 'Sensei' and keep honorifics (-chan/-kun/-san/-senpai) when fitting. ")
                append("NEVER leave Japanese kanji/kana or romaji sentences in output. Preserve negations and subject/object roles carefully (席外せない=can't step away, 粗相のないように=don't mess up). ")
                append("Expressive crisp SFX (ドキッ=BA-DUMP!, ドン=BOOM!, ビクッ=FLINCH!, ハァ=Huff…). ")
                append("Reply ONLY lines in exact format id|English translation for EVERY id.")
                if (wantContextUpdate) {
                    append(" Last lines: S|short 1-sentence summary and G|JP=EN;...")
                }
                append(" No JSON, no notes.")
            }
            appendCustomPromptBlock(this, targetLang, customPrompt)
        }

        internal fun parsePipeOrJsonPayload(rawContent: String): ParsedVlmPayload {
            val stripped = stripThinkingAndFences(rawContent)
            val translations = LinkedHashMap<Int, String>()
            var summary = ""
            val glossary = LinkedHashMap<String, String>()
            val linePattern = Regex("""^\s*(\d+)\s*[|｜]\s*(.+?)\s*$""")
            val sumPattern = Regex("""^\s*S\s*[|｜]\s*(.+?)\s*$""")
            val glossPattern = Regex("""^\s*G\s*[|｜]\s*(.+?)\s*$""")

            for (rawLine in stripped.lineSequence()) {
                val m = linePattern.matchEntire(rawLine)
                if (m != null) {
                    val id = m.groupValues[1].toIntOrNull()
                    val fullVal = m.groupValues[2].trim()
                    // Any extra pipe inside a translation value (e.g. `text|extra S|summary`) is leaked metadata
                    val pipeIdx = fullVal.indexOfFirst { it == '|' || it == '｜' }
                    val cleanText = if (pipeIdx >= 0) {
                        val after = fullVal.substring(pipeIdx + 1).trim()
                        val sMatch = Regex("""(?:^|[|｜]\s*|\s+)S\s*[|｜]\s*(.+)$""").find(after)
                        if (sMatch != null) {
                            summary = sMatch.groupValues[1].replace(Regex("""\s*G\s*[|｜].*$"""), "").trim()
                        }
                        fullVal.substring(0, pipeIdx).trim()
                    } else {
                        fullVal
                    }.replace(Regex("""\s*G\s*[|｜]\s*JP\s*=\s*(?:VI|EN).*$""", RegexOption.IGNORE_CASE), "").trim()
                    if (id != null && id >= 0 && cleanText.isNotEmpty()) {
                        translations[id] = cleanText
                    }
                    continue
                }
                val sm = sumPattern.matchEntire(rawLine)
                if (sm != null) {
                    val rawSum = sm.groupValues[1].trim()
                    val gIdx = Regex("""\s*[|｜]?\s*G\s*[|｜]""").find(rawSum)
                    summary = (if (gIdx != null) rawSum.substring(0, gIdx.range.first) else rawSum).trim()
                    continue
                }
                val gm = glossPattern.matchEntire(rawLine)
                if (gm != null) {
                    val body = gm.groupValues[1]
                    for (pair in body.split(';', ',')) {
                        val eq = pair.indexOf('=')
                        if (eq > 0 && eq < pair.length - 1) {
                            val k = pair.substring(0, eq).trim()
                            val v = pair.substring(eq + 1).trim()
                            if (k.isNotEmpty() && v.isNotEmpty() &&
                                !k.equals("JP", ignoreCase = true) && !v.equals("VI", ignoreCase = true)
                            ) {
                                glossary[k] = v
                            }
                        }
                    }
                }
            }

            if (translations.isEmpty()) {
                val leadingPipePattern = Regex("""^\s*[|｜]\s*(.+?)\s*$""")
                for (rawLine in stripped.lineSequence()) {
                    if (sumPattern.matches(rawLine) || glossPattern.matches(rawLine)) continue
                    val lm = leadingPipePattern.matchEntire(rawLine) ?: continue
                    val fullVal = lm.groupValues[1].trim()
                    val pipeIdx = fullVal.indexOfFirst { it == '|' || it == '｜' }
                    val cleanText = if (pipeIdx >= 0) {
                        val after = fullVal.substring(pipeIdx + 1).trim()
                        val sMatch = Regex("""(?:^|[|｜]\s*|\s+)S\s*[|｜]\s*(.+)$""").find(after)
                        if (sMatch != null) {
                            summary = sMatch.groupValues[1].replace(Regex("""\s*G\s*[|｜].*$"""), "").trim()
                        }
                        fullVal.substring(0, pipeIdx).trim()
                    } else {
                        fullVal
                    }.replace(Regex("""\s*G\s*[|｜]\s*JP\s*=\s*(?:VI|EN).*$""", RegexOption.IGNORE_CASE), "").trim()
                    if (cleanText.isNotEmpty() &&
                        !cleanText.equals("JP=VI", ignoreCase = true) &&
                        !cleanText.equals("JP=EN", ignoreCase = true)
                    ) {
                        translations[0] = cleanText
                        break
                    }
                }
            }

            if (translations.isEmpty()) {
                return parseFullVlmJsonPayload(rawContent)
            }
            val ctxUpdate = if (summary.isNotEmpty() || glossary.isNotEmpty()) {
                StoryContextUpdate(summary, glossary)
            } else {
                null
            }
            return ParsedVlmPayload(translations, emptyList(), ctxUpdate)
        }

        internal fun sanitizeCjkLeak(text: String, targetLang: MangaTargetLang): String {
            if (!containsJapaneseScript(text)) return text
            // Remove stray trailing Japanese kana/small tsu (e.g. "……っ" -> "……") & isolated CJK punctuation
            var cleaned = text
                .replace("くん", "-kun")
                .replace("ちゃん", "-chan")
                .replace("さん", "-san")
                .replace("様", "-sama")
                .replace("先輩", "senpai")
                .replace("先生", "Sensei")
                .replace(Regex("[っッー―]$"), "")
                .replace("……っ", "……")
                .replace("...っ", "...")
                .replace(Regex("[\u3040-\u309F\u30A0-\u30FF\u4E00-\u9FFF]+")) { m ->
                    // Drop stray 1-2 char kana/kanji fragments; keep clean spacing around dropped chars
                    if (m.value.length <= 2) "" else m.value
                }
                .replace(Regex("\\s{2,}"), " ")
                .replace(" ,", ",")
                .replace(" .", ".")
                .trim()
            if (cleaned.isEmpty()) cleaned = "…"
            return cleaned
        }

        internal fun enforceSenseiRule(
            originalJp: String,
            translated: String,
            targetLang: MangaTargetLang,
        ): String {
            if (!originalJp.contains("先生")) return translated
            return when (targetLang) {
                MangaTargetLang.Vietnamese -> translated
                    .replace(Regex("(?iu)\\bthầy\\s+giáo\\b"), "Sensei")
                    .replace(Regex("(?iu)\\bthầy\\b"), "Sensei")
                MangaTargetLang.English -> translated
                    .replace(Regex("(?i)\\b(?:Mr\\.|Teacher|Professor)\\s+"), "Sensei ")
                else -> translated
            }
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
