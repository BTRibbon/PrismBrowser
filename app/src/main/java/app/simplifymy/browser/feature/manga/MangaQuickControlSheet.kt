package app.simplifymy.browser.feature.manga

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.simplifymy.browser.R
import app.simplifymy.browser.components
import app.simplifymy.browser.core.manga.LocalLlamaServerManager
import app.simplifymy.browser.core.manga.PcAiConnectionState
import app.simplifymy.browser.core.manga.PcAiDiscoveryManager
import app.simplifymy.browser.core.settings.MangaEngineMode
import app.simplifymy.browser.core.settings.MangaPronounStyle
import app.simplifymy.browser.core.settings.MangaTargetLang
import app.simplifymy.browser.ui.component.BrowserDialog
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.GlassVariant
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.Toggle
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import kotlinx.coroutines.launch

/**
 * Instant Manga control center accessible from live web pages (`⚙` floating button / BrowserMenu)
 * AND inside TranslatedMangaReaderScreen — zero digging into Settings required!
 */
@Composable
fun MangaQuickControlSheet(
    showBatchAction: Boolean = false,
    currentPageUrl: String = "",
    onStartBatch: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = BrowserTheme.colors
    val settingsRepo = context.components.settings
    val settings by context.components.currentSettings.collectAsStateWithLifecycle()
    val pcState by context.components.pcAiDiscovery.state.collectAsStateWithLifecycle()
    val serverState by context.components.mangaTranslator.serverState.collectAsStateWithLifecycle()
    val translationLog by context.components.mangaTranslator.translationLog.collectAsStateWithLifecycle()
    val activeSeriesKey by context.components.mangaTranslator.activeSeriesKey.collectAsStateWithLifecycle()
    val storyMemoryVersion by context.components.mangaTranslator.storyMemoryVersion.collectAsStateWithLifecycle()
    val liveVaultVersion by context.components.mangaTranslator.liveVault.version.collectAsStateWithLifecycle()
    val liveCount = remember(currentPageUrl, liveVaultVersion) {
        context.components.mangaTranslator.countLiveTranslatedForUrl(currentPageUrl)
    }
    val storyStats = remember(activeSeriesKey, storyMemoryVersion) {
        context.components.mangaTranslator.activeStoryStats()
    }
    var expandLog by remember { mutableStateOf(false) }
    var editingCustomPrompt by remember { mutableStateOf(false) }

    BrowserDialog(
        title = stringResource(R.string.manga_quick_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.action_done),
        onConfirm = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Live PC RTX 5060 GPU Connection Card
            val pcReady = pcState as? PcAiConnectionState.Ready
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (pcReady != null) Color(0x1F22C55E) else colors.surface,
                    )
                    .border(
                        width = 1.dp,
                        color = if (pcReady != null) Color(0x6622C55E) else colors.hairline.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(
                                when (pcState) {
                                    is PcAiConnectionState.Ready -> Color(0xFF22C55E)
                                    is PcAiConnectionState.Checking -> Color(0xFFF59E0B)
                                    is PcAiConnectionState.Offline -> colors.textFaint
                                },
                            ),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when (val st = pcState) {
                                is PcAiConnectionState.Ready -> stringResource(R.string.manga_pc_ready_title, st.gpuName, st.latencyMs)
                                is PcAiConnectionState.Checking -> stringResource(R.string.manga_pc_checking)
                                is PcAiConnectionState.Offline -> stringResource(R.string.manga_pc_offline_title)
                            },
                            style = BrowserTheme.type.label,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                pcReady?.switching == true -> "Đang đổi model PC (${pcReady.targetProfile.uppercase()})…"
                                pcReady != null -> {
                                    val modelShort = PcAiDiscoveryManager.formatShortModelLabel(pcReady.modelName)
                                    val eye = if (pcReady.supportsVision) " 👁" else ""
                                    "$modelShort$eye"
                                }
                                else -> stringResource(R.string.manga_pc_offline_hint)
                            },
                            style = BrowserTheme.type.meta,
                            color = if (pcReady?.switching == true) Color(0xFFF59E0B) else colors.textMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (pcReady != null && pcReady.availableProfiles.isNotEmpty()) {
                            val viLabel = pcReady.availableProfiles["vi"]?.let(PcAiDiscoveryManager::formatShortModelLabel) ?: "—"
                            val enLabel = pcReady.availableProfiles["en"]?.let(PcAiDiscoveryManager::formatShortModelLabel) ?: "—"
                            Text(
                                text = "VI: $viLabel · EN: $enLabel",
                                style = BrowserTheme.type.meta,
                                color = colors.textFaint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.background)
                            .tactilePress(scaleDown = 0.92f, hapticOnClick = false) {
                                Haptics.tick(context)
                                scope.launch { context.components.pcAiDiscovery.probeNow(silent = false) }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            stringResource(R.string.manga_pc_rescan),
                            style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.manga_prefer_pc),
                        style = BrowserTheme.type.meta,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Toggle(
                        checked = settings.mangaPreferPcWhenOnline,
                        onCheckedChange = { on -> scope.launch { settingsRepo.setMangaPreferPcWhenOnline(on) } },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "PC Vision AI (nhìn tranh & sửa OCR)",
                        style = BrowserTheme.type.meta,
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Toggle(
                        checked = settings.mangaVisionContext,
                        onCheckedChange = { on -> scope.launch { settingsRepo.setMangaVisionContext(on) } },
                    )
                }
            }

            // 2. On-Device AI RAM Card + 1-Tap Unload
            val aiRunning = serverState != LocalLlamaServerManager.ServerRunState.Stopped
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (aiRunning) Color(0x1FEF4444) else colors.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (aiRunning) Color(0xFFEF4444) else colors.textFaint),
                )
                Text(
                    text = when (serverState) {
                        LocalLlamaServerManager.ServerRunState.Running -> stringResource(R.string.manga_ai_state_running)
                        LocalLlamaServerManager.ServerRunState.Starting -> stringResource(R.string.manga_ai_state_starting)
                        LocalLlamaServerManager.ServerRunState.Stopped -> stringResource(R.string.manga_ai_state_stopped)
                    },
                    style = BrowserTheme.type.label,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (aiRunning) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFFEF4444))
                            .tactilePress(scaleDown = 0.92f, hapticOnClick = false) {
                                Haptics.click(context)
                                scope.launch {
                                    settingsRepo.setMangaTranslateEnabled(false)
                                    context.components.mangaTranslator.unloadAiNow()
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            stringResource(R.string.manga_quick_unload_btn),
                            style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // 3. Target Language Pills (Vietnamese | English | Romaji ⚡)
            Text(stringResource(R.string.setting_manga_target_lang), style = BrowserTheme.type.label, color = colors.text)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MangaTargetLang.entries.forEach { lang ->
                    QuickChip(
                        label = stringResource(lang.labelRes),
                        selected = settings.mangaTargetLang == lang,
                        modifier = Modifier.weight(1f),
                    ) {
                        Haptics.tick(context)
                        scope.launch { settingsRepo.setMangaTargetLang(lang) }
                    }
                }
            }

            // 4. Engine Mode Pills (Auto | PC GPU | On-Device | Gemini)
            Text(stringResource(R.string.setting_manga_engine_mode), style = BrowserTheme.type.label, color = colors.text)
            val engineOptions = listOf(
                MangaEngineMode.Auto,
                MangaEngineMode.PcLocal,
                MangaEngineMode.OnDevice,
                MangaEngineMode.Gemini,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                engineOptions.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { mode ->
                            val label = when (mode) {
                                MangaEngineMode.OnDevice -> "AI trên máy"
                                else -> stringResource(mode.labelRes)
                            }
                            QuickChip(
                                label = label,
                                selected = settings.mangaEngineMode == mode,
                                modifier = Modifier.weight(1f),
                            ) {
                                Haptics.tick(context)
                                scope.launch { settingsRepo.setMangaEngineMode(mode) }
                            }
                        }
                    }
                }
            }

            // 5. Pronoun chips (VI only, smooth expand/collapse animation)
            AnimatedVisibility(
                visible = settings.mangaTargetLang == MangaTargetLang.Vietnamese,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.setting_manga_pronoun_style), style = BrowserTheme.type.label, color = colors.text)
                    val shortLabels = mapOf(
                        MangaPronounStyle.Auto to "Auto",
                        MangaPronounStyle.EmAnh to "Em / Anh",
                        MangaPronounStyle.EmSensei to "Em / Sensei",
                        MangaPronounStyle.ToCau to "Tớ / Cậu",
                        MangaPronounStyle.ToiCau to "Tôi / Cậu",
                    )
                    val pronounRows = listOf(
                        listOf(MangaPronounStyle.Auto, MangaPronounStyle.EmAnh, MangaPronounStyle.ToCau),
                        listOf(MangaPronounStyle.EmSensei, MangaPronounStyle.ToiCau),
                    )
                    pronounRows.forEach { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowItems.forEach { st ->
                                QuickChip(
                                    label = shortLabels[st] ?: st.name,
                                    selected = settings.mangaPronounStyle == st,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Haptics.tick(context)
                                    scope.launch { settingsRepo.setMangaPronounStyle(st) }
                                }
                            }
                        }
                    }
                }
            }

            // 6. Custom Prompt + Toggles & Persistent Series Story Memory
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .tactilePress(scaleDown = 0.97f, hapticOnClick = false) {
                        Haptics.tick(context)
                        editingCustomPrompt = true
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.setting_manga_custom_prompt),
                        style = BrowserTheme.type.label,
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = settings.mangaCustomPrompt.ifBlank {
                            stringResource(R.string.setting_manga_custom_prompt_empty)
                        },
                        style = BrowserTheme.type.meta,
                        color = if (settings.mangaCustomPrompt.isNotBlank()) colors.accent else colors.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.background)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (settings.mangaCustomPrompt.isNotBlank()) R.string.manga_prompt_edit
                            else R.string.manga_prompt_add,
                        ),
                        style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Nhớ ngữ cảnh bộ truyện",
                        style = BrowserTheme.type.label,
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Toggle(
                        checked = settings.mangaCrossPageContext,
                        onCheckedChange = { on -> scope.launch { settingsRepo.setMangaCrossPageContext(on) } },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (storyStats.pageCount > 0 || storyStats.glossaryCount > 0) {
                            "${storyStats.pageCount} trang · ${storyStats.glossaryCount} nhân vật"
                        } else {
                            "Chưa lưu ngữ cảnh bộ này"
                        },
                        style = BrowserTheme.type.meta,
                        color = colors.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (storyStats.pageCount > 0 || storyStats.glossaryCount > 0 || storyStats.lastLineCount > 0) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.background)
                                .tactilePress(scaleDown = 0.92f, hapticOnClick = false) {
                                    Haptics.tick(context)
                                    context.components.mangaTranslator.clearStoryMemory()
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                "Xoá nhớ",
                                style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accent,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.setting_manga_no_bubble),
                    style = BrowserTheme.type.meta,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Toggle(
                    checked = settings.mangaTranslateNoBubble,
                    onCheckedChange = { scope.launch { settingsRepo.setMangaTranslateNoBubble(it) } },
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.setting_manga_pretranslate),
                    style = BrowserTheme.type.meta,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Toggle(
                    checked = settings.mangaPretranslateNext,
                    onCheckedChange = { scope.launch { settingsRepo.setMangaPretranslateNext(it) } },
                )
            }

            if (showBatchAction && onStartBatch != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (liveCount > 0) Color(0x2622C55E) else colors.accent.copy(alpha = 0.14f))
                        .border(
                            width = if (liveCount > 0) 1.dp else 0.dp,
                            color = if (liveCount > 0) Color(0x6622C55E) else Color.Transparent,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .tactilePress(scaleDown = 0.96f, hapticOnClick = false) {
                            Haptics.click(context)
                            onDismiss()
                            onStartBatch()
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(
                        BrowserIcons.Download,
                        contentDescription = null,
                        tint = if (liveCount > 0) Color(0xFF22C55E) else colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    if (liveCount > 0) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.manga_quick_save_live_title, liveCount),
                                style = BrowserTheme.type.label,
                                color = Color(0xFF22C55E),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(R.string.manga_quick_save_live_hint),
                                style = BrowserTheme.type.meta,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            stringResource(R.string.menu_manga_batch_translate),
                            style = BrowserTheme.type.label,
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 7. Recent Translation Log (shows EXACT engine, timing breakdown & any PC fallback!)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Lịch sử dịch (${translationLog.size})",
                        style = BrowserTheme.type.label,
                        color = colors.text,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (translationLog.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (translationLog.size > 6) {
                                Text(
                                    if (expandLog) "Thu gọn" else "Xem hết",
                                    style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accent,
                                    modifier = Modifier.tactilePress(scaleDown = 0.92f, hapticOnClick = false) {
                                        Haptics.tick(context)
                                        expandLog = !expandLog
                                    },
                                )
                            }
                            Text(
                                "Xoá",
                                style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textMuted,
                                modifier = Modifier.tactilePress(scaleDown = 0.92f, hapticOnClick = false) {
                                    Haptics.tick(context)
                                    context.components.mangaTranslator.clearTranslationLog()
                                },
                            )
                        }
                    }
                }
                if (translationLog.isEmpty()) {
                    Text(
                        "Chưa có lượt dịch nào trong phiên này.",
                        style = BrowserTheme.type.meta,
                        color = colors.textMuted,
                    )
                } else {
                    val shown = if (expandLog) translationLog else translationLog.take(6)
                    shown.forEach { entry ->
                        val badgeColor = when {
                            entry.engine.startsWith("PC") -> Color(0xFF22C55E)
                            entry.engine.contains("Romaji", true) -> Color(0xFFF59E0B)
                            entry.engine.equals("Cache", true) -> colors.textFaint
                            else -> colors.accent
                        }
                        val fmtTime: (Long) -> String = { ms ->
                            if (ms >= 1000L) String.format(java.util.Locale.US, "%.1fs", ms / 1000f) else "${ms}ms"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.background.copy(alpha = 0.7f))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(badgeColor.copy(alpha = 0.18f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        entry.engine.replace(" Uncensored", ""),
                                        style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                                        color = badgeColor,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                Text(
                                    if (entry.isPrefetch) "${entry.pageLabel} · trước" else entry.pageLabel,
                                    style = BrowserTheme.type.meta,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    fmtTime(entry.totalMs),
                                    style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.text,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            if (entry.clusterCount > 0) {
                                Text(
                                    "${entry.clusterCount} khung · OCR ${fmtTime(entry.ocrMs)} · AI ${fmtTime(entry.translateMs)} · Vẽ ${fmtTime(entry.renderMs)}",
                                    style = BrowserTheme.type.meta,
                                    color = colors.textFaint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            entry.fallbackNote?.let { note ->
                                Text(
                                    "⚠ $note",
                                    style = BrowserTheme.type.meta,
                                    color = Color(0xFFF59E0B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (editingCustomPrompt) {
        MangaCustomPromptDialog(
            initialPrompt = settings.mangaCustomPrompt,
            onDismiss = { editingCustomPrompt = false },
            onSave = { nextPrompt ->
                scope.launch { settingsRepo.setMangaCustomPrompt(nextPrompt) }
                editingCustomPrompt = false
            },
        )
    }
}

@Composable
internal fun MangaCustomPromptDialog(
    initialPrompt: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    var draft by remember(initialPrompt) { mutableStateOf(initialPrompt) }
    BrowserDialog(
        title = stringResource(R.string.setting_manga_custom_prompt),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = {
            Haptics.click(context)
            onSave(draft.trim())
        },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.setting_manga_custom_prompt_hint),
                style = BrowserTheme.type.meta,
                color = colors.textMuted,
            )
            var promptFocused by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .border(
                        width = if (promptFocused) 1.5.dp else 0.75.dp,
                        color = if (promptFocused) colors.accent else colors.hairline.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 800) draft = it },
                    textStyle = BrowserTheme.type.body.copy(color = colors.text),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { promptFocused = it.isFocused },
                    decorationBox = { inner ->
                        if (draft.isEmpty()) {
                            Text(
                                stringResource(R.string.manga_custom_prompt_placeholder),
                                style = BrowserTheme.type.meta,
                                color = colors.textFaint,
                            )
                        }
                        inner()
                    },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${draft.length}/800",
                    style = BrowserTheme.type.meta,
                    color = colors.textFaint,
                )
                if (draft.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surface)
                            .tactilePress(scaleDown = 0.92f, hapticOnClick = false) {
                                Haptics.tick(context)
                                draft = ""
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            stringResource(R.string.manga_custom_prompt_clear),
                            style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMuted,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Box(
        modifier = modifier
            .liquidGlass(
                shape = CircleShape,
                elevated = false,
                accentTint = if (selected) colors.accent else null,
                variant = if (selected) GlassVariant.Prominent else GlassVariant.Regular,
                surfaceAlpha = if (colors.isLight) 0.86f else 0.72f,
                useBackdropBlur = false,
            )
            .tactilePress(scaleDown = 0.94f, hapticOnClick = false, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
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
