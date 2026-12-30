package app.simplifymy.browser.core.manga

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * SOTA on-device Japanese Manga detector + OCR powered by:
 *  - `comic-text-detector.onnx` (YOLOv5 block detector + pixel segmentation mask)
 *  - `manga-ocr` INT8 ONNX (`encoder_model_int8.onnx` + `decoder_model_int8.onnx` + `vocab.txt`)
 *
 * Reads vertical/horizontal kanji, furigana, white-on-black narration, and edge boxes far more
 * accurately than generic ML Kit OCR while outputting a pixel-level text mask for spotless cleaning.
 */
class OnnxMangaOcrEngine(private val modelManager: OnDeviceMangaModelManager) {

    private val mutex = Mutex()
    private var env: OrtEnvironment? = null
    private var ctdSession: OrtSession? = null
    private var encSession: OrtSession? = null
    private var decSession: OrtSession? = null
    private var vocab: List<String> = emptyList()

    fun isAvailable(): Boolean = modelManager.isOcrPackInstalled()

    suspend fun recognize(bitmap: Bitmap): OcrPageResult = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureLoaded()
            val ctd = ctdSession ?: throw IllegalStateException("CTD session unavailable")
            val enc = encSession ?: throw IllegalStateException("OCR encoder unavailable")
            val dec = decSession ?: throw IllegalStateException("OCR decoder unavailable")
            val environment = env ?: throw IllegalStateException("ORT environment unavailable")

            val origW = bitmap.width
            val origH = bitmap.height

            // 1. Run comic-text-detector.onnx (letterboxed 1024x1024)
            val det = runDetector(environment, ctd, bitmap)
            if (det.boxes.isEmpty()) {
                return@withLock OcrPageResult(emptyList(), det.segMask, "CTD+MangaOCR")
            }

            // 2. Run manga-ocr INT8 on each detected block (with 2x vertical gutter split for dense multi-column bubbles!)
            val lines = ArrayList<OcrLine>(det.boxes.size)
            for (rawBox in det.boxes) {
                val pad = max(8, (min(rawBox.width, rawBox.height) * 0.10f).roundToInt()).coerceAtMost(24)
                val cropBox = rawBox.expanded(pad, origW, origH)
                if (cropBox.width < 10 || cropBox.height < 10) continue

                val crop = Bitmap.createBitmap(bitmap, cropBox.left, cropBox.top, cropBox.width, cropBox.height)
                val text = try {
                    runMangaOcrSmart(environment, enc, dec, crop)
                } catch (e: Throwable) {
                    Log.w(TAG, "OCR failed on crop $cropBox: ${e.message}")
                    ""
                } finally {
                    if (crop !== bitmap) crop.recycle()
                }
                val cleaned = text.trim()
                if (cleaned.isEmpty() || !containsJapaneseScript(cleaned)) continue
                // Skip pure ellipsis/dot-noise boxes
                if (cleaned.all { it in "…・。.、〜～ー―!?！？ " }) continue

                val isVertical = rawBox.height > rawBox.width * 1.15f
                lines += OcrLine(
                    text = cleaned,
                    box = rawBox,
                    vertical = isVertical,
                    elementBoxes = listOf(rawBox),
                )
            }

