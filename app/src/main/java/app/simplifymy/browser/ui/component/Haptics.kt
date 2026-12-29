package app.simplifymy.browser.ui.component

import android.content.Context
import app.simplifymy.browser.components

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
