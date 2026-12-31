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
import mozilla.components.concept.engine.EngineSession
import kotlin.coroutines.resume

/**
 * Mounted ONLY while `renderQueue` is non-empty!
 * Renders queued URLs sequentially in a non-interactive offscreen GeckoView, compresses & saves
 * permanent WebP previews off the main thread (`Dispatchers.IO`), rejects rate-limit/blank/error
 * captures BEFORE saving with adaptive per-domain exponential backoff, and releases 100% RAM once done.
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
    val session = remember { components.engine.createSession(private = false) }

    DisposableEffect(Unit) {
        engineView.render(session)
        onDispose {
            runCatching { engineView.release() }
            runCatching { session.close() }
        }
    }

    LaunchedEffect(queue) {
        val total = queue.size
        queue.forEach { tab ->
            if (hydrator.isAlreadyRendered(tab.id)) return@forEach
            val titleLabel = tab.title.ifBlank { tab.domain }
            var savedOrSkipped = false
            var attempt = 0
            while (!savedOrSkipped && attempt < 2) {
                attempt++
                hydrator.waitWhilePaused()
                hydrator.awaitRateLimit(tab.url, titleLabel)
                val doneBefore = hydrator.completedRenderedCount().coerceIn(0, total)
                hydrator.reportRenderStep(doneBefore, total, titleLabel)

                val loadResult = withTimeoutOrNull(8_000L) {
                    loadAndWait(session, tab.url)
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
            }
            hydrator.markRendered(tab.id)
            hydrator.reportRenderStep(
                hydrator.completedRenderedCount().coerceIn(0, total),
                total,
                tab.title.ifBlank { tab.domain },
            )
        }
        hydrator.finishLiveRenderQueue()
    }

    // Place completely off-screen (GeckoView's hardware SurfaceView ignores alpha(0f) and can punch over active content!)
    Box(
        modifier = modifier
            .size(width = 360.dp, height = 600.dp)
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
            modifier = Modifier.size(width = 360.dp, height = 600.dp),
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
