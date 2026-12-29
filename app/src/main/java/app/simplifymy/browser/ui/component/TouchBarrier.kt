package app.simplifymy.browser.ui.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Consumes all unhandled pointer events so touches on empty/dark areas of an overlay
 * NEVER bleed through to the underlying GeckoView or toolbar.
 */
fun Modifier.touchThroughBarrier(): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
        }
    }
}
