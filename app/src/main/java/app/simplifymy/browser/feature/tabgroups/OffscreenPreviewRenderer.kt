package app.simplifymy.browser.feature.tabgroups

import android.graphics.Bitmap
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.simplifymy.browser.components
import app.simplifymy.browser.core.database.PreviewMode
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.previews.BadPreviewDetector
import app.simplifymy.browser.core.previews.BadPreviewReason
import app.simplifymy.browser.core.previews.PreviewOverwritePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import kotlin.coroutines.resume

private const val SESSION_RECYCLE_INTERVAL = 20
private const val STALL_RECYCLE_THRESHOLD = 3
private const val STALL_PAUSE_THRESHOLD = 5

private fun createHardenedOffscreenSession(engine: Engine): EngineSession =
    engine.createSession(private = false).apply {
        runCatching {
            settings.mediaPlaybackRequiresUserGesture = true
            settings.suspendMediaWhenInactive = true
            settings.javaScriptCanOpenWindowsAutomatically = false
        }
    }

/**
 * Mounted ONLY while `renderQueue` is non-empty!
 * Renders queued URLs sequentially in a non-interactive, media-hardened offscreen GeckoView,
 * compresses & saves permanent WebP previews off the main thread (`Dispatchers.IO`), rejects
 * rate-limit/blank/error captures BEFORE saving with adaptive per-domain exponential backoff,
 * recycles sessions periodically to prevent GPU/AudioIPC leaks, and releases 100% RAM once done.
 */
