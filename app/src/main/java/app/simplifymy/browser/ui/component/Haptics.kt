package app.simplifymy.browser.ui.component

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import app.simplifymy.browser.components
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

object Haptics {
    fun tick(context: Context) {
        runCatching { context.components.feedbackEngine.play(FeedbackCue.SOFT_TICK) }
    }

    fun click(context: Context) {
        runCatching { context.components.feedbackEngine.play(FeedbackCue.WARM_CLICK) }
    }

    fun toggle(context: Context, on: Boolean) {
        runCatching { context.components.feedbackEngine.play(if (on) FeedbackCue.TOGGLE_ON else FeedbackCue.TOGGLE_OFF) }
    }

    fun heavy(context: Context) {
        runCatching { context.components.feedbackEngine.play(FeedbackCue.WARM_CLICK) }
    }

    fun success(context: Context) {
        runCatching { context.components.feedbackEngine.play(FeedbackCue.GENTLE_CONFIRM) }
    }

    fun scrubDetent(context: Context) {
        runCatching { context.components.feedbackEngine.play(FeedbackCue.SCRUB_DETENT) }
    }
}

/** Plays subtle tactile haptic + crisp micro-tick SFX while actively scrolling a LazyVerticalGrid (opt-in, default OFF). */
@Composable
fun BindGridScrollFeedback(gridState: LazyGridState) {
    val context = LocalContext.current
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                if (gridState.isScrollInProgress && context.components.currentSettings.value.scrollFeedbackEnabled) {
                    Haptics.scrubDetent(context)
                }
            }
    }
}

/** Plays subtle tactile haptic + crisp micro-tick SFX on stepped vertical scrolling (opt-in, default OFF). */
@Composable
fun BindVerticalScrollFeedback(scrollState: ScrollState, stepPx: Int = 140) {
    val context = LocalContext.current
    LaunchedEffect(scrollState, stepPx) {
        snapshotFlow { scrollState.value / stepPx.coerceAtLeast(1) }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                if (scrollState.isScrollInProgress && context.components.currentSettings.value.scrollFeedbackEnabled) {
                    Haptics.scrubDetent(context)
                }
            }
    }
}
