package app.simplifymy.browser.feature.tabgroups

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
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
import app.simplifymy.browser.core.previews.PreviewOverwritePolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.concept.engine.EngineSession
import kotlin.coroutines.resume

/**
 * Mounted ONLY while `renderQueue` is non-empty!
 * Renders queued URLs sequentially in a non-interactive offscreen GeckoView, captures
 * permanent WebP previews, and releases 100% RAM immediately once done or paused/cancelled.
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
        queue.forEachIndexed { index, tab ->
            hydrator.waitWhilePaused()
            hydrator.reportRenderStep(index, total, tab.title.ifBlank { tab.domain })

            val loaded = withTimeoutOrNull(8_000L) {
                loadAndWait(session, tab.url)
            } ?: false

            if (loaded) {
                delay(1_200L)
            } else {
                delay(400L)
            }

            val fresh = dao.findSavedTabById(tab.id)
            if (fresh != null && PreviewOverwritePolicy.canAutoOverwrite(fresh.parsedPreviewMode)) {
                val bitmap: Bitmap? = withTimeoutOrNull(2_500L) {
                    suspendCancellableCoroutine { cont ->
                        engineView.captureThumbnail { bmp ->
                            if (cont.isActive) cont.resume(bmp)
                        }
                    }
                }
                if (bitmap != null && !bitmap.isRecycled) {
                    try {
                        if (previewStore.saveTabPreview(fresh.previewKey, bitmap)) {
                            dao.updatePreviewMetadata(
                                fresh.id,
                                PreviewMode.AUTO_VIEWPORT.name,
                                System.currentTimeMillis(),
                                0f,
                            )
                        }
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }
            }
            hydrator.reportRenderStep(index + 1, total, tab.title.ifBlank { tab.domain })
        }
        hydrator.finishLiveRenderQueue()
    }

    Box(modifier = modifier.size(width = 360.dp, height = 600.dp).alpha(0f)) {
        AndroidView(
            factory = { engineView.asView() },
            modifier = Modifier.size(width = 360.dp, height = 600.dp),
        )
    }
}

private suspend fun loadAndWait(session: EngineSession, url: String): Boolean =
    suspendCancellableCoroutine { cont ->
        val observer = object : EngineSession.Observer {
            override fun onLoadingStateChange(loading: Boolean) {
                if (!loading && cont.isActive) {
                    session.unregister(this)
                    cont.resume(true)
                }
            }
        }
        session.register(observer)
        cont.invokeOnCancellation {
            runCatching { session.unregister(observer) }
        }
        session.loadUrl(url)
    }
