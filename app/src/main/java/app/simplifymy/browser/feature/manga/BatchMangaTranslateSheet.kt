package app.simplifymy.browser.feature.manga

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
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
import app.simplifymy.browser.core.manga.MangaTranslatorController
import app.simplifymy.browser.core.previews.PreviewHydrator
import app.simplifymy.browser.ui.component.BrowserDialog
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import java.util.Locale

@Composable
fun BatchMangaTranslateSheet(
    chapterInfo: MangaTranslatorController.ChapterInspectInfo,
    groups: List<TabGroupSummary>,
    onStart: (fromPage: Int, toPage: Int, existingGroupId: String?, newGroupName: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val detectedTotal = chapterInfo.totalPages
    val defaultTo = when {
        detectedTotal > 0 -> detectedTotal
        else -> (chapterInfo.currentPage + 4).coerceAtLeast(chapterInfo.currentPage)
    }

    var fromText by remember(chapterInfo) { mutableStateOf("1") }
    var toText by remember(chapterInfo) { mutableStateOf(defaultTo.toString()) }
    var selectedGroupId by remember(groups) { mutableStateOf(groups.firstOrNull()?.group?.id) }
    var creatingNewGroup by remember(groups) { mutableStateOf(groups.isEmpty()) }
    var newGroupName by remember { mutableStateOf("") }

    val fromVal = fromText.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val toVal = toText.toIntOrNull()?.coerceAtLeast(fromVal) ?: fromVal
    val count = (toVal - fromVal + 1).coerceAtLeast(1)
    val isVi = Locale.getDefault().language == "vi"
    val etaText = PreviewHydrator.formatEta(count * 16_000L, isVi)

    val canStart = if (creatingNewGroup) newGroupName.trim().isNotEmpty() else selectedGroupId != null

    BrowserDialog(
        title = stringResource(R.string.manga_batch_sheet_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.manga_batch_start_btn),
        onConfirm = {
            if (canStart) {
                Haptics.click(context)
                onStart(
                    fromVal,
                    toVal,
                    if (creatingNewGroup) null else selectedGroupId,
                    if (creatingNewGroup) newGroupName.trim() else null,
                )
            }
        },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = chapterInfo.title.ifBlank { chapterInfo.pageUrl },
                style = BrowserTheme.type.meta,
                color = colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (detectedTotal > 0) {
                    stringResource(R.string.manga_batch_detected_pages, detectedTotal, chapterInfo.currentPage)
                } else {
                    stringResource(R.string.manga_batch_current_page_only, chapterInfo.currentPage)
                },
                style = BrowserTheme.type.meta,
                color = colors.accent,
            )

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
                OutlinedTextField(
                    value = fromText,
                    onValueChange = { s -> fromText = s.filter { it.isDigit() }.take(4) },
                    label = { Text(stringResource(R.string.manga_batch_from), maxLines = 1, softWrap = false) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = toText,
                    onValueChange = { s -> toText = s.filter { it.isDigit() }.take(4) },
                    label = { Text(stringResource(R.string.manga_batch_to), maxLines = 1, softWrap = false) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = stringResource(R.string.manga_batch_eta_preview, count, etaText),
                style = BrowserTheme.type.meta,
                color = colors.textMuted,
            )

            Text(
                text = stringResource(R.string.manga_batch_target_group),
                style = BrowserTheme.type.label,
                color = colors.text,
            )

            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(groups, key = { it.group.id }) { summary ->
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
                            .tactilePress(scaleDown = 0.96f) {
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
                item(key = "new_group_toggle") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (creatingNewGroup) colors.accent.copy(alpha = 0.16f) else colors.surface)
                            .tactilePress(scaleDown = 0.96f) { creatingNewGroup = true }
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
            }

            if (creatingNewGroup) {
                OutlinedTextField(
                    value = newGroupName,
                    onValueChange = { newGroupName = it },
                    label = { Text(stringResource(R.string.manga_batch_new_group_hint), maxLines = 1, softWrap = false) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun RangeChip(label: String, onClick: () -> Unit) {
    val colors = BrowserTheme.colors
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.surface)
            .tactilePress(scaleDown = 0.92f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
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
