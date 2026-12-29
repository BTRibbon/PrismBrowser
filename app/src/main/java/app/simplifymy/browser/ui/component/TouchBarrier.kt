package app.simplifymy.browser.ui.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Consumes unhandled pointer events on the Final pass so touches on empty/dark areas
 * of an overlay NEVER bleed through to the underlying GeckoView or toolbar, while NEVER
 * blocking child taps or scrolling inside LazyVerticalGrid / LazyColumn.
 */
fun Modifier.touchThroughBarrier(): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
        }
    }
}