@Composable
fun OffscreenPreviewRenderer(
    queue: List<SavedTabEntity>,
    modifier: Modifier = Modifier,
) {
    if (queue.isEmpty()) return
    val context = LocalContext.current
    val components = context.components
    val hydrator = components.previewHydrator
    val dao = components.database.tabGroups()
    val previewStore = components.previewStore

    val engineView = remember { components.engine.createView(context) }
    val sessionRef = remember { arrayOfNulls<EngineSession>(1) }
    if (sessionRef[0] == null) {
        sessionRef[0] = createHardenedOffscreenSession(components.engine)
    }

    DisposableEffect(Unit) {
        sessionRef[0]?.let { engineView.render(it) }
        onDispose {
            val current = sessionRef[0]
            sessionRef[0] = null
            runCatching { current?.stopLoading() }
            runCatching { engineView.release() }
            runCatching { current?.close() }
        }
    }

    LaunchedEffect(queue) {
        suspend fun recycleSession(extraDelayMs: Long = 150L): EngineSession {
            val old = sessionRef[0]
            sessionRef[0] = null
            runCatching { old?.stopLoading() }
            runCatching { engineView.release() }
            runCatching { old?.close() }
            val fresh = createHardenedOffscreenSession(components.engine)
            sessionRef[0] = fresh
            runCatching { engineView.render(fresh) }
            if (extraDelayMs > 0L) delay(extraDelayMs)
            return fresh
        }

        val total = queue.size
        var loadsSinceRecycle = 0
        var consecutiveStalls = 0

        queue.forEach { tab ->
            if (hydrator.isAlreadyRendered(tab.id)) return@forEach
            val titleLabel = tab.title.ifBlank { tab.domain }
            var savedOrSkipped = false
            var stalledTab = false
            var attempt = 0
            while (!savedOrSkipped && attempt < 2) {
                attempt++
                hydrator.waitWhilePaused()
                hydrator.awaitRateLimit(tab.url, titleLabel)
                val doneBefore = hydrator.completedRenderedCount().coerceIn(0, total)
                hydrator.reportRenderStep(doneBefore, total, titleLabel)

                var session = sessionRef[0] ?: recycleSession()
                val loadResult = withTimeoutOrNull(8_000L) {
                    loadAndWait(session, tab.url)
                }
                if (loadResult == null) {
                    runCatching { session.stopLoading() }
                }
                val loaded = loadResult != null
                val pageTitle = loadResult?.second.orEmpty()

                if (loaded) {
                    delay(1_000L)
                } else {
                    delay(350L)
                }

                val fresh = withContext(Dispatchers.IO) { dao.findSavedTabById(tab.id) }
                if (fresh == null || !PreviewOverwritePolicy.canAutoOverwrite(fresh.parsedPreviewMode)) {
                    runCatching { session.stopLoading() }
                    runCatching { session.loadUrl("about:blank") }
                    runCatching { session.purgeHistory() }
                    savedOrSkipped = true
                    break
                }

                var bitmap: Bitmap? = withTimeoutOrNull(2_500L) {
                    suspendCancellableCoroutine { cont ->
                        engineView.captureThumbnail { bmp ->
                            if (cont.isActive) cont.resume(bmp)
                        }
                    }
                }
                if (loadResult == null && bitmap == null) {
                    consecutiveStalls++
                    stalledTab = true
                    runCatching { session.stopLoading() }
                    runCatching { session.loadUrl("about:blank") }
                    runCatching { session.purgeHistory() }
                    if (consecutiveStalls >= STALL_PAUSE_THRESHOLD) {
                        hydrator.setPaused(true)
                        consecutiveStalls = 0
                        break
                    } else if (consecutiveStalls == STALL_RECYCLE_THRESHOLD) {
                        session = recycleSession(extraDelayMs = 400L)
                        loadsSinceRecycle = 0
                    }
                    continue
                } else {
                    consecutiveStalls = 0
                    stalledTab = false
                }

                if (bitmap != null && !bitmap.isRecycled) {
                    var badReason = BadPreviewDetector.isBadCapturedPreview(bitmap, pageTitle)
                    if (badReason == BadPreviewReason.BLANK_OR_BROKEN) {
                        bitmap.recycle()
                        delay(1_500L)
                        bitmap = withTimeoutOrNull(2_500L) {
                            suspendCancellableCoroutine { cont ->
                                engineView.captureThumbnail { bmp ->
                                    if (cont.isActive) cont.resume(bmp)
                                }
                            }
                        }
                        badReason = bitmap?.takeUnless { it.isRecycled }?.let {
                            BadPreviewDetector.isBadCapturedPreview(it, pageTitle)
                        }
                    }
                    when (badReason) {
                        BadPreviewReason.RATE_LIMITED -> {
                            bitmap?.takeUnless { it.isRecycled }?.recycle()
                            hydrator.reportDomainRateLimited(tab.url)
                            // Retry once after adaptive backoff; never persist a rate-limit card!
                        }
                        BadPreviewReason.ERROR_PAGE, BadPreviewReason.BLANK_OR_BROKEN -> {
                            bitmap?.takeUnless { it.isRecycled }?.recycle()
                            savedOrSkipped = true
                        }
                        null -> {
                            val cleanBmp = bitmap
                            if (cleanBmp != null && !cleanBmp.isRecycled) {
                                withContext(Dispatchers.IO) {
                                    try {
                                        if (previewStore.saveTabPreview(fresh.previewKey, cleanBmp)) {
                                            dao.updatePreviewMetadata(
                                                fresh.id,
                                                PreviewMode.AUTO_VIEWPORT.name,
                                                System.currentTimeMillis(),
                                                0f,
                                            )
                                            hydrator.reportDomainSuccess(tab.url)
                                        }
                                    } finally {
                                        if (!cleanBmp.isRecycled) cleanBmp.recycle()
                                    }
                                }
                            }
                            savedOrSkipped = true
                        }
                    }
                } else {
                    savedOrSkipped = true
                }

                // Release heavy DOM/media/AudioIPC resources between every load.
                runCatching { session.stopLoading() }
                runCatching { session.loadUrl("about:blank") }
                runCatching { session.purgeHistory() }

                loadsSinceRecycle++
                if (loadsSinceRecycle >= SESSION_RECYCLE_INTERVAL) {
                    recycleSession(extraDelayMs = 150L)
                    loadsSinceRecycle = 0
                }
            }
            if (!stalledTab) {
                hydrator.markRendered(tab.id)
                hydrator.reportRenderStep(
                    hydrator.completedRenderedCount().coerceIn(0, total),
                    total,
                    tab.title.ifBlank { tab.domain },
                )
            }
        }
        hydrator.finishLiveRenderQueue()
    }

    // Place completely off-screen (GeckoView's hardware SurfaceView ignores alpha(0f) and can punch over active content!)
    // Compact 240×400 dp (~900×1500 px on S25U) cuts GPU/EGL memory by 56% while keeping crisp 480 px WebP captures.
    Box(
        modifier = modifier
            .size(width = 240.dp, height = 400.dp)
            .offset(x = (-4000).dp, y = (-4000).dp)
            .alpha(0f),
    ) {
        AndroidView(
            factory = {
                engineView.asView().apply {
                    translationX = -10_000f
                    translationY = -10_000f
                    isClickable = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    setOnTouchListener { _, _ -> false }
                    demoteSurfaceViews(this)
                }
            },
            update = { view ->
                view.translationX = -10_000f
                view.translationY = -10_000f
                demoteSurfaceViews(view)
            },
            modifier = Modifier.size(width = 240.dp, height = 400.dp),
        )
    }
}

private fun demoteSurfaceViews(view: View) {
    if (view is SurfaceView) {
        view.setZOrderOnTop(false)
        view.setZOrderMediaOverlay(false)
    }
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            demoteSurfaceViews(view.getChildAt(i))
        }
    }
}

private suspend fun loadAndWait(session: EngineSession, url: String): Pair<Boolean, String> =
    suspendCancellableCoroutine { cont ->
        var latestTitle = ""
        val observer = object : EngineSession.Observer {
            override fun onTitleChange(title: String) {
                latestTitle = title
            }

            override fun onLoadingStateChange(loading: Boolean) {
                if (!loading && cont.isActive) {
                    session.unregister(this)
                    cont.resume(true to latestTitle)
                }
            }
        }
        session.register(observer)
        cont.invokeOnCancellation {
            runCatching { session.unregister(observer) }
        }
        session.loadUrl(url)
    }
