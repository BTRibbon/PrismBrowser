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
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.simplifymy.browser.R
import app.simplifymy.browser.components
import app.simplifymy.browser.core.manga.LocalLlamaServerManager
import app.simplifymy.browser.core.manga.PcAiConnectionState
import app.simplifymy.browser.core.manga.TranslatedChapterPage
import app.simplifymy.browser.core.manga.TranslatedChapterStore
import app.simplifymy.browser.core.settings.MangaTargetLang
import app.simplifymy.browser.ui.component.Toggle
import app.simplifymy.browser.ui.component.BrowserDialog
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.InputField
import app.simplifymy.browser.ui.component.LiquidGlassDropdownMenu
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.MenuDivider
import app.simplifymy.browser.ui.component.MenuRow
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Contrast
import app.simplifymy.browser.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Fullscreen zero-gap vertical manga reader for batch-translated chapters saved inside Tab Groups.
 *
 * Fixes:
 *  - Smooth 120fps scrolling even after press-and-hold peeking original pages (scroll-safe gesture
 *    handler with immediate release on vertical drag, `try/finally` cleanup, and scroll listener).
 *  - Scaled bitmap decoding (`inSampleSize`) capped to screen width to eliminate GC jank.
 *  - Full-bleed Clean Reading Mode (single tap toggles header & Android system bars).
 *  - Compact live AI RAM indicator & 1-tap `Tắt AI` pill directly inside the reader bar.
 */
