package app.simplifymy.browser.ui.component

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import mozilla.components.support.ktx.kotlin.tryGetHostFromUrl

class ImageLoaders(
    val favicon: suspend (url: String, discover: Boolean) -> Bitmap? = { _, _ -> null },
    val thumbnail: suspend (tabId: String, private: Boolean) -> Bitmap? = { _, _ -> null },
    val savedPreview: suspend (previewKey: String, targetWidthPx: Int) -> Bitmap? = { _, _ -> null },
    val image: suspend (url: String) -> Bitmap? = { null },
    val thumbnailVersions: StateFlow<Map<String, Int>> = MutableStateFlow(emptyMap()),
    val savedPreviewVersions: StateFlow<Map<String, Int>> = MutableStateFlow(emptyMap()),
)

val LocalImageLoaders = staticCompositionLocalOf { ImageLoaders() }

@Composable
fun BitmapImage(
    bitmap: Bitmap,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Image(image, contentDescription = null, modifier = modifier, contentScale = contentScale)
}

@Composable
fun Favicon(
    url: String,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    bitmap: Bitmap? = null,
    private: Boolean = false,
    discover: Boolean = false,
) {
    val loader = LocalImageLoaders.current.favicon
    val loaded by produceState(bitmap, url, bitmap, private, discover) {
        if (bitmap == null && !private && url.isNotEmpty()) value = loader(url, discover)
    }
    val icon = loaded
    if (icon != null) {
        BitmapImage(icon, modifier.size(size).clip(Radius.control))
    } else {
        Box(
            modifier = modifier.size(size).clip(Radius.control).background(BrowserTheme.colors.surfaceAlt),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                url.tryGetHostFromUrl().removePrefix("www.").take(1).uppercase(),
                style = BrowserTheme.type.meta,
                color = BrowserTheme.colors.textMuted,
            )
        }
    }
}

@Composable
fun TabThumbnail(
    tabId: String,
    private: Boolean,
    modifier: Modifier = Modifier,
    placeholder: Boolean = true,
    onBitmapLoaded: ((Bitmap?) -> Unit)? = null,
) {
    val loaders = LocalImageLoaders.current
    val version by remember(tabId, loaders) {
        loaders.thumbnailVersions.map { it[tabId] ?: 0 }.distinctUntilChanged()
    }.collectAsState(initial = loaders.thumbnailVersions.value[tabId] ?: 0)
    val thumbnail by produceState<Bitmap?>(null, tabId, version) {
        loaders.thumbnail(tabId, private)?.let {
            value = it
            onBitmapLoaded?.invoke(it)
        }
    }
    Box(
        if (placeholder) modifier.background(BrowserTheme.colors.surfaceAlt) else modifier,
        contentAlignment = Alignment.Center,
    ) {
        val current = thumbnail?.takeUnless { it.isRecycled }
        if (current != null) {
            BitmapImage(current, Modifier.matchParentSize(), ContentScale.Crop)
        } else if (placeholder) {
            androidx.compose.material3.Icon(
                imageVector = if (private) BrowserIcons.Private else BrowserIcons.Layers,
                contentDescription = null,
                tint = BrowserTheme.colors.textFaint.copy(alpha = 0.35f),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@Composable
fun SavedTabPreview(
    previewKey: String,
    targetWidthPx: Int,
    modifier: Modifier = Modifier,
    fallbackUrl: String = "",
    placeholder: Boolean = true,
    onBitmapLoaded: ((Bitmap?) -> Unit)? = null,
) {
    val loaders = LocalImageLoaders.current
    val version by remember(previewKey, loaders) {
        loaders.savedPreviewVersions.map { it[previewKey] ?: 0 }.distinctUntilChanged()
    }.collectAsState(initial = loaders.savedPreviewVersions.value[previewKey] ?: 0)
    val bitmap by produceState<Bitmap?>(null, previewKey, targetWidthPx, version) {
        val loaded = loaders.savedPreview(previewKey, targetWidthPx)
        value = loaded
        onBitmapLoaded?.invoke(loaded)
    }
    Box(
        modifier = if (placeholder) modifier.background(BrowserTheme.colors.surfaceAlt) else modifier,
        contentAlignment = Alignment.Center,
    ) {
        val current = bitmap
        if (current != null && !current.isRecycled) {
            BitmapImage(current, Modifier.matchParentSize(), ContentScale.Crop)
        } else if (fallbackUrl.isNotEmpty() && placeholder) {
            Favicon(fallbackUrl, size = 28.dp)
        }
    }
}

@Composable
fun RemoteImage(url: String, modifier: Modifier = Modifier, size: Dp = 32.dp) {
    val loader = LocalImageLoaders.current.image
    val bitmap by produceState<Bitmap?>(null, url) { if (url.isNotEmpty()) value = loader(url) }
    Box(modifier.size(size).clip(Radius.control).background(BrowserTheme.colors.surfaceAlt)) {
        bitmap?.let { BitmapImage(it, Modifier.matchParentSize()) }
    }
}

@Preview
@Composable
private fun FaviconPreview() {
    BrowserTheme { Favicon("https://example.com", size = 32.dp) }
}
