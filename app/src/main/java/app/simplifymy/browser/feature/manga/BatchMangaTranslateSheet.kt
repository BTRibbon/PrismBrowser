package app.simplifymy.browser.feature.manga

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.core.database.TabGroupSummary
import app.simplifymy.browser.core.manga.BatchSaveMode
import app.simplifymy.browser.core.manga.LiveVaultPage
import app.simplifymy.browser.core.manga.MangaTranslatorController
import app.simplifymy.browser.core.previews.PreviewHydrator
import app.simplifymy.browser.core.settings.MangaTargetLang
import app.simplifymy.browser.ui.component.BrowserDialog
import app.simplifymy.browser.ui.component.GlassVariant
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.InputField
import app.simplifymy.browser.ui.component.Toggle
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import java.util.Locale

@Composable
fun BatchMangaTranslateSheet(
    chapterInfo: MangaTranslatorController.ChapterInspectInfo,
    groups: List<TabGroupSummary>,
    initialTargetLang: MangaTargetLang = MangaTargetLang.Vietnamese,
    liveTranslatedPages: Map<Int, LiveVaultPage> = emptyMap(),
    sourceGroupId: String? = null,
    sourceSavedTabId: String? = null,
    activeBatchRunning: Boolean = false,
    queuedCount: Int = 0,
    onStart: (
        fromPage: Int,
        toPage: Int,
        existingGroupId: String?,
        newGroupName: String?,
        targetLangs: List<MangaTargetLang>,
        saveMode: BatchSaveMode,
        placeNextToSource: Boolean,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val detectedTotal = chapterInfo.totalPages
    val defaultTo = when {
        detectedTotal > 0 -> detectedTotal
        else -> (chapterInfo.currentPage + 4).coerceAtLeast(chapterInfo.currentPage)
    }

    val cachedCount = liveTranslatedPages.size
    val isFullDone = detectedTotal > 0 && cachedCount >= detectedTotal
    val hasPartial = cachedCount > 0 && !isFullDone

    var saveMode by remember(cachedCount, isFullDone) {
        mutableStateOf(
            when {
                isFullDone -> BatchSaveMode.SAVE_ONLY_TRANSLATED
                hasPartial -> BatchSaveMode.SAVE_AND_CONTINUE
                else -> BatchSaveMode.NORMAL
            },
        )
    }
    var fromText by remember(chapterInfo) { mutableStateOf("1") }
    var toText by remember(chapterInfo) { mutableStateOf(defaultTo.toString()) }
    var selectedLang by remember(initialTargetLang) { mutableStateOf(initialTargetLang) }
    var includeRomaji by remember { mutableStateOf(false) }
    var selectedGroupId by remember(groups, sourceGroupId) {
        mutableStateOf(
            sourceGroupId?.takeIf { gid -> groups.any { it.group.id == gid } }
                ?: groups.firstOrNull()?.group?.id,
        )
    }
    var creatingNewGroup by remember(groups) { mutableStateOf(groups.isEmpty()) }
    var newGroupName by remember { mutableStateOf("") }
    var placeNextToSource by remember(sourceGroupId, sourceSavedTabId, selectedGroupId) {
        mutableStateOf(
            !sourceSavedTabId.isNullOrBlank() || (sourceGroupId != null && selectedGroupId == sourceGroupId),
        )
    }

    val targetLangs = remember(selectedLang, includeRomaji) {
        if (selectedLang != MangaTargetLang.Romaji && includeRomaji) {
            listOf(selectedLang, MangaTargetLang.Romaji)
        } else {
            listOf(selectedLang)
        }
    }

    val isSaveOnly = cachedCount > 0 && saveMode == BatchSaveMode.SAVE_ONLY_TRANSLATED
    val fromVal = fromText.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val toVal = toText.toIntOrNull()?.coerceAtLeast(fromVal) ?: fromVal
    val count = (toVal - fromVal + 1).coerceAtLeast(1)
    val alreadyInRange = remember(liveTranslatedPages, fromVal, toVal, targetLangs) {
        (fromVal..toVal).count { pn ->
            val vp = liveTranslatedPages[pn] ?: return@count false
            targetLangs.all { l -> vp.layerFiles.containsKey(l.code) }
        }
    }
    val remainingToTranslate = (count - alreadyInRange).coerceAtLeast(0)
    val isVi = Locale.getDefault().language == "vi"
    val perPageMs = if (selectedLang == MangaTargetLang.Romaji) 2_500L else if (includeRomaji) 17_000L else 16_000L
    val etaText = PreviewHydrator.formatEta(remainingToTranslate * perPageMs, isVi)

    val canStart = if (creatingNewGroup) newGroupName.trim().isNotEmpty() else selectedGroupId != null
    val confirmText = when {
        isSaveOnly && isFullDone -> stringResource(R.string.manga_batch_save_all_btn, cachedCount)
        isSaveOnly -> stringResource(R.string.manga_batch_save_partial_btn, cachedCount)
        activeBatchRunning -> stringResource(R.string.manga_batch_enqueue_btn)
        hasPartial -> stringResource(R.string.manga_batch_save_and_continue_btn)
        else -> stringResource(R.string.manga_batch_start_btn)
    }

    BrowserDialog(
        title = stringResource(R.string.manga_batch_sheet_title),
        onDismiss = onDismiss,
        confirmLabel = confirmText,
        onConfirm = {
            if (canStart) {
                Haptics.click(context)
                onStart(
                    fromVal,
                    toVal,
                    if (creatingNewGroup) null else selectedGroupId,
                    if (creatingNewGroup) newGroupName.trim() else null,
                    targetLangs,
                    saveMode,
                    !creatingNewGroup && placeNextToSource,
                )
            }
        },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = chapterInfo.title.ifBlank { chapterInfo.pageUrl },
                style = BrowserTheme.type.meta,
                color = colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (activeBatchRunning && !isSaveOnly) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accent.copy(alpha = 0.14f))
                        .border(1.dp, colors.accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = if (queuedCount > 0) {
                            stringResource(R.string.manga_batch_queue_banner_multi, queuedCount)
                        } else {
                            stringResource(R.string.manga_batch_queue_banner)
                        },
                        style = BrowserTheme.type.meta,
                        color = colors.accent,
                    )
                }
            }

            // Live-translated vault status & mode switcher
            if (cachedCount > 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x1F22C55E))
                        .border(1.dp, Color(0x6622C55E), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (isFullDone) {
                            stringResource(R.string.manga_batch_live_full_banner, cachedCount, detectedTotal)
                        } else if (detectedTotal > 0) {
                            stringResource(R.string.manga_batch_live_partial_banner, cachedCount, detectedTotal)
                        } else {
                            stringResource(R.string.manga_batch_live_partial_unknown, cachedCount)
                        },
                        style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFF22C55E),
                    )
                    if (hasPartial) {
                        SaveModeRow(
                            label = stringResource(R.string.manga_batch_mode_save_continue),
                            selected = saveMode == BatchSaveMode.SAVE_AND_CONTINUE,
                            onClick = {
                                Haptics.tick(context)
                                saveMode = BatchSaveMode.SAVE_AND_CONTINUE
                            },
                        )
                        SaveModeRow(
                            label = stringResource(R.string.manga_batch_mode_save_only, cachedCount),
                            selected = saveMode == BatchSaveMode.SAVE_ONLY_TRANSLATED,
                            onClick = {
                                Haptics.tick(context)
                                saveMode = BatchSaveMode.SAVE_ONLY_TRANSLATED
                            },
                        )
                    }
                }
            } else {
                Text(
                    text = if (detectedTotal > 0) {
                        stringResource(R.string.manga_batch_detected_pages, detectedTotal, chapterInfo.currentPage)
                    } else {
                        stringResource(R.string.manga_batch_current_page_only, chapterInfo.currentPage)
                    },
                    style = BrowserTheme.type.meta,
                    color = colors.accent,
                )
            }

            // Hide redundant language/range controls when doing instant "Save only already-translated"
            if (!isSaveOnly) {
                // Language selector + optional simultaneous Romaji layer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MangaTargetLang.entries.forEach { lang ->
                        val chosen = selectedLang == lang
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .liquidGlass(
                                    shape = CircleShape,
                                    elevated = false,
                                    accentTint = if (chosen) colors.accent else null,
                                    variant = if (chosen) GlassVariant.Prominent else GlassVariant.Regular,
                                    useBackdropBlur = false,
                                )
                                .tactilePress(scaleDown = 0.94f, hapticOnClick = false) {
                                    Haptics.tick(context)
                                    selectedLang = lang
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(lang.labelRes),
                                style = BrowserTheme.type.meta.copy(fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium),
                                color = if (chosen) colors.onAccent else colors.text,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (selectedLang != MangaTargetLang.Romaji) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.manga_include_romaji_label),
                            style = BrowserTheme.type.meta,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Toggle(
                            checked = includeRomaji,
                            onCheckedChange = { includeRomaji = it },
                        )
                    }
                }

                // Quick range presets
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (detectedTotal > 0) {
                        RangeChip(stringResource(R.string.manga_batch_all)) {
                            fromText = "1"
                            toText = detectedTotal.toString()
                        }
                        RangeChip(stringResource(R.string.manga_batch_from_here)) {
                            fromText = chapterInfo.currentPage.toString()
                            toText = detectedTotal.toString()
                        }
                    }
                    RangeChip("+10") {
                        fromText = chapterInfo.currentPage.toString()
                        val rawTo = chapterInfo.currentPage + 9
                        toText = (if (detectedTotal > 0) rawTo.coerceAtMost(detectedTotal) else rawTo).toString()
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.manga_batch_from), style = BrowserTheme.type.meta, color = colors.textMuted, maxLines = 1, softWrap = false)
                        InputField(
                            value = fromText,
                            onValueChange = { s -> fromText = s.filter { it.isDigit() }.take(4) },
                            placeholder = "1",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.manga_batch_to), style = BrowserTheme.type.meta, color = colors.textMuted, maxLines = 1, softWrap = false)
                        InputField(
                            value = toText,
                            onValueChange = { s -> toText = s.filter { it.isDigit() }.take(4) },
                            placeholder = defaultTo.toString(),
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Text(
                    text = if (alreadyInRange > 0) {
                        stringResource(R.string.manga_batch_eta_reused, alreadyInRange, remainingToTranslate, etaText.ifEmpty { "0s" })
                    } else {
                        stringResource(R.string.manga_batch_eta_preview, count, etaText)
                    },
                    style = BrowserTheme.type.meta,
                    color = colors.textMuted,
                )
            }

            Text(
                text = stringResource(R.string.manga_batch_target_group),
                style = BrowserTheme.type.label,
                color = colors.text,
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                groups.forEach { summary ->
                    val chosen = !creatingNewGroup && selectedGroupId == summary.group.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (chosen) colors.accent.copy(alpha = 0.16f) else colors.surface)
                            .border(
                                width = if (chosen) 1.dp else 0.dp,
                                color = if (chosen) colors.accent else Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .tactilePress(scaleDown = 0.96f, hapticOnClick = false) {
                                Haptics.tick(context)
                                creatingNewGroup = false
                                selectedGroupId = summary.group.id
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.size(10.dp).clip(CircleShape).background(Color(summary.group.colorArgb)),
                        )
                        Text(
                            summary.group.name,
                            style = BrowserTheme.type.body,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            summary.tabCount.toString(),
                            style = BrowserTheme.type.meta,
                            color = colors.textMuted,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (creatingNewGroup) colors.accent.copy(alpha = 0.16f) else colors.surface)
                        .tactilePress(scaleDown = 0.96f, hapticOnClick = false) {
                            Haptics.tick(context)
                            creatingNewGroup = true
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.manga_batch_new_group),
                        style = BrowserTheme.type.body,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (creatingNewGroup) {
                InputField(
                    value = newGroupName,
                    onValueChange = { newGroupName = it },
                    placeholder = stringResource(R.string.manga_batch_new_group_hint),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (selectedGroupId != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surface)
                        .tactilePress(scaleDown = 0.98f, hapticOnClick = false) {
                            Haptics.tick(context)
                            placeNextToSource = !placeNextToSource
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.manga_batch_place_next_to_source),
                            style = BrowserTheme.type.label,
                            color = colors.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.manga_batch_place_next_to_source_hint),
                            style = BrowserTheme.type.meta,
                            color = colors.textMuted,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Toggle(
                        checked = placeNextToSource,
                        onCheckedChange = { placeNextToSource = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun SaveModeRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Color(0xFF22C55E).copy(alpha = 0.22f) else colors.background.copy(alpha = 0.65f))
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) Color(0xFF22C55E) else Color.Transparent,
                shape = RoundedCornerShape(9.dp),
            )
            .tactilePress(scaleDown = 0.97f, hapticOnClick = false, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(if (selected) Color(0xFF22C55E) else Color.Transparent)
                .border(1.5.dp, if (selected) Color(0xFF22C55E) else colors.textFaint, CircleShape),
        )
        Text(
            text = label,
            style = BrowserTheme.type.meta.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = colors.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun RangeChip(label: String, onClick: () -> Unit) {
    val colors = BrowserTheme.colors
    Box(
        modifier = Modifier
            .liquidGlass(shape = CircleShape, elevated = false, variant = GlassVariant.Regular, useBackdropBlur = false)
            .tactilePress(scaleDown = 0.92f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.Medium),
            color = colors.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
