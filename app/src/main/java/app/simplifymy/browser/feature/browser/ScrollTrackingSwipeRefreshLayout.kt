package app.simplifymy.browser.feature.browser

import android.content.Context
import android.view.MotionEvent
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Observes vertical touch drags on GeckoView without consuming them, giving buttery-smooth
 * "Hide toolbar on scroll" behavior on GeckoView 145 where scroll-delta flows aren't exposed.
 */
class ScrollTrackingSwipeRefreshLayout(context: Context) : SwipeRefreshLayout(context) {

    var canScrollUpProvider: () -> Boolean = { false }
    var scrollHideEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) _toolbarHidden.value = false
        }

    private val _toolbarHidden = MutableStateFlow(false)
    val toolbarHidden: StateFlow<Boolean> = _toolbarHidden.asStateFlow()

    private val hideThresholdPx = 16f * resources.displayMetrics.density
    private val showThresholdPx = 24f * resources.displayMetrics.density
    private var lastY = 0f
    private var accumulatedDy = 0f
    private var tracking = false
    private var lastDirectionDown = false

    fun resetVisible() {
        accumulatedDy = 0f
        lastDirectionDown = false
        _toolbarHidden.value = false
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (scrollHideEnabled) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastY = ev.rawY
                    accumulatedDy = 0f
                    lastDirectionDown = false
                    tracking = true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (tracking && ev.pointerCount == 1) {
                        val dy = ev.rawY - lastY
                        lastY = ev.rawY
                        // Reset accumulator on direction reversal for responsive feel
                        if ((dy > 0f && accumulatedDy < 0f) || (dy < 0f && accumulatedDy > 0f)) {
                            accumulatedDy = 0f
                        }
                        accumulatedDy += dy

                        if (accumulatedDy < -hideThresholdPx && abs(accumulatedDy) > hideThresholdPx) {
                            lastDirectionDown = true
                            if (!_toolbarHidden.value) _toolbarHidden.value = true
                            accumulatedDy = 0f
                        } else if (accumulatedDy > showThresholdPx) {
                            lastDirectionDown = false
                            if (_toolbarHidden.value) _toolbarHidden.value = false
                            accumulatedDy = 0f
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    tracking = false
                    accumulatedDy = 0f
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracking = false
                    accumulatedDy = 0f
                    if (!canScrollUpProvider() && _toolbarHidden.value && !lastDirectionDown) {
                        _toolbarHidden.value = false
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}