@Composable
fun TranslatedMangaReaderScreen(
    chapterId: String,
    fallbackTitle: String = "",
    onControlsVisibleChanged: (Boolean) -> Unit = {},
    onOpenQuickSettings: () -> Unit = {},
    onOpenSourceUrl: (String) -> Unit = {},
    onPinPreviewBitmap: ((Bitmap) -> Unit)? = null,
    onCropPreviewBitmap: ((Bitmap) -> Unit)? = null,
    onAlignToSource: (() -> Unit)? = null,
    onBack: (exitSnapshot: Bitmap?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chapterStore = context.components.translatedChapterStore
    val batchProgress by context.components.mangaBatchTranslator.progress.collectAsStateWithLifecycle()
    val serverState by context.components.mangaTranslator.serverState.collectAsStateWithLifecycle()
    val pcState by context.components.pcAiDiscovery.state.collectAsStateWithLifecycle()
    val driveSyncState by context.components.driveSyncManager.uiState.collectAsStateWithLifecycle()
    val remoteChapterIds by context.components.driveSyncManager.remoteChapterIds.collectAsStateWithLifecycle()
    val downloadingChapterIds by context.components.driveSyncManager.downloadingChapterIds.collectAsStateWithLifecycle()
    val storeVersion by chapterStore.version.collectAsStateWithLifecycle()
    val scrollStore = context.components.scrollPositionStore

    val meta = remember(chapterId, storeVersion) { chapterStore.loadMeta(chapterId) }
    val chapterSizeBytes = remember(chapterId, storeVersion) { chapterStore.getChapterDiskSizeBytes(chapterId) }
    val isDownloadingChapter = chapterId in downloadingChapterIds
    val isBackedUpOnDrive = chapterId in remoteChapterIds
    var downloadError by remember(chapterId) { mutableStateOf<String?>(null) }
    var readerNotice by remember(chapterId) { mutableStateOf<String?>(null) }
    var confirmFreeStorage by remember { mutableStateOf(false) }
    var showTranslatedFirst by remember(chapterId) { mutableStateOf(meta?.showTranslatedFirst ?: true) }
    LaunchedEffect(meta?.showTranslatedFirst) {
        if (meta != null) showTranslatedFirst = meta.showTranslatedFirst
    }

    val availableLayers = remember(meta) {
        meta?.availableLayers?.takeIf { it.isNotEmpty() }
            ?: listOf(TranslatedChapterStore.LAYER_ORIG, meta?.targetLang ?: TranslatedChapterStore.LAYER_VI).distinct()
    }
    val primaryLayer = remember(meta, availableLayers) {
        meta?.primaryLayer?.takeIf { it in availableLayers } ?: meta?.targetLang ?: TranslatedChapterStore.LAYER_VI
    }
    val secondaryLayer = remember(meta, availableLayers) {
        meta?.secondaryLayer?.takeIf { it in availableLayers } ?: TranslatedChapterStore.LAYER_ORIG
    }

    var holdingPage by remember { mutableStateOf<Int?>(null) }
    var showControls by remember { mutableStateOf(true) }
    var cleanReadingMode by remember { mutableStateOf(false) }
    var showReaderMenu by remember { mutableStateOf(false) }
    var showContinueDialog by remember { mutableStateOf(false) }
    var showAddLanguageDialog by remember { mutableStateOf(false) }
    var showLayerPairDialog by remember { mutableStateOf(false) }

    LaunchedEffect(showControls, cleanReadingMode) {
        onControlsVisibleChanged(showControls && !cleanReadingMode)
    }
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view) {
        val window = (context as? android.app.Activity)?.window
        val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val prevLight = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = false
        onDispose {
            onControlsVisibleChanged(true)
            if (prevLight != null) controller.isAppearanceLightStatusBars = prevLight
        }
    }

    val scrollKey = "manga_chapter:$chapterId"
    val initialScroll = remember(scrollKey) { scrollStore.get(scrollKey) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialScroll?.first ?: 0,
        initialFirstVisibleItemScrollOffset = initialScroll?.second ?: 0,
    )

    // Always clear peek state whenever LazyColumn begins scrolling so scrolling can NEVER freeze.
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && holdingPage != null) {
            holdingPage = null
        }
    }

    @OptIn(FlowPreview::class)
    LaunchedEffect(listState, scrollKey) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .debounce(150L)
            .collect { (idx, off) -> scrollStore.save(scrollKey, idx, off) }
    }
    DisposableEffect(scrollKey) {
        onDispose { scrollStore.save(scrollKey, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
    }

    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val isWideScreen = configuration.screenWidthDp >= 720
    val maxDecodeWidthPx = remember(configuration.screenWidthDp, density.density) {
        with(density) { configuration.screenWidthDp.dp.roundToPx() }.coerceIn(720, 1600)
    }

    // Bounded in-memory LRU cache (~64 MB) for silky 120fps vertical scrolling
    val bmpCache = remember(chapterId) {
        object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }
    }

    val pages = meta?.pages.orEmpty()

    suspend fun captureViewportBitmap(maxOutWidthPx: Int = 720): Bitmap? {
        val info = listState.layoutInfo
        val visible = info.visibleItemsInfo.filter { it.key is Int }
        if (pages.isEmpty() || visible.isEmpty()) return null
        val vpW = info.viewportSize.width.coerceAtLeast(1)
        val vpH = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
        val snapshotItems = visible.map { Triple(it.key as Int, it.offset, it.size) }
        val pageByNum = pages.associateBy { it.pageNumber }
        val curHolding = holdingPage
        val curShowTransFirst = showTranslatedFirst
        val curPrimary = primaryLayer
        val curSecondary = secondaryLayer
        val startOff = info.viewportStartOffset
        return withContext(Dispatchers.Default) {
            val scale = (maxOutWidthPx.toFloat() / vpW.toFloat()).coerceAtMost(1f)
            val outW = (vpW * scale).toInt().coerceAtLeast(64)
            val outH = (vpH * scale).toInt().coerceIn(64, 1600)
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(out)
            canvas.drawColor(android.graphics.Color.rgb(9, 9, 11))
            val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            for ((pageNum, itemOffset, itemSize) in snapshotItems) {
                val page = pageByNum[pageNum] ?: continue
                val showingPrimary = if (curHolding == pageNum) !curShowTransFirst else curShowTransFirst
                val activeLayer = if (showingPrimary) curPrimary else curSecondary
                val fileName = page.fileForLayer(activeLayer) ?: page.fileForLayer(curPrimary) ?: page.origFile
                val file = chapterStore.pageFile(chapterId, fileName)
                val cacheKey = "${file.absolutePath}@$maxDecodeWidthPx@$storeVersion@${file.lastModified()}"
                val bmp = bmpCache.get(cacheKey) ?: decodeSampledBitmap(file, maxDecodeWidthPx)?.also {
                    bmpCache.put(cacheKey, it)
                } ?: continue
                val dstTop = (itemOffset - startOff) * scale
                val dstBottom = (itemOffset + itemSize - startOff) * scale
                val srcRect: android.graphics.Rect? = null
                canvas.drawBitmap(bmp, srcRect, android.graphics.RectF(0f, dstTop, outW.toFloat(), dstBottom), paint)
            }
            out
        }
    }

    val exitWithSnapshot: () -> Unit = {
        scope.launch {
            val snap = runCatching { captureViewportBitmap(720) }.getOrNull()
            onBack(snap)
        }
    }

    BackHandler(onBack = exitWithSnapshot)
    val visiblePos by remember(pages) {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceIn(1, pages.size.coerceAtLeast(1)) }
    }
    val visiblePageNum by remember(pages) {
        derivedStateOf {
            pages.getOrNull(listState.firstVisibleItemIndex)?.pageNumber ?: 1
        }
    }
    val isBatchingThis = batchProgress.active && batchProgress.chapterId == chapterId
    val isScrollingNow by rememberUpdatedState(listState.isScrollInProgress)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF09090B)),
    ) {
        // Sibling Layer 0 touch barrier: blocks touches to underlying GeckoView WITHOUT ever
        // running parent Final-pass consumption above LazyColumn!
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                },
        )
        if (pages.isEmpty()) {
            if (isBatchingThis) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = BrowserTheme.colors.accent)
                    Text(
                        stringResource(R.string.manga_reader_waiting_first_page),
                        style = BrowserTheme.type.body,
                        color = Color.White,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 24.dp)
                        .widthIn(max = 380.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(Color(0xEB171822))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(26.dp))
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        BrowserIcons.Download,
                        contentDescription = null,
                        tint = BrowserTheme.colors.accent,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        stringResource(R.string.manga_reader_cloud_missing_title),
                        style = BrowserTheme.type.title,
                        color = Color.White,
                    )
                    Text(
                        text = when {
                            isBackedUpOnDrive -> stringResource(R.string.manga_reader_cloud_available_body)
                            driveSyncState.signedIn -> stringResource(R.string.manga_reader_cloud_not_backed_up_body)
                            else -> stringResource(R.string.manga_reader_cloud_signin_hint)
                        },
                        style = BrowserTheme.type.meta,
                        color = Color.White.copy(alpha = 0.78f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    downloadError?.let { err ->
                        Text(
                            text = err,
                            style = BrowserTheme.type.meta,
                            color = Color(0xFFFF6B6B),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    if (driveSyncState.signedIn) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlass(
                                    shape = CircleShape,
                                    elevated = true,
                                    accentTint = BrowserTheme.colors.accent,
                                    variant = app.simplifymy.browser.ui.component.GlassVariant.Prominent,
                                    useBackdropBlur = false,
                                )
                                .tactilePress(enabled = !isDownloadingChapter, scaleDown = 0.95f) {
                                    downloadError = null
                                    Haptics.click(context)
                                    scope.launch {
                                        val res = context.components.driveSyncManager.downloadChapterOnDemand(chapterId)
                                        res.onSuccess { ok ->
                                            if (ok) {
                                                Haptics.success(context)
                                                readerNotice = context.getString(R.string.manga_reader_download_ok)
                                            }
                                        }.onFailure { err ->
                                            downloadError = err.message ?: context.getString(R.string.manga_reader_download_failed)
                                        }
                                    }
                                }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isDownloadingChapter) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White,
                                    )
                                    Text(
                                        stringResource(R.string.manga_reader_downloading_drive),
                                        style = BrowserTheme.type.label,
                                        color = Color.White,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            } else {
                                Text(
                                    stringResource(R.string.manga_reader_download_drive_btn),
                                    style = BrowserTheme.type.label,
                                    color = Color.White,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(0.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                items(pages, key = { it.pageNumber }) { page ->
                    val showingPrimary = if (holdingPage == page.pageNumber) !showTranslatedFirst else showTranslatedFirst
                    val activeLayer = if (showingPrimary) primaryLayer else secondaryLayer
                    val fileName = page.fileForLayer(activeLayer) ?: page.fileForLayer(primaryLayer) ?: page.origFile
                    val file = remember(chapterId, page, fileName) {
                        chapterStore.pageFile(chapterId, fileName)
                    }
                    ReaderPageItem(
                        page = page,
                        file = file,
                        storeVersion = storeVersion,
                        isWideScreen = isWideScreen,
                        activeLayerLabel = layerShortLabel(activeLayer),
                        isPeeking = holdingPage == page.pageNumber,
                        bmpCache = bmpCache,
                        maxDecodeWidthPx = maxDecodeWidthPx,
                        isListScrolling = { isScrollingNow },
                        onTap = {
                            if (cleanReadingMode) {
                                cleanReadingMode = false
                                showControls = true
                            } else {
                                showControls = !showControls
                            }
                        },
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

        // Minimal floating dark frosted header bar (auto-hides in Clean Reading Mode)
        // Forced-dark BrowserTheme scope guarantees LiquidGlassDropdownMenu & controls match dark reader bar.
        val readerSettings by context.components.currentSettings.collectAsStateWithLifecycle()
        AnimatedVisibility(
            visible = showControls && !cleanReadingMode,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            BrowserTheme(
                mode = ThemeMode.Dark,
                accent = readerSettings.accent,
                contrast = Contrast.Normal,
                corners = readerSettings.corners,
                family = readerSettings.font,
                textScale = readerSettings.textScale,
                menuDensity = readerSettings.menuDensity,
            ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(
                            shape = RoundedCornerShape(24.dp),
                            elevated = true,
                            surfaceAlpha = 0.72f,
                            useBackdropBlur = false,
                            luminousSheen = true,
                            allowTranslucentFallback = true,
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .border(0.8.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                            .tactilePress(scaleDown = 0.88f, onClick = exitWithSnapshot),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            BrowserIcons.Back,
                            contentDescription = stringResource(R.string.action_back),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = meta?.title?.takeIf { it.isNotBlank() }
                                ?: fallbackTitle.takeIf { it.isNotBlank() }
                                ?: "Manga",
                            style = BrowserTheme.type.label,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val counter = when {
                            pages.isEmpty() -> "0/${meta?.totalTarget ?: 0}"
                            isBatchingThis -> "$visiblePos/${meta?.totalTarget ?: pages.size} · ${batchProgress.completed}/${batchProgress.total}"
                            pages.first().pageNumber > 1 -> stringResource(R.string.manga_reader_page_subrange, visiblePageNum, visiblePos, pages.size)
                            else -> "$visiblePos/${pages.size}"
                        }
                        Text(
                            text = counter,
                            style = BrowserTheme.type.meta,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    // Default view switch: primaryLayer | secondaryLayer (e.g. Tiếng Việt | Ảnh gốc, or Tiếng Việt | Romaji)
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ReaderModePill(
                            label = layerShortLabel(primaryLayer),
                            selected = showTranslatedFirst,
                            onClick = {
                                Haptics.click(context)
                                showTranslatedFirst = true
                                chapterStore.setShowTranslatedFirst(chapterId, true)
                            },
                        )
                        ReaderModePill(
                            label = layerShortLabel(secondaryLayer),
                            selected = !showTranslatedFirst,
                            onClick = {
                                Haptics.click(context)
                                showTranslatedFirst = false
                                chapterStore.setShowTranslatedFirst(chapterId, false)
                            },
                        )
                    }
                    // Reader Options Menu (Clean Mode, Continue, Retranslate VI/EN/Romaji, Quick Settings, Unload AI)
                    Box {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .border(0.8.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                                .tactilePress(scaleDown = 0.88f) { showReaderMenu = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                BrowserIcons.More,
                                contentDescription = stringResource(R.string.action_more),
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        LiquidGlassDropdownMenu(
                            expanded = showReaderMenu,
                            onDismissRequest = { showReaderMenu = false },
                        ) {
                            MenuRow(
                                label = stringResource(R.string.manga_reader_clean_mode),
                                onClick = {
                                    Haptics.tick(context)
                                    showReaderMenu = false
                                    cleanReadingMode = true
                                    showControls = false
                                },
                                icon = BrowserIcons.Fullscreen,
                            )
                            if (meta != null && (meta.totalSourcePages > (pages.maxOfOrNull { it.pageNumber } ?: 0) || meta.sourceUrl.isNotBlank())) {
                                MenuRow(
                                    label = stringResource(R.string.manga_reader_continue_translate),
                                    onClick = {
                                        showReaderMenu = false
                                        showContinueDialog = true
                                    },
                                    icon = BrowserIcons.Download,
                                )
                            }
                            if (pages.isNotEmpty() && availableLayers.size >= 2) {
                                MenuRow(
                                    label = stringResource(R.string.manga_reader_layer_pair_menu),
                                    onClick = {
                                        showReaderMenu = false
                                        showLayerPairDialog = true
                                    },
                                    icon = BrowserIcons.Folder,
                                )
                            }
                            if (pages.isNotEmpty() && onPinPreviewBitmap != null) {
                                MenuRow(
                                    label = stringResource(R.string.manga_reader_pin_preview),
                                    onClick = {
                                        Haptics.tick(context)
                                        showReaderMenu = false
                                        scope.launch {
                                            val snap = captureViewportBitmap(720)
                                            if (snap != null) onPinPreviewBitmap(snap)
                                        }
                                    },
                                    icon = BrowserIcons.Pin,
                                )
                            }
                            if (pages.isNotEmpty() && onCropPreviewBitmap != null) {
                                MenuRow(
                                    label = stringResource(R.string.manga_reader_crop_preview),
                                    onClick = {
                                        Haptics.tick(context)
                                        showReaderMenu = false
                                        scope.launch {
                                            val snap = captureViewportBitmap(1080)
                                            if (snap != null) onCropPreviewBitmap(snap)
                                        }
                                    },
                                    icon = BrowserIcons.Crop,
                                )
                            }
                            if (onAlignToSource != null) {
                                MenuRow(
                                    label = stringResource(R.string.align_single_translated_menu),
                                    onClick = {
                                        Haptics.tick(context)
                                        showReaderMenu = false
                                        onAlignToSource()
                                    },
                                    icon = BrowserIcons.Move,
                                )
                            }
                            if (pages.isNotEmpty()) {
                                MenuDivider()
                            }
                            if (pages.isNotEmpty()) {
                                MenuRow(
                                    label = stringResource(R.string.manga_reader_add_lang_menu),
                                    onClick = {
                                        showReaderMenu = false
                                        showAddLanguageDialog = true
                                    },
                                    icon = BrowserIcons.Translate,
                                )
                                if (chapterSizeBytes > 0L) {
                                    MenuRow(
                                        label = stringResource(R.string.manga_reader_free_storage_menu, formatBytesShort(chapterSizeBytes)),
                                        onClick = {
                                            showReaderMenu = false
                                            confirmFreeStorage = true
                                        },
                                        icon = BrowserIcons.Delete,
                                        destructive = true,
                                    )
                                }
                            }
                            MenuRow(
                                label = stringResource(R.string.manga_quick_title),
                                onClick = {
                                    showReaderMenu = false
                                    onOpenQuickSettings()
                                },
                                icon = BrowserIcons.Settings,
                            )
                            if (serverState != LocalLlamaServerManager.ServerRunState.Stopped) {
                                MenuDivider()
                                MenuRow(
                                    label = stringResource(R.string.menu_manga_unload_ai),
                                    onClick = {
                                        showReaderMenu = false
                                        scope.launch {
                                            context.components.settings.setMangaTranslateEnabled(false)
                                            context.components.mangaTranslator.unloadAiNow()
                                        }
                                    },
                                    icon = BrowserIcons.Exit,
                                    destructive = true,
                                )
                            }
                            if (!meta?.sourceUrl.isNullOrBlank()) {
                                MenuDivider()
                                MenuRow(
                                    label = stringResource(R.string.manga_reader_open_source),
                                    onClick = {
                                        showReaderMenu = false
                                        onOpenSourceUrl(meta!!.sourceUrl)
                                    },
                                    icon = BrowserIcons.Forward,
                                )
                            }
                        }
                    }
                }

                // Compact status row: PC/AI RAM state (with 1-tap unload) + hold hint
                Row(
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val pcReady = pcState as? PcAiConnectionState.Ready
                    val aiRunning = serverState != LocalLlamaServerManager.ServerRunState.Stopped
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                when {
                                    aiRunning -> Color(0xCC7F1D1D)
                                    pcReady != null -> Color(0xCC14532D)
                                    else -> Color.Black.copy(alpha = 0.58f)
                                },
                            )
                            .then(
                                if (aiRunning) {
                                    Modifier.tactilePress(scaleDown = 0.92f, hapticOnClick = false) {
                                        Haptics.click(context)
                                        scope.launch {
                                            context.components.settings.setMangaTranslateEnabled(false)
                                            context.components.mangaTranslator.unloadAiNow()
                                        }
                                    }
                                } else {
                                    Modifier.tactilePress(scaleDown = 0.94f) { onOpenQuickSettings() }
                                },
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = when {
                                serverState == LocalLlamaServerManager.ServerRunState.Running -> stringResource(R.string.manga_reader_ai_stop)
                                serverState == LocalLlamaServerManager.ServerRunState.Starting -> stringResource(R.string.manga_ai_state_starting)
                                pcReady != null -> "PC ● ${pcReady.gpuName}"
                                else -> stringResource(R.string.manga_reader_ai_off_short)
                            },
                            style = BrowserTheme.type.meta.copy(fontWeight = if (aiRunning || pcReady != null) FontWeight.SemiBold else FontWeight.Normal),
                            color = when {
                                aiRunning -> Color(0xFFFCA5A5)
                                pcReady != null -> Color(0xFF86EFAC)
                                else -> Color.White.copy(alpha = 0.72f)
                            },
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (isBatchingThis && batchProgress.completed > 0) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0xCC166534))
                                .tactilePress(scaleDown = 0.92f, hapticOnClick = false) {
                                    Haptics.click(context)
                                    context.components.mangaBatchTranslator.finishAndKeepProgress()
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.manga_reader_keep_pages, batchProgress.completed),
                                style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                                color = Color(0xFFBBF7D0),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.58f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (isBatchingThis) {
                                stringResource(
                                    R.string.manga_reader_translating_more,
                                    batchProgress.completed,
                                    batchProgress.total,
                                )
                            } else {
                                stringResource(R.string.manga_reader_hold_hint)
                            },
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
        }

        if (showContinueDialog && meta != null) {
            val nextStart = (pages.maxOfOrNull { it.pageNumber } ?: 0) + 1
            val defaultEnd = if (meta.totalSourcePages >= nextStart) meta.totalSourcePages else nextStart + 4
            var fromText by remember { mutableStateOf(nextStart.toString()) }
            var toText by remember { mutableStateOf(defaultEnd.toString()) }
            val hasRomaji = TranslatedChapterStore.LAYER_ROMAJI in availableLayers
            var alsoRomaji by remember { mutableStateOf(hasRomaji) }
            BrowserDialog(
                title = stringResource(R.string.manga_reader_continue_translate),
                onDismiss = { showContinueDialog = false },
                confirmLabel = stringResource(R.string.manga_batch_start_btn),
                onConfirm = {
                    val f = fromText.toIntOrNull()?.coerceAtLeast(1) ?: nextStart
                    val t = toText.toIntOrNull()?.coerceAtLeast(f) ?: f
                    val baseLangs = availableLayers
                        .filter { it != TranslatedChapterStore.LAYER_ORIG && it != TranslatedChapterStore.LAYER_ROMAJI }
                        .mapNotNull { code -> MangaTargetLang.entries.find { it.code == code } }
                    val finalLangs = buildList {
                        addAll(baseLangs)
                        if (alsoRomaji) add(MangaTargetLang.Romaji)
                    }.distinct().ifEmpty {
                        listOf(MangaTargetLang.entries.find { it.code == meta.targetLang } ?: MangaTargetLang.Vietnamese)
                    }
                    context.components.mangaBatchTranslator.continueChapter(chapterId, f, t, finalLangs)
                    showContinueDialog = false
                },
                dismissLabel = stringResource(R.string.action_cancel),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.manga_batch_from), style = BrowserTheme.type.meta, color = BrowserTheme.colors.textMuted, maxLines = 1, softWrap = false)
                            InputField(
                                value = fromText,
                                onValueChange = { s -> fromText = s.filter { it.isDigit() }.take(4) },
                                placeholder = nextStart.toString(),
                                keyboardType = KeyboardType.Number,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.manga_batch_to), style = BrowserTheme.type.meta, color = BrowserTheme.colors.textMuted, maxLines = 1, softWrap = false)
                            InputField(
                                value = toText,
                                onValueChange = { s -> toText = s.filter { it.isDigit() }.take(4) },
                                placeholder = defaultEnd.toString(),
                                keyboardType = KeyboardType.Number,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (!hasRomaji) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.manga_include_romaji_label),
                                style = BrowserTheme.type.meta,
                                color = BrowserTheme.colors.text,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            Toggle(checked = alsoRomaji, onCheckedChange = { alsoRomaji = it })
                        }
                    }
                }
            }
        }

        readerNotice?.let { msg ->
            LaunchedEffect(msg) {
                kotlinx.coroutines.delay(2_400L)
                if (readerNotice == msg) readerNotice = null
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 28.dp)
                    .clip(CircleShape)
                    .background(Color(0xE6181922))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    text = msg,
                    style = BrowserTheme.type.label,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (confirmFreeStorage) {
            BrowserDialog(
                title = stringResource(R.string.manga_reader_free_storage_title),
                onDismiss = { confirmFreeStorage = false },
                confirmLabel = stringResource(R.string.manga_reader_free_storage_confirm),
                onConfirm = {
                    confirmFreeStorage = false
                    val freed = context.components.driveSyncManager.freeLocalChapterStorage(chapterId)
                    Haptics.success(context)
                    readerNotice = context.getString(R.string.manga_reader_free_storage_done, formatBytesShort(freed))
                },
                dismissLabel = stringResource(R.string.action_cancel),
                destructiveConfirm = true,
            ) {
                Text(
                    text = if (isBackedUpOnDrive) {
                        stringResource(R.string.manga_reader_free_storage_msg_backed_up, formatBytesShort(chapterSizeBytes))
                    } else {
                        stringResource(R.string.manga_reader_free_storage_msg_not_backed_up, formatBytesShort(chapterSizeBytes))
                    },
                    style = BrowserTheme.type.body,
                    color = BrowserTheme.colors.textMuted,
                )
            }
        }

        if (showLayerPairDialog) {
            var chosenPrimary by remember(primaryLayer) { mutableStateOf(primaryLayer) }
            var chosenSecondary by remember(secondaryLayer) { mutableStateOf(secondaryLayer) }
            BrowserDialog(
                title = stringResource(R.string.manga_reader_layer_pair_title),
                onDismiss = { showLayerPairDialog = false },
                confirmLabel = stringResource(R.string.action_save),
                onConfirm = {
                    Haptics.click(context)
                    chapterStore.setLayerPair(chapterId, chosenPrimary, chosenSecondary)
                    showTranslatedFirst = true
                    showLayerPairDialog = false
                },
                dismissLabel = stringResource(R.string.action_cancel),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.manga_reader_primary_layer),
                        style = BrowserTheme.type.label,
                        color = BrowserTheme.colors.text,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableLayers.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { layer ->
                                    LayerChoiceChip(
                                        label = layerShortLabel(layer),
                                        selected = chosenPrimary == layer,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Haptics.tick(context)
                                        chosenPrimary = layer
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.manga_reader_secondary_layer),
                        style = BrowserTheme.type.label,
                        color = BrowserTheme.colors.text,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableLayers.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { layer ->
                                    LayerChoiceChip(
                                        label = layerShortLabel(layer),
                                        selected = chosenSecondary == layer,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Haptics.tick(context)
                                        chosenSecondary = layer
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showAddLanguageDialog) {
            BrowserDialog(
                title = stringResource(R.string.manga_reader_add_lang_menu),
                onDismiss = { showAddLanguageDialog = false },
                confirmLabel = stringResource(R.string.action_done),
                onConfirm = { showAddLanguageDialog = false },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.manga_reader_add_lang_hint),
                        style = BrowserTheme.type.meta,
                        color = BrowserTheme.colors.textMuted,
                    )
                    val options = listOf(
                        Triple(stringResource(R.string.manga_lang_vi), listOf(MangaTargetLang.Vietnamese), TranslatedChapterStore.LAYER_VI in availableLayers),
                        Triple(stringResource(R.string.manga_lang_en), listOf(MangaTargetLang.English), TranslatedChapterStore.LAYER_EN in availableLayers),
                        Triple(stringResource(R.string.manga_lang_romaji), listOf(MangaTargetLang.Romaji), TranslatedChapterStore.LAYER_ROMAJI in availableLayers),
                        Triple(stringResource(R.string.manga_lang_vi_plus_romaji), listOf(MangaTargetLang.Vietnamese, MangaTargetLang.Romaji), false),
                        Triple(stringResource(R.string.manga_lang_en_plus_romaji), listOf(MangaTargetLang.English, MangaTargetLang.Romaji), false),
                    )
                    options.forEach { (label, langs, exists) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(BrowserTheme.colors.surface)
                                .tactilePress(scaleDown = 0.96f, hapticOnClick = false) {
                                    Haptics.click(context)
                                    showAddLanguageDialog = false
                                    context.components.mangaBatchTranslator.addLanguagesToChapter(chapterId, langs)
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = label,
                                style = BrowserTheme.type.body,
                                color = BrowserTheme.colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            Text(
                                text = stringResource(
                                    if (exists) R.string.manga_layer_exists_update
                                    else R.string.manga_layer_add_new,
                                ),
                                style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                                color = if (exists) BrowserTheme.colors.textMuted else BrowserTheme.colors.accent,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun layerShortLabel(code: String): String = when (code) {
    TranslatedChapterStore.LAYER_ORIG -> stringResource(R.string.manga_reader_mode_original)
    TranslatedChapterStore.LAYER_VI -> stringResource(R.string.manga_layer_vi_short)
    TranslatedChapterStore.LAYER_EN -> stringResource(R.string.manga_layer_en_short)
    TranslatedChapterStore.LAYER_ROMAJI -> "Romaji"
    else -> stringResource(R.string.manga_reader_mode_translated)
}

@Composable
private fun LayerChoiceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.accent else colors.surface)
            .tactilePress(scaleDown = 0.94f, hapticOnClick = false, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = BrowserTheme.type.meta.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) colors.onAccent else colors.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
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
            .tactilePress(scaleDown = 0.92f, hapticOnClick = false, onClick = onClick)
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
    storeVersion: Int,
    isWideScreen: Boolean,
    activeLayerLabel: String,
    isPeeking: Boolean,
    bmpCache: LruCache<String, Bitmap>,
    maxDecodeWidthPx: Int,
    isListScrolling: () -> Boolean,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
) {
    val cacheKey = "${file.absolutePath}@$maxDecodeWidthPx@$storeVersion@${file.lastModified()}"
    val cached = bmpCache.get(cacheKey)
    val bmp by produceState<Bitmap?>(initialValue = cached, cacheKey) {
        value = cached ?: withContext(Dispatchers.IO) {
            decodeSampledBitmap(file, maxDecodeWidthPx)?.also { decoded ->
                bmpCache.put(cacheKey, decoded)
            }
        }
    }

    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnHoldEnd by rememberUpdatedState(onHoldEnd)
    val currentIsScrolling by rememberUpdatedState(isListScrolling)

    val ratio = (page.width.toFloat() / page.height.toFloat()).coerceIn(0.25f, 3.5f)
    Box(
        modifier = Modifier
            .then(if (isWideScreen) Modifier.widthIn(max = 860.dp) else Modifier)
            .fillMaxWidth()
            .aspectRatio(ratio)
            .background(Color(0xFF14151A))
            .pointerInput(page.pageNumber) {
                val touchSlop = viewConfiguration.touchSlop
                val holdDelayMs = 320L
                val cancelPeekDragPx = touchSlop * 1.4f
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Never compete with active LazyColumn scroll/fling
                    if (currentIsScrolling() || down.isConsumed) return@awaitEachGesture

                    val startX = down.position.x
                    val startY = down.position.y
                    val holdDeadline = System.currentTimeMillis() + holdDelayMs
                    var held = false
                    var moved = false
                    var released = false

                    try {
                        while (!released) {
                            if (currentIsScrolling()) {
                                moved = true
                                break
                            }
                            val waitMs = if (held) 10_000L else (holdDeadline - System.currentTimeMillis()).coerceAtLeast(10L)
                            val event = withTimeoutOrNull(waitMs) { awaitPointerEvent() }
                            if (event == null) {
                                if (!held && !moved && !currentIsScrolling()) {
                                    held = true
                                    currentOnHoldStart()
                                } else if (held) {
                                    break
                                }
                                continue
                            }
                            val ch = event.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed) {
                                released = true
                                break
                            }
                            if (ch.isConsumed) {
                                moved = true
                                break
                            }
                            val dx = ch.position.x - startX
                            val dy = ch.position.y - startY
                            val dist = hypot(dx, dy)
                            if (!held && dist > touchSlop) {
                                // Yield immediately to LazyColumn vertical scrolling without consuming
                                moved = true
                                break
                            }
                            if (held) {
                                // If user starts dragging vertically while peeking, cancel peek immediately so scroll works!
                                if (abs(dy) > cancelPeekDragPx || dist > cancelPeekDragPx * 1.2f) {
                                    moved = true
                                    break
                                }
                            }
                        }
                        if (!held && !moved && released && !currentIsScrolling()) {
                            currentOnTap()
                        }
                    } finally {
                        if (held) {
                            currentOnHoldEnd()
                        }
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
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                    color = Color.White.copy(alpha = 0.45f),
                )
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
                    text = activeLayerLabel,
                    style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

private fun decodeSampledBitmap(file: File, targetWidthPx: Int): Bitmap? = runCatching {
    val path = file.absolutePath
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val w = bounds.outWidth
    if (w <= 0) return@runCatching null
    var sample = 1
    while (w / (sample * 2) >= targetWidthPx) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    BitmapFactory.decodeFile(path, opts)
}.getOrNull()

internal fun formatBytesShort(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(java.util.Locale.US, "%.1f GB", gb)
        mb >= 1.0 -> String.format(java.util.Locale.US, "%.1f MB", mb)
        else -> String.format(java.util.Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
    }
}
