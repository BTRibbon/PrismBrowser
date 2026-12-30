package app.simplifymy.browser.feature.tabgroups

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.core.database.TabGroupSummary
import app.simplifymy.browser.core.tabgroups.GROUP_PALETTE
import app.simplifymy.browser.core.tabgroups.UrlNormalizer
import app.simplifymy.browser.ui.component.BitmapImage
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Checkbox
import app.simplifymy.browser.ui.component.FeedbackCue
import app.simplifymy.browser.ui.component.GlassVariant
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.InputField
import app.simplifymy.browser.ui.component.LiquidGlassBottomSheet
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Motion
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.enterTween

/**
 * 1-tap Quick-Save sheet for adding the current webpage to MULTIPLE Tab Groups at once,
 * plus instant preview customization (`Pin View`, `Crop`, `Photo`) and inline `+ New Group`.
 */
@Composable
fun QuickSaveGroupSheet(
    url: String,
    title: String,
    previewBitmap: Bitmap?,
    groups: List<TabGroupSummary>,
    initialSelectedIds: Set<String>,
    onPinCurrentView: () -> Unit,
    onCropPreview: () -> Unit,
    onPickPhoto: () -> Unit,
    onCreateGroup: (name: String, colorArgb: Long, onCreated: (String) -> Unit) -> Unit,
    onSave: (selectedGroupIds: Set<String>, pinView: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    var selected by remember(initialSelectedIds) { mutableStateOf(initialSelectedIds) }
    var pinView by remember { mutableStateOf(false) }
    var creatingGroup by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }
    var newGroupColor by remember { mutableLongStateOf(GROUP_PALETTE.first()) }
    val domain = remember(url) { UrlNormalizer.domainOf(url) }

    LiquidGlassBottomSheet(onDismiss = onDismiss) { dismissSheet ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.screen, vertical = Space.base),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.quicksave_title),
                        style = BrowserTheme.type.title,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        title.ifBlank { domain },
                        style = BrowserTheme.type.meta,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconAction(BrowserIcons.Close, stringResource(R.string.action_close), dismissSheet, tint = colors.textMuted, glass = true)
            }

            // Live preview + 3 compact customization pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceAlt)
                    .border(1.dp, colors.hairline, RoundedCornerShape(14.dp))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(72.dp)
                        .aspectRatio(0.8f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.background)
                        .border(
                            width = if (pinView) 2.dp else 1.dp,
                            color = if (pinView) colors.accent else colors.hairline,
                            shape = RoundedCornerShape(8.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (previewBitmap != null && !previewBitmap.isRecycled) {
                        BitmapImage(previewBitmap, Modifier.fillMaxSize(), ContentScale.Crop)
                    } else {
                        Icon(BrowserIcons.Photo, contentDescription = null, tint = colors.textFaint, modifier = Modifier.size(22.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(if (pinView) R.string.quicksave_pinned_hint else R.string.quicksave_always_hint),
                        style = BrowserTheme.type.label,
                        color = if (pinView) colors.accent else colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompactPillAction(
                            icon = BrowserIcons.Pin,
                            label = stringResource(if (pinView) R.string.quicksave_pinned else R.string.quicksave_pin),
                            active = pinView,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                Haptics.tick(context)
                                pinView = !pinView
                                onPinCurrentView()
                            },
                        )
                        CompactPillAction(
                            icon = BrowserIcons.Crop,
                            label = stringResource(R.string.quicksave_crop),
                            active = false,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                Haptics.tick(context)
                                onCropPreview()
                            },
                        )
                        CompactPillAction(
                            icon = BrowserIcons.Photo,
                            label = stringResource(R.string.quicksave_photo),
                            active = false,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                Haptics.tick(context)
                                onPickPhoto()
                            },
                        )
                    }
                }
            }

            // Inline + New Group creator
            if (creatingGroup) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceAlt)
                        .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    InputField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        placeholder = stringResource(R.string.quicksave_group_name_hint),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(GROUP_PALETTE) { colorLong ->
                            val picked = newGroupColor == colorLong
                            val sz by animateDpAsState(if (picked) 28.dp else 24.dp, label = "qs_swatch")
                            Box(
                                Modifier
                                    .size(sz)
                                    .clip(CircleShape)
                                    .background(Color(colorLong))
                                    .border(2.dp, if (picked) colors.text else Color.Transparent, CircleShape)
                                    .tactilePress(scaleDown = 0.84f) {
                                        newGroupColor = colorLong
                                    },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        Box(
                            modifier = Modifier
                                .liquidGlass(shape = CircleShape, elevated = false, variant = GlassVariant.Regular, useBackdropBlur = false)
                                .tactilePress(scaleDown = 0.92f) {
                                    creatingGroup = false
                                    newGroupName = ""
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(stringResource(R.string.action_cancel), style = BrowserTheme.type.label, color = colors.textMuted, maxLines = 1, softWrap = false)
                        }
                        Box(
                            modifier = Modifier
                                .liquidGlass(
                                    shape = CircleShape,
                                    elevated = false,
                                    accentTint = colors.accent,
                                    variant = GlassVariant.Prominent,
                                    useBackdropBlur = false,
                                )
                                .tactilePress(scaleDown = 0.92f, cue = FeedbackCue.WARM_CLICK) {
                                    val clean = newGroupName.trim()
                                    if (clean.isNotEmpty()) {
                                        onCreateGroup(clean, newGroupColor) { createdId ->
                                            selected = selected + createdId
                                        }
                                        creatingGroup = false
                                        newGroupName = ""
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(stringResource(R.string.quicksave_create), style = BrowserTheme.type.label, color = colors.onAccent, maxLines = 1, softWrap = false)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceAlt)
                        .tactilePress(scaleDown = 0.97f) { creatingGroup = true }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(BrowserIcons.Plus, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.quicksave_new_group), style = BrowserTheme.type.label, color = colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Multi-select Tab Group checklist
            if (groups.isEmpty()) {
                Text(
                    stringResource(R.string.quicksave_empty_hint),
                    style = BrowserTheme.type.body,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(groups, key = { it.group.id }) { summary ->
                        val isChecked = summary.group.id in selected
                        val bg by animateColorAsState(
                            if (isChecked) colors.accent.copy(alpha = 0.14f) else colors.surfaceAlt,
                            enterTween(Motion.STATE),
                            label = "group_row_bg",
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .border(
                                    1.dp,
                                    if (isChecked) colors.accent.copy(alpha = 0.5f) else Color.Transparent,
                                    RoundedCornerShape(12.dp),
                                )
                                .tactilePress(scaleDown = 0.975f) {
                                    selected = if (isChecked) selected - summary.group.id else selected + summary.group.id
                                }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(Color(summary.group.colorArgb)))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    summary.group.name,
                                    style = BrowserTheme.type.body,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (summary.tabCount == 1) stringResource(R.string.tab_groups_count_one) else stringResource(R.string.tab_groups_count_many, summary.tabCount),
                                    style = BrowserTheme.type.meta,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                )
                            }
                            Checkbox(checked = isChecked)
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            // Primary Save button
            val saveLabel = when {
                selected.isEmpty() && initialSelectedIds.isNotEmpty() -> stringResource(R.string.quicksave_remove_all)
                selected.isEmpty() -> stringResource(R.string.quicksave_select_group)
                selected.size == 1 -> stringResource(R.string.quicksave_save_one)
                else -> stringResource(R.string.quicksave_save_many, selected.size)
            }
            val canSave = selected.isNotEmpty() || initialSelectedIds.isNotEmpty()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(
                        shape = CircleShape,
                        elevated = canSave,
                        accentTint = if (canSave) colors.accent else null,
                        variant = if (canSave) GlassVariant.Prominent else GlassVariant.Regular,
                        useBackdropBlur = false,
                    )
                    .tactilePress(
                        enabled = canSave,
                        scaleDown = 0.96f,
                        cue = FeedbackCue.GENTLE_CONFIRM,
                    ) {
                        onSave(selected, pinView)
                    }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    saveLabel,
                    style = BrowserTheme.type.label,
                    color = if (!canSave) colors.textFaint else colors.onAccent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CompactPillAction(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Row(
        modifier = modifier
            .liquidGlass(
                shape = CircleShape,
                elevated = false,
                accentTint = if (active) colors.accent else null,
                variant = if (active) GlassVariant.Prominent else GlassVariant.Regular,
                useBackdropBlur = false,
            )
            .tactilePress(scaleDown = 0.92f, hapticOnClick = false, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (active) colors.onAccent else colors.text,
            modifier = Modifier.size(13.dp),
        )
        Text(
            label,
            style = BrowserTheme.type.meta,
            color = if (active) colors.onAccent else colors.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