            OcrPageResult(lines, det.segMask, "CTD+MangaOCR")
        }
    }

    /** Detects only bounding boxes + pixel segmentation mask (fast, lets caller split giant boxes with ML Kit before OCR). */
    suspend fun detectOnly(bitmap: Bitmap): Pair<List<BoxRect>, MangaSegMask> = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureLoaded()
            val ctd = ctdSession ?: throw IllegalStateException("CTD session unavailable")
            val environment = env ?: throw IllegalStateException("ORT environment unavailable")
            val det = runDetector(environment, ctd, bitmap)
            det.boxes to det.segMask
        }
    }

    /** Recognizes Japanese text inside specific missed [extraBoxes] (e.g. from ML Kit recall pass). */
    suspend fun recognizeCrops(bitmap: Bitmap, extraBoxes: List<BoxRect>): List<OcrLine> = withContext(Dispatchers.Default) {
        if (extraBoxes.isEmpty()) return@withContext emptyList()
        mutex.withLock {
            ensureLoaded()
            val enc = encSession ?: return@withLock emptyList()
            val dec = decSession ?: return@withLock emptyList()
            val environment = env ?: return@withLock emptyList()
            val origW = bitmap.width
            val origH = bitmap.height
            val out = ArrayList<OcrLine>(extraBoxes.size)
            for (rawBox in extraBoxes) {
                val pad = max(8, (min(rawBox.width, rawBox.height) * 0.12f).roundToInt()).coerceAtMost(24)
                val cropBox = rawBox.expanded(pad, origW, origH)
                if (cropBox.width < 12 || cropBox.height < 12) continue
                val crop = Bitmap.createBitmap(bitmap, cropBox.left, cropBox.top, cropBox.width, cropBox.height)
                val text = try {
                    runMangaOcrSmart(environment, enc, dec, crop)
                } catch (_: Throwable) {
                    ""
                } finally {
                    if (crop !== bitmap) crop.recycle()
                }
                val cleaned = text.trim()
                if (cleaned.isEmpty() || !containsJapaneseScript(cleaned)) continue
                if (cleaned.all { it in "…・。.、〜～ー―!?！？ " }) continue
                out += OcrLine(
                    text = cleaned,
                    box = rawBox,
                    vertical = rawBox.height > rawBox.width * 1.15f,
                    elementBoxes = listOf(rawBox),
                )
            }
            out
        }
    }

    suspend fun release() = mutex.withLock {
        runCatching { ctdSession?.close() }
        runCatching { encSession?.close() }
        runCatching { decSession?.close() }
        ctdSession = null
        encSession = null
        decSession = null
        vocab = emptyList()
    }

    private fun ensureLoaded() {
        if (ctdSession != null && encSession != null && decSession != null && vocab.isNotEmpty()) return
        val environment = env ?: OrtEnvironment.getEnvironment().also { env = it }

        val ctdFile = modelManager.fileFor(OnDeviceMangaModelManager.CTD_FILE)
        val encFile = modelManager.fileFor(OnDeviceMangaModelManager.OCR_ENCODER_FILE)
        val decFile = modelManager.fileFor(OnDeviceMangaModelManager.OCR_DECODER_FILE)
        val vocabFile = modelManager.fileFor(OnDeviceMangaModelManager.OCR_VOCAB_FILE)

        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(6)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        Log.i(TAG, "Loading ONNX manga OCR sessions...")
        ctdSession = environment.createSession(ctdFile.absolutePath, opts)
        encSession = environment.createSession(encFile.absolutePath, opts)
        decSession = environment.createSession(decFile.absolutePath, opts)
        vocab = vocabFile.readLines(Charsets.UTF_8)
        Log.i(TAG, "ONNX manga OCR ready (vocab=${vocab.size})")
    }

    private data class DetectionOutput(
        val boxes: List<BoxRect>,
        val segMask: MangaSegMask,
    )

    private fun runDetector(env: OrtEnvironment, session: OrtSession, source: Bitmap): DetectionOutput {
        val origW = source.width
        val origH = source.height
        val size = CTD_SIZE

        // Letterbox into square 1024x1024 keeping aspect ratio (top-left anchored pad like YOLOv5/CTD)
        val scale = min(size.toFloat() / origW.toFloat(), size.toFloat() / origH.toFloat())
        val drawW = (origW * scale).roundToInt().coerceIn(1, size)
        val drawH = (origH * scale).roundToInt().coerceIn(1, size)

        val letterboxed = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(letterboxed)
        canvas.drawColor(Color.BLACK)
        val dst = android.graphics.Rect(0, 0, drawW, drawH)
        canvas.drawBitmap(source, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))

        val pixels = IntArray(size * size)
        letterboxed.getPixels(pixels, 0, size, 0, 0, size, size)
        letterboxed.recycle()

        val planeSize = size * size
        val inputArr = FloatArray(3 * planeSize)
        val inv255 = 1f / 255f
        for (i in 0 until planeSize) {
            val c = pixels[i]
            inputArr[i] = ((c ushr 16) and 0xFF) * inv255
            inputArr[planeSize + i] = ((c ushr 8) and 0xFF) * inv255
            inputArr[2 * planeSize + i] = (c and 0xFF) * inv255
        }

        val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(inputArr), longArrayOf(1, 3, size.toLong(), size.toLong()))
        tensor.use { inp ->
            session.run(mapOf("images" to inp)).use { results ->
                // blk: [1, 64512, 7] => [cx, cy, w, h, obj, cls0, cls1]
                val blkVal = results.get("blk").get() as OnnxTensor
                val blkBuf = blkVal.floatBuffer
                val numRows = (blkVal.info.shape[1]).toInt()
                val cols = (blkVal.info.shape[2]).toInt()

                val rawBoxes = parseCtdYoloDetections(
                    blkBuf = blkBuf,
                    numRows = numRows,
                    cols = cols,
                    scale = scale,
                    origW = origW,
                    origH = origH,
                    confThresh = 0.25f,
                    iouThresh = 0.25f,
                )

                // seg: [1, 1, 1024, 1024] -> downsample 2x to 512x512 byte mask to save RAM
                val segVal = results.get("seg").get() as OnnxTensor
                val segBuf = segVal.floatBuffer
                val maskW = size / 2
                val maskH = size / 2
                val maskBytes = ByteArray(maskW * maskH)
                for (my in 0 until maskH) {
                    val sy = my * 2
                    val rowOff = sy * size
                    val nextRowOff = (sy + 1) * size
                    val dstOff = my * maskW
                    for (mx in 0 until maskW) {
                        val sx = mx * 2
                        var p = segBuf.get(rowOff + sx)
                        val p2 = segBuf.get(rowOff + sx + 1)
                        val p3 = segBuf.get(nextRowOff + sx)
                        val p4 = segBuf.get(nextRowOff + sx + 1)
                        if (p2 > p) p = p2
                        if (p3 > p) p = p3
                        if (p4 > p) p = p4
                        maskBytes[dstOff + mx] = (p.coerceIn(0f, 1f) * 255f).toInt().toByte()
                    }
                }

                val segMask = MangaSegMask(
                    width = maskW,
                    height = maskH,
                    data = maskBytes,
                    scaleX = scale * 0.5f,
                    scaleY = scale * 0.5f,
                    padX = 0f,
                    padY = 0f,
                )
                return DetectionOutput(rawBoxes, segMask)
            }
        }
    }

    /**
     * Runs `manga-ocr` at 2× clarity on wide multi-column vertical bubbles by splitting along
     * the brightest clean vertical gutter in the middle 35%..65% (reading order: right → left).
     */
    private fun runMangaOcrSmart(
        env: OrtEnvironment,
        enc: OrtSession,
        dec: OrtSession,
        crop: Bitmap,
    ): String {
        val splitX = findVerticalGutterSplitX(crop)
        if (splitX != null) {
            val rightW = (crop.width - splitX).coerceAtLeast(16)
            val leftW = splitX.coerceAtLeast(16)
            val rightBmp = Bitmap.createBitmap(crop, splitX, 0, rightW, crop.height)
            val leftBmp = Bitmap.createBitmap(crop, 0, 0, leftW, crop.height)
            try {
                val rText = runMangaOcrOnCrop(env, enc, dec, rightBmp).trim()
                val lText = runMangaOcrOnCrop(env, enc, dec, leftBmp).trim()
                if (rText.isNotEmpty() && lText.isNotEmpty()) {
                    return mergeSplitBubbleText(rText, lText)
                }
                return rText.ifEmpty { lText }
            } finally {
                rightBmp.recycle()
                leftBmp.recycle()
            }
        }
        return runMangaOcrOnCrop(env, enc, dec, crop)
    }

    private fun findVerticalGutterSplitX(crop: Bitmap): Int? {
        val w = crop.width
        val h = crop.height
        // Only split dense multi-column vertical bubbles (never skinny single-column or wide horizontal bars)
        if (w < 210 || h < 200) return null
        val aspect = w.toFloat() / h.toFloat()
        if (aspect < 0.72f || aspect > 1.75f) return null

        val xStart = (w * 0.36f).roundToInt()
        val xEnd = (w * 0.64f).roundToInt()
        val yStart = (h * 0.14f).roundToInt()
        val yEnd = (h * 0.86f).roundToInt()
        if (xEnd <= xStart || yEnd <= yStart) return null

        val pixels = IntArray(w * h)
        crop.getPixels(pixels, 0, w, 0, 0, w, h)

        var bestX = -1
        var bestScore = -1f
        for (x in xStart..xEnd) {
            var sumLuma = 0f
            var darkPx = 0
            val count = yEnd - yStart
            for (y in yStart until yEnd step 2) {
                val c = pixels[y * w + x]
                val l = argbLuma(c)
                sumLuma += l
                if (l < 140f) darkPx++
            }
            val sampled = (count + 1) / 2
            val meanL = sumLuma / sampled
            val darkRatio = darkPx.toFloat() / sampled
            // Accept ultra-clean bright white gutter (mean>=228, dark<=0.02) OR pure dark gutter (mean<=28, dark>=0.96)
            val isBrightGutter = meanL >= 228f && darkRatio <= 0.02f
            val isDarkGutter = meanL <= 28f && darkRatio >= 0.96f
            if (isBrightGutter || isDarkGutter) {
                val centerBias = 1f - kotlin.math.abs(x - w * 0.5f) / (w * 0.5f)
                val purity = if (isBrightGutter) meanL else (255f - meanL)
                val score = purity + centerBias * 18f
                if (score > bestScore) {
                    bestScore = score
                    bestX = x
                }
            }
        }
        return bestX.takeIf { it > 0 }
    }

    private fun runMangaOcrOnCrop(
        env: OrtEnvironment,
        enc: OrtSession,
        dec: OrtSession,
        crop: Bitmap,
    ): String {
        val sz = OCR_IMG_SIZE
        val scaled = Bitmap.createScaledBitmap(crop, sz, sz, true)
        val pixels = IntArray(sz * sz)
        scaled.getPixels(pixels, 0, sz, 0, 0, sz, sz)
        scaled.recycle()

        // Match kha-white/manga-ocr preprocessing: grayscale -> 3-channel RGB -> (x/255 - 0.5)/0.5
        val plane = sz * sz
        val inputData = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val gray = (0.299f * r + 0.587f * g + 0.114f * b)
            val norm = (gray / 255f - 0.5f) / 0.5f
            inputData[i] = norm
            inputData[plane + i] = norm
            inputData[2 * plane + i] = norm
        }

        val pixelTensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(inputData),
            longArrayOf(1, 3, sz.toLong(), sz.toLong()),
        )

        val encoderHidden: FloatArray
        val encShape: LongArray
        pixelTensor.use { pt ->
            enc.run(mapOf("pixel_values" to pt)).use { encRes ->
                val hiddenTensor = encRes.get("last_hidden_state").get() as OnnxTensor
                encShape = hiddenTensor.info.shape
                val buf = hiddenTensor.floatBuffer
                encoderHidden = FloatArray(buf.remaining())
                buf.get(encoderHidden)
            }
        }

        val hiddenTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(encoderHidden), encShape)
        val tokenIds = ArrayList<Int>(48)
        tokenIds += BOS_TOKEN_ID
        val hiddenMap = hiddenTensor

        try {
            var repeatCount = 0
            var lastToken = -1
            for (step in 0 until MAX_OCR_TOKENS) {
                val seqLen = tokenIds.size
                val idArr = LongArray(seqLen) { tokenIds[it].toLong() }
                val idsTensor = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(idArr),
                    longArrayOf(1, seqLen.toLong()),
                )
                val nextToken = idsTensor.use { itTensor ->
                    dec.run(
                        mapOf(
                            "input_ids" to itTensor,
                            "encoder_hidden_states" to hiddenMap,
                        ),
                    ).use { decRes ->
                        val logitsTensor = decRes.get("logits").get() as OnnxTensor
                        val vocabSize = logitsTensor.info.shape[2].toInt()
                        val buf = logitsTensor.floatBuffer
                        val lastOffset = (seqLen - 1) * vocabSize
                        var bestId = EOS_TOKEN_ID
                        var bestScore = Float.NEGATIVE_INFINITY
                        for (v in 0 until vocabSize) {
                            val score = buf.get(lastOffset + v)
                            if (score > bestScore) {
                                bestScore = score
                                bestId = v
                            }
                        }
                        bestId
                    }
                }
                if (nextToken == EOS_TOKEN_ID || nextToken == PAD_TOKEN_ID) break
                tokenIds += nextToken
                val tokStr = if (nextToken in vocab.indices) vocab[nextToken] else ""
                val isPunctTok = tokStr.isNotEmpty() && tokStr.all { it in "・….、〜～ー―-!?！？" }
                if (nextToken == lastToken && !isPunctTok) {
                    repeatCount++
                    if (repeatCount >= 5) break
                } else if (nextToken == lastToken && isPunctTok) {
                    repeatCount++
                    if (repeatCount >= 14) break
                } else {
                    repeatCount = 0
                    lastToken = nextToken
                }
            }
        } finally {
            hiddenTensor.close()
        }

        return decodeWordPieceTokens(tokenIds, vocab)
    }

    companion object {
        private const val TAG = "PrismMangaONNX"
        private const val CTD_SIZE = 1024
        private const val OCR_IMG_SIZE = 224
        private const val BOS_TOKEN_ID = 2
        private const val EOS_TOKEN_ID = 3
        private const val PAD_TOKEN_ID = 0
        private const val MAX_OCR_TOKENS = 128

        internal fun parseCtdYoloDetections(
            blkBuf: FloatBuffer,
            numRows: Int,
            cols: Int,
            scale: Float,
            origW: Int,
            origH: Int,
            confThresh: Float,
            iouThresh: Float,
        ): List<BoxRect> {
            data class Cand(val box: BoxRect, val score: Float)

            val cands = ArrayList<Cand>(64)
            val invScale = 1f / scale
            for (i in 0 until numRows) {
                val off = i * cols
                val obj = blkBuf.get(off + 4)
                if (obj < confThresh) continue
                var maxCls = 0f
                for (c in 5 until cols) {
                    val v = blkBuf.get(off + c)
                    if (v > maxCls) maxCls = v
                }
                val score = obj * maxCls
                if (score < confThresh) continue

                val cx = blkBuf.get(off)
                val cy = blkBuf.get(off + 1)
                val bw = blkBuf.get(off + 2)
                val bh = blkBuf.get(off + 3)

                val l = ((cx - bw * 0.5f) * invScale).roundToInt().coerceIn(0, origW)
                val t = ((cy - bh * 0.5f) * invScale).roundToInt().coerceIn(0, origH)
                val r = ((cx + bw * 0.5f) * invScale).roundToInt().coerceIn(0, origW)
                val b = ((cy + bh * 0.5f) * invScale).roundToInt().coerceIn(0, origH)
                if (r - l < 12 || b - t < 12) continue
                cands += Cand(BoxRect(l, t, r, b), score)
            }

            cands.sortByDescending { it.score }
            val kept = ArrayList<BoxRect>(cands.size)
            for (cand in cands) {
                val suppressed = kept.any { existing ->
                    if (existing.iou(cand.box) > iouThresh) return@any true
                    val ix1 = max(existing.left, cand.box.left)
                    val iy1 = max(existing.top, cand.box.top)
                    val ix2 = min(existing.right, cand.box.right)
                    val iy2 = min(existing.bottom, cand.box.bottom)
                    if (ix2 <= ix1 || iy2 <= iy1) false
                    else {
                        val inter = (ix2 - ix1) * (iy2 - iy1)
                        val minArea = min(existing.area, cand.box.area).coerceAtLeast(1)
                        inter >= minArea * 0.50f
                    }
                }
                if (!suppressed) kept += cand.box
            }
            return dropContainerBoxes(kept)
        }

        /** Drops giant wrapper boxes that enclose 2+ distinct smaller column/bubble boxes. */
        internal fun dropContainerBoxes(boxes: List<BoxRect>): List<BoxRect> {
            if (boxes.size <= 2) return boxes
            return boxes.filterIndexed { i, parent ->
                val enclosedCount = boxes.count { child ->
                    if (child === parent || child.area <= 0) return@count false
                    if (parent.area <= child.area * 1.35f) return@count false
                    val ix1 = max(parent.left, child.left)
                    val iy1 = max(parent.top, child.top)
                    val ix2 = min(parent.right, child.right)
                    val iy2 = min(parent.bottom, child.bottom)
                    if (ix2 <= ix1 || iy2 <= iy1) return@count false
                    val inter = (ix2 - ix1) * (iy2 - iy1)
                    inter >= child.area * 0.60f
                }
                enclosedCount < 2
            }
        }

        /** Joins right-half + left-half vertical bubble OCR outputs without duplicating boundary characters. */
        internal fun mergeSplitBubbleText(rightText: String, leftText: String): String {
            val r = rightText.trim()
            val l = leftText.trim()
            if (r.isEmpty()) return l
            if (l.isEmpty()) return r
            val maxOverlap = min(6, min(r.length, l.length))
            for (len in maxOverlap downTo 2) {
                if (r.endsWith(l.substring(0, len))) {
                    return r + l.substring(len)
                }
            }
            return r + l
        }

        /**
         * Splits giant CTD boxes that enclose 2+ well-separated ML Kit clusters into clean individual boxes,
         * and trims minor overlaps between parent/child CTD boxes so dark multi-column panels never collide.
         */
        internal fun refineCtdBoxesWithMlKit(
            ctdBoxes: List<BoxRect>,
            mlBoxes: List<BoxRect>,
            segMask: MangaSegMask? = null,
        ): List<BoxRect> {
            val out = ArrayList<BoxRect>(ctdBoxes.size + 4)
            for (b in ctdBoxes) {
                val children = if (b.width >= 220) {
                    mlBoxes.filter { m ->
                        m.area > 0 && b.area > m.area * 1.35f && run {
                            val ix1 = max(b.left, m.left)
                            val iy1 = max(b.top, m.top)
                            val ix2 = min(b.right, m.right)
                            val iy2 = min(b.bottom, m.bottom)
                            if (ix2 <= ix1 || iy2 <= iy1) false
                            else ((ix2 - ix1) * (iy2 - iy1)) >= m.area * 0.52f
                        }
                    }
                } else {
                    emptyList()
                }
                var shouldSplit = children.size >= 2
                if (shouldSplit && segMask != null) {
                    var totalTextPx = 0
                    var uncoveredTextPx = 0
                    for (y in b.top until b.bottom step 4) {
                        for (x in b.left until b.right step 4) {
                            if (segMask.isTextAt(x, y, threshold = 80)) {
                                totalTextPx++
                                val covered = children.any { c ->
                                    x in (c.left - 4)..(c.right + 4) && y in (c.top - 4)..(c.bottom + 4)
                                }
                                if (!covered) uncoveredTextPx++
                            }
                        }
                    }
                    if (totalTextPx > 0 && uncoveredTextPx > totalTextPx * 0.14f) {
                        shouldSplit = false
                    }
                }
                if (shouldSplit) {
                    out += children
                } else {
                    out += b
                }
            }
            return dropContainerBoxes(out)
        }

        internal fun decodeWordPieceTokens(tokenIds: List<Int>, vocab: List<String>): String {
            val sb = StringBuilder(tokenIds.size * 2)
            for (id in tokenIds) {
                if (id == BOS_TOKEN_ID || id == EOS_TOKEN_ID || id == PAD_TOKEN_ID) continue
                if (id !in vocab.indices) continue
                val tok = vocab[id]
                if (tok == "[CLS]" || tok == "[SEP]" || tok == "[PAD]" || tok == "[UNK]" || tok == "[MASK]") continue
                if (tok.startsWith("##")) {
                    sb.append(tok.substring(2))
                } else {
                    sb.append(tok)
                }
            }
            // Match kha-white/manga-ocr post-processing: collapse duplicate ASCII spaces & normalize ellipsis/full-width punct
            return sb.toString()
                .replace(" ", "")
                .replace("...", "…")
                .replace("。。", "。")
                .trim()
        }
    }
}
