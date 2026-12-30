package app.simplifymy.browser.feature.manga

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.simplifymy.browser.R
import app.simplifymy.browser.components
import app.simplifymy.browser.core.manga.TranslatedChapterPage
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.component.touchThroughBarrier
import app.simplifymy.browser.ui.theme.BrowserTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot

/**
 * Fullscreen zero-gap vertical manga reader for batch-translated chapters saved inside Tab Groups.
 * Supports switching default view (`Translated` vs `Original`) and press-and-hold on any page to
 * peek at the opposite version cleanly with zero site-navigation interference.
 */
@Composable
fun TranslatedMangaReaderScreen(
    chapterId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val chapterStore = context.components.translatedChapterStore
    val batchProgress by context.components.mangaBatchTranslator.progress.collectAsStateWithLifecycle()
    val storeVersion by chapterStore.version.collectAsStateWithLifecycle()
    val scrollStore = context.components.scrollPositionStore

    val meta = remember(chapterId, storeVersion) { chapterStore.loadMeta(chapterId) }
    var showTranslatedFirst by remember(chapterId) { mutableStateOf(meta?.showTranslatedFirst ?: true) }
    LaunchedEffect(meta?.showTranslatedFirst) {
        if (meta != null) showTranslatedFirst = meta.showTranslatedFirst
    }

    var holdingPage by remember { mutableStateOf<Int?>(null) }
    var showControls by remember { mutableStateOf(true) }

    val scrollKey = "manga_chapter:$chapterId"
    val initialScroll = remember(scrollKey) { scrollStore.get(scrollKey) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialScroll?.first ?: 0,
        initialFirstVisibleItemScrollOffset = initialScroll?.second ?: 0,
    )

    LaunchedEffect(listState, scrollKey) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) -> scrollStore.save(scrollKey, idx, off) }
    }
    DisposableEffect(scrollKey) {
        onDispose { scrollStore.save(scrollKey, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
    }

    BackHandler(onBack = onBack)

    // Small bounded in-memory LRU cache (~64 MB) for silky 120fps vertical scrolling
    val bmpCache = remember(chapterId) {
        object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }
    }

    val pages = meta?.pages.orEmpty()
    val visiblePageNum by remember(pages) {
        derivedStateOf {
            pages.getOrNull(listState.firstVisibleItemIndex)?.pageNumber ?: 1
        }
    }
    val isBatchingThis = batchProgress.active && batchProgress.chapterId == chapterId
    val density = LocalDensity.current
    val slopPx = with(density) { 12.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF09090B))
            .touchThroughBarrier(),
    ) {
        if (pages.isEmpty()) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isBatchingThis) {
                    CircularProgressIndicator(color = BrowserTheme.colors.accent)
                    Text(
                        stringResource(R.string.manga_reader_waiting_first_page),
                        style = BrowserTheme.type.body,
                        color = Color.White,
                    )
                } else {
                    Text(
                        stringResource(R.string.manga_reader_empty),
                        style = BrowserTheme.type.body,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(0.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                items(pages, key = { it.pageNumber }) { page ->
                    val showTranslated = if (holdingPage == page.pageNumber) !showTranslatedFirst else showTranslatedFirst
                    val file = remember(chapterId, page, showTranslated) {
                        chapterStore.pageFile(chapterId, if (showTranslated) page.transFile else page.origFile)
                    }
                    ReaderPageItem(
                        page = page,
                        file = file,
                        showTranslated = showTranslated,
                        isPeeking = holdingPage == page.pageNumber,
                        bmpCache = bmpCache,
                        slopPx = slopPx,
                        onTap = { showControls = !showControls },
                        onHoldStart = {
                            Haptics.tick(context)
                            holdingPage = page.pageNumber
                        },
                        onHoldEnd = {
                            if (holdingPage == page.pageNumber) holdingPage = null
                        },
                    )
                }
                if (isBatchingThis) {
                    item(key = "batch_footer") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = BrowserTheme.colors.accent,
                            )
                            Text(
                                text = stringResource(
                                    R.string.manga_reader_translating_more,
                                    batchProgress.completed,
                                    batchProgress.total,
                                ),
                                style = BrowserTheme.type.meta,
                                color = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                }
            }
        }

        // Minimal floating Liquid Glass header bar
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF14151C).copy(alpha = 0.90f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .tactilePress(scaleDown = 0.88f, onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(BrowserIcons.Back, contentDescription = stringResource(R.string.action_back), tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = meta?.title?.ifBlank { "Manga" } ?: "Manga",
                            style = BrowserTheme.type.label,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val counter = if (pages.isNotEmpty()) {
                            if (isBatchingThis) "$visiblePageNum/${meta?.totalTarget ?: pages.size} · ${batchProgress.completed}/${batchProgress.total}"
                            else "$visiblePageNum/${pages.size}"
                        } else "0/${meta?.totalTarget ?: 0}"
                        Text(
                            text = counter,
                            style = BrowserTheme.type.meta,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    // Default view switch: Translated | Original
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ReaderModePill(
                            label = stringResource(R.string.manga_reader_mode_translated),
                            selected = showTranslatedFirst,
                            onClick = {
                                Haptics.click(context)
                                showTranslatedFirst = true
                                chapterStore.setShowTranslatedFirst(chapterId, true)
                            },
                        )
                        ReaderModePill(
                            label = stringResource(R.string.manga_reader_mode_original),
                            selected = !showTranslatedFirst,
                            onClick = {
                                Haptics.click(context)
                                showTranslatedFirst = false
                                chapterStore.setShowTranslatedFirst(chapterId, false)
                            },
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.58f))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.manga_reader_hold_hint),
                        style = BrowserTheme.type.meta,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) BrowserTheme.colors.accent else Color.Transparent)
            .tactilePress(scaleDown = 0.92f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = BrowserTheme.type.meta.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReaderPageItem(
    page: TranslatedChapterPage,
    file: File,
    showTranslated: Boolean,
    isPeeking: Boolean,
    bmpCache: LruCache<String, Bitmap>,
    slopPx: Float,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
) {
    val cacheKey = file.absolutePath
    val cached = bmpCache.get(cacheKey)
    val bmp by produceState<Bitmap?>(initialValue = cached, cacheKey) {
        value = cached ?: withContext(Dispatchers.IO) {
            runCatching {
                BitmapFactory.decodeFile(file.absolutePath)?.also { decoded ->
                    bmpCache.put(cacheKey, decoded)
                }
            }.getOrNull()
        }
    }

    val ratio = (page.width.toFloat() / page.height.toFloat()).coerceIn(0.25f, 3.5f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .background(Color(0xFF14151A))
            .pointerInput(page.pageNumber) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startX = down.position.x
                    val startY = down.position.y
                    var held = false
                    var moved = false
                    var released = false

                    val holdDeadline = System.currentTimeMillis() + 190L
                    while (!released) {
                        val event = withTimeoutOrNull(if (held) 5000L else (holdDeadline - System.currentTimeMillis()).coerceAtLeast(10L)) {
                            awaitPointerEvent()
                        }
                        if (event == null) {
                            if (!held && !moved) {
                                held = true
                                onHoldStart()
                            }
                            continue
                        }
                        val ch = event.changes.firstOrNull { it.id == down.id }
                        if (ch == null || !ch.pressed) {
                            released = true
                            break
                        }
                        if (!held && hypot(ch.position.x - startX, ch.position.y - startY) > slopPx) {
                            moved = true
                            break
                        }
                        if (held) {
                            ch.consume()
                        }
                    }
                    if (held) {
                        // Wait until finger lifts if we timed out
                        onHoldEnd()
                    } else if (!moved && released) {
                        onTap()
                    }
                }
            },
    ) {
        val loaded = bmp
        if (loaded != null && !loaded.isRecycled) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = "Page ${page.pageNumber}",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White.copy(alpha = 0.45f))
            }
        }
        if (isPeeking) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(
                        if (showTranslated) R.string.manga_reader_mode_translated
                        else R.string.manga_reader_mode_original,
                    ),
                    style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
