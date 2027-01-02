package app.simplifymy.browser.feature.importexport

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.components
import app.simplifymy.browser.core.importexport.FullMigrationData
import app.simplifymy.browser.core.importexport.FullMigrationImporter
import app.simplifymy.browser.core.importexport.TabImportParser
import app.simplifymy.browser.feature.tabgroups.TabGroupsViewModel
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Checkbox
import app.simplifymy.browser.ui.component.FeedbackCue
import app.simplifymy.browser.ui.component.GlassVariant
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.LocalHazeState
import app.simplifymy.browser.ui.component.Screen
import app.simplifymy.browser.ui.component.ScreenHeader
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.component.touchThroughBarrier
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Space
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun ImportTabsScreen(
    groupsViewModel: TabGroupsViewModel,
    initialPayload: String? = null,
    onConsumeInitialPayload: () -> Unit = {},
    onImported: (summaryMessage: String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val scope = rememberCoroutineScope()

    var rawText by remember { mutableStateOf("") }
    var migrationData by remember { mutableStateOf(FullMigrationData()) }
    var selectedIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var importing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }

    fun applyParsed(text: String, sourceLabel: String? = null) {
        rawText = text.take(2000)
        val full = TabImportParser.parseFullMigration(text)
        migrationData = full
        selectedIndices = full.tabGroups.indices.toSet()
        statusMessage = if (full.isEmpty) {
            "Không tìm thấy liên kết hợp lệ. Hãy chọn tệp JSON/HTML từ Chrome hoặc Edge."
        } else {
            val parts = buildList {
                if (full.tabGroups.isNotEmpty()) add("${full.tabGroups.size} nhóm (${full.totalTabGroupTabs} thẻ)")
                if (full.bookmarks.isNotEmpty()) add("${full.bookmarks.size} dấu trang")
                if (full.topSites.isNotEmpty()) add("${full.topSites.size} trang hay mở")
                if (full.history.isNotEmpty()) add("${full.history.size} lịch sử")
            }
            buildString {
                if (sourceLabel != null) append(sourceLabel).append(": ")
                append("Đã tìm thấy ").append(parts.joinToString(", "))
            }
        }
    }

    LaunchedEffect(initialPayload) {
        if (!initialPayload.isNullOrBlank()) {
            applyParsed(initialPayload, null)
            onConsumeInitialPayload()
        }
    }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }
            if (text != null) {
                applyParsed(text, "Tệp đã đọc")
            } else {
                statusMessage = "Không thể đọc tệp đã chọn"
            }
        }
    }

    val saveExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val json = groupsViewModel.exportGroupsJson()
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(json) }
                    true
                }.getOrDefault(false)
            }
            statusMessage = if (ok) "Đã xuất toàn bộ Nhóm thẻ ra JSON" else "Xuất tệp thất bại"
        }
    }

    val hazeState = rememberHazeState()
    CompositionLocalProvider(LocalHazeState provides hazeState) {
    Screen(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        ScreenHeader(stringResource(R.string.import_title), onBack = onBack)

        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .hazeSource(hazeState)
                .padding(horizontal = Space.screen),
            contentPadding = PaddingValues(
                top = 4.dp,
                bottom = if (!migrationData.isEmpty) 92.dp else 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ImportActionPill(
                        icon = BrowserIcons.Import,
                        label = stringResource(R.string.import_pick_file),
                        primary = true,
                        modifier = Modifier.weight(1f),
                        onClick = { openFile.launch(arrayOf("text/html", "application/json", "text/plain", "*/*")) },
                    )
                    ImportActionPill(
                        icon = BrowserIcons.Copy,
                        label = stringResource(R.string.import_paste),
                        primary = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            if (clip.isNotBlank()) {
                                Haptics.tick(context)
                                applyParsed(clip, "Clipboard")
                            } else {
                                statusMessage = "Clipboard đang trống"
                            }
                        },
                    )
                    ImportActionPill(
                        icon = BrowserIcons.Share,
                        label = stringResource(R.string.import_export),
                        primary = false,
                        modifier = Modifier.weight(1f),
                        onClick = { saveExport.launch("prism-tabgroups-${LocalDate.now()}.json") },
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(shape = RoundedCornerShape(20.dp), elevated = false, surfaceAlpha = 0.92f, useBackdropBlur = false)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicTextField(
                        value = rawText,
                        onValueChange = { rawText = it },
                        textStyle = BrowserTheme.type.meta.copy(color = colors.text),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp, max = 140.dp),
                        decorationBox = { inner ->
                            Box {
                                if (rawText.isEmpty()) {
                                    Text(
                                        "Dán danh sách URL, Chrome/Edge Bookmarks HTML, hoặc JSON chuyển dữ liệu…",
                                        style = BrowserTheme.type.meta,
                                        color = colors.textFaint,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        val hasText = rawText.isNotBlank()
                        val parseFill = when {
                            hasText -> colors.accent.copy(alpha = if (colors.isLight) 0.16f else 0.24f)
                            colors.isLight -> Color(0xFFE9ECF3)
                            else -> Color.White.copy(alpha = 0.10f)
                        }
                        val parseBorder = when {
                            hasText -> colors.accent.copy(alpha = if (colors.isLight) 0.42f else 0.48f)
                            colors.isLight -> Color(0x28000000)
                            else -> Color.White.copy(alpha = 0.18f)
                        }
                        val parseTextColor = when {
                            hasText -> colors.accent
                            colors.isLight -> Color(0xFF2B3A55)
                            else -> colors.textMuted
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(parseFill)
                                .border(1.dp, parseBorder, CircleShape)
                                .tactilePress(scaleDown = 0.92f) { applyParsed(rawText) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                stringResource(R.string.import_parse),
                                style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                                color = parseTextColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            statusMessage?.let { msg ->
                item {
                    Text(
                        msg,
                        style = BrowserTheme.type.meta,
                        color = if (migrationData.isEmpty) colors.danger else colors.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceAlt)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // Extra Chrome/Edge migration summary (Bookmarks, Top Sites, History)
            if (migrationData.bookmarks.isNotEmpty() || migrationData.topSites.isNotEmpty() || migrationData.history.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(shape = RoundedCornerShape(20.dp), elevated = false, surfaceAlpha = 0.92f, useBackdropBlur = false)
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Dữ liệu trình duyệt đi kèm", style = BrowserTheme.type.label, color = colors.text)
                            val extras = buildList {
                                if (migrationData.bookmarks.isNotEmpty()) add("Dấu trang: ${migrationData.bookmarks.size}")
                                if (migrationData.topSites.isNotEmpty()) add("Trang nhanh: ${migrationData.topSites.size}")
                                if (migrationData.history.isNotEmpty()) add("Lịch sử: ${migrationData.history.size}")
                            }
                            Text(extras.joinToString(" · "), style = BrowserTheme.type.meta, color = colors.accent)
                        }
                    }
                }
            }

            if (migrationData.tabGroups.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "NHÓM THẺ (${selectedIndices.size}/${migrationData.tabGroups.size})",
                            style = BrowserTheme.type.section,
                            color = colors.textMuted,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            stringResource(if (selectedIndices.size == migrationData.tabGroups.size) R.string.tab_groups_none else R.string.tab_groups_all),
                            style = BrowserTheme.type.meta,
                            color = colors.accent,
                            modifier = Modifier.tactilePress(scaleDown = 0.92f) {
                                selectedIndices = if (selectedIndices.size == migrationData.tabGroups.size) emptySet() else migrationData.tabGroups.indices.toSet()
                            },
                        )
                    }
                }
                itemsIndexed(migrationData.tabGroups) { index, group ->
                    val checked = index in selectedIndices
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (checked) colors.accent.copy(alpha = 0.12f) else colors.surface)
                            .border(1.dp, if (checked) colors.accent.copy(alpha = 0.45f) else colors.hairline, RoundedCornerShape(18.dp))
                            .tactilePress(scaleDown = 0.975f) {
                                selectedIndices = if (checked) selectedIndices - index else selectedIndices + index
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            BrowserIcons.Folder,
                            contentDescription = null,
                            tint = group.colorArgb?.let { Color(it) } ?: colors.accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(group.name, style = BrowserTheme.type.label, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${group.tabs.size} thẻ" + if (group.tabs.isNotEmpty()) " · " + group.tabs.take(2).joinToString(", ") { it.title } else " (nhóm trống)",
                                style = BrowserTheme.type.meta,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Checkbox(checked)
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(shape = RoundedCornerShape(20.dp), elevated = false, surfaceAlpha = 0.92f, useBackdropBlur = false)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().tactilePress(scaleDown = 0.985f) { showGuide = !showGuide },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.import_guide_title), style = BrowserTheme.type.label, color = colors.text, modifier = Modifier.weight(1f))
                        Text(stringResource(if (showGuide) R.string.import_guide_hide else R.string.import_guide_show), style = BrowserTheme.type.meta, color = colors.accent)
                    }
                    if (showGuide) {
                        Text(
                            "1. Đầy đủ nhất (qua PC): Chạy script đi kèm\npython tools/migrate_tabs_adb.py --full-migration --push\nđể xuất TOÀN BỘ nhóm thẻ Chrome & Edge + lịch sử + dấu trang + top sites sang Download/prism_full_migration.json.\n\n" +
                                "2. File HTML từ PC: Xuất Bookmarks HTML từ Chrome/Edge rồi bấm Chọn tệp.\n\n" +
                                "3. Chia sẻ nhanh trên điện thoại: Chọn nhiều thẻ trong Chrome/Edge → Chia sẻ → PrismBrowser.",
                            style = BrowserTheme.type.meta,
                            color = colors.textMuted,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }

        if (!migrationData.isEmpty) {
            val chosenGroups = selectedIndices.sorted().mapNotNull { migrationData.tabGroups.getOrNull(it) }
            val chosenData = migrationData.copy(tabGroups = chosenGroups)
            val totalItems = chosenGroups.sumOf { it.tabs.size } + chosenData.bookmarks.size + chosenData.topSites.size + chosenData.history.size
            val canImport = !importing && (chosenGroups.isNotEmpty() || totalItems > 0)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = 540.dp)
                    .fillMaxWidth()
                    .padding(start = Space.screen, end = Space.screen, bottom = 12.dp)
                    .liquidGlass(
                        shape = CircleShape,
                        elevated = true,
                        accentTint = if (canImport) colors.accent else null,
                        variant = if (canImport) GlassVariant.Prominent else GlassVariant.Regular,
                        useBackdropBlur = !canImport,
                        surfaceAlpha = 0.72f,
                    )
                    .tactilePress(
                        enabled = canImport,
                        scaleDown = 0.96f,
                        cue = FeedbackCue.GENTLE_CONFIRM,
                    ) {
                        importing = true
                        scope.launch {
                            val res = FullMigrationImporter(context.components).importAll(chosenData)
                            importing = false
                            val summary = "Đã nhập ${res.groupsCount} nhóm (${res.tabsCount} thẻ), ${res.bookmarksCount} dấu trang, ${res.topSitesCount} trang nhanh, ${res.historyCount} lịch sử"
                            onImported(summary)
                        }
                    }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (importing) "Đang nhập dữ liệu…" else "Nhập tất cả (${chosenGroups.size} nhóm · ${chosenGroups.sumOf { it.tabs.size }} thẻ)",
                    style = BrowserTheme.type.label,
                    color = if (!importing) colors.onAccent else colors.textFaint,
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

@Composable
private fun ImportActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    val pillModifier = if (primary) {
        modifier.liquidGlass(
            shape = CircleShape,
            elevated = true,
            accentTint = colors.accent,
            variant = GlassVariant.Prominent,
            useBackdropBlur = false,
        )
    } else {
        val fill = if (colors.isLight) Color(0xFFE7EAF2) else Color(0xFF282A36)
        val stroke = if (colors.isLight) Color(0x28000000) else Color.White.copy(alpha = 0.16f)
        modifier
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, stroke, CircleShape)
    }
    Row(
        modifier = pillModifier
            .tactilePress(scaleDown = 0.94f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = label, tint = if (primary) colors.onAccent else colors.text, modifier = Modifier.size(15.dp))
        Text(
            label,
            style = BrowserTheme.type.meta.copy(fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium),
            color = if (primary) colors.onAccent else colors.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
