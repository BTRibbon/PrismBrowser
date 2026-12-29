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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.core.importexport.ImportedTabGroup
import app.simplifymy.browser.core.importexport.TabImportParser
import app.simplifymy.browser.feature.tabgroups.TabGroupsViewModel
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Checkbox
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.Screen
import app.simplifymy.browser.ui.component.touchThroughBarrier
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun ImportTabsScreen(
    groupsViewModel: TabGroupsViewModel,
    initialPayload: String? = null,
    onConsumeInitialPayload: () -> Unit = {},
    onImported: (groupCount: Int, tabCount: Int) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val scope = rememberCoroutineScope()

    var rawText by remember { mutableStateOf("") }
    var parsedGroups by remember { mutableStateOf<List<ImportedTabGroup>>(emptyList()) }
    var selectedIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }

    fun applyParsed(text: String, sourceLabel: String? = null) {
        rawText = text
        val groups = TabImportParser.parse(text)
        parsedGroups = groups
        selectedIndices = groups.indices.toSet()
        statusMessage = if (groups.isEmpty()) {
            "No valid http(s) links found. Try a Chrome/Edge HTML export, JSON, or URL list."
        } else {
            val total = groups.sumOf { it.tabs.size }
            buildString {
                if (sourceLabel != null) append(sourceLabel).append(": ")
                append("Found ${groups.size} group(s), $total tab(s)")
            }
        }
    }

    LaunchedEffect(initialPayload) {
        if (!initialPayload.isNullOrBlank()) {
            applyParsed(initialPayload, "Shared")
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
                applyParsed(text, "File loaded")
            } else {
                statusMessage = "Couldn't read selected file"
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
            statusMessage = if (ok) "Exported all Tab Groups to JSON" else "Export failed"
        }
    }

    Screen(
        modifier = Modifier
            .fillMaxSize()
            .touchThroughBarrier()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(BrowserIcons.Back, "Back", onBack)
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text("Import & Migrate", style = BrowserTheme.type.title, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Chrome & Edge Tab Groups → PrismBrowser", style = BrowserTheme.type.meta, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = Space.screen),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Action buttons row (max 3 pills!)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ImportActionPill(
                        icon = BrowserIcons.Import,
                        label = "Pick File",
                        primary = true,
                        modifier = Modifier.weight(1f),
                        onClick = { openFile.launch(arrayOf("text/html", "application/json", "text/plain", "*/*")) },
                    )
                    ImportActionPill(
                        icon = BrowserIcons.Copy,
                        label = "Paste",
                        primary = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            if (clip.isNotBlank()) {
                                Haptics.tick(context)
                                applyParsed(clip, "Clipboard")
                            } else {
                                statusMessage = "Clipboard is empty"
                            }
                        },
                    )
                    ImportActionPill(
                        icon = BrowserIcons.Share,
                        label = "Export",
                        primary = false,
                        modifier = Modifier.weight(1f),
                        onClick = { saveExport.launch("prism-tabgroups-${LocalDate.now()}.json") },
                    )
                }
            }

            // Paste multiline text area
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, RoundedCornerShape(14.dp))
                        .padding(12.dp),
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
                                        "Paste URLs (one per line), Chrome/Edge Bookmarks HTML, or prism_import.json…",
                                        style = BrowserTheme.type.meta,
                                        color = colors.textFaint,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Box(
                            modifier = Modifier
                                .clip(Radius.pill)
                                .background(colors.surfaceAlt)
                                .border(1.dp, colors.hairline, Radius.pill)
                                .clickable { applyParsed(rawText) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text("Parse Links", style = BrowserTheme.type.meta, color = colors.accent, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            statusMessage?.let { msg ->
                item {
                    Text(
                        msg,
                        style = BrowserTheme.type.meta,
                        color = if (parsedGroups.isEmpty()) colors.danger else colors.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceAlt)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // Discovered groups preview & selection
            if (parsedGroups.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "GROUPS TO IMPORT (${selectedIndices.size}/${parsedGroups.size})",
                            style = BrowserTheme.type.section,
                            color = colors.textMuted,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (selectedIndices.size == parsedGroups.size) "None" else "All",
                            style = BrowserTheme.type.meta,
                            color = colors.accent,
                            modifier = Modifier.clickable {
                                selectedIndices = if (selectedIndices.size == parsedGroups.size) emptySet() else parsedGroups.indices.toSet()
                            },
                        )
                    }
                }
                itemsIndexed(parsedGroups) { index, group ->
                    val checked = index in selectedIndices
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (checked) colors.accent.copy(alpha = 0.12f) else colors.surface)
                            .border(1.dp, if (checked) colors.accent.copy(alpha = 0.45f) else colors.hairline, RoundedCornerShape(12.dp))
                            .clickable {
                                selectedIndices = if (checked) selectedIndices - index else selectedIndices + index
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(BrowserIcons.Folder, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                        Column(Modifier.weight(1f)) {
                            Text(group.name, style = BrowserTheme.type.label, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${group.tabs.size} tabs · " + group.tabs.take(2).joinToString(", ") { it.title },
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

            // Collapsible migration guide
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { showGuide = !showGuide },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("How to export from Chrome & Edge Android", style = BrowserTheme.type.label, color = colors.text, modifier = Modifier.weight(1f))
                        Text(if (showGuide) "Hide" else "Show", style = BrowserTheme.type.meta, color = colors.accent)
                    }
                    if (showGuide) {
                        Text(
                            "1. Best (keeps all folders): Sync Chrome/Edge Android to your PC. In Chrome/Edge Desktop, right-click each Tab Group → Save group to bookmarks (or open Bookmarks Manager → Export Bookmarks HTML). Transfer the .html file here and tap Pick File.\n\n" +
                                "2. Fastest (Share Sheet): In Chrome or Edge Android, select tabs → Share → choose PrismBrowser. They auto-load right here!\n\n" +
                                "3. Power User (Zero-Root ADB Script): On PC run:\npython tools/migrate_tabs_adb.py --both --push\nThen tap Pick File → Download/prism_import.json.",
                            style = BrowserTheme.type.meta,
                            color = colors.textMuted,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }

        // Bottom Import CTA
        if (parsedGroups.isNotEmpty()) {
            val chosenGroups = selectedIndices.sorted().mapNotNull { parsedGroups.getOrNull(it) }
            val chosenTabs = chosenGroups.sumOf { it.tabs.size }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.background)
                    .padding(horizontal = Space.screen, vertical = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Radius.pill)
                        .background(if (chosenTabs > 0) colors.accent else colors.surfaceAlt)
                        .clickable(enabled = chosenTabs > 0) {
                            Haptics.success(context)
                            groupsViewModel.importParsedGroups(chosenGroups) { gCount, tCount ->
                                onImported(gCount, tCount)
                            }
                        }
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (chosenTabs == 0) "Select groups to import" else "Import ${chosenGroups.size} Group(s) · $chosenTabs Tab(s)",
                        style = BrowserTheme.type.label,
                        color = if (chosenTabs > 0) colors.onAccent else colors.textFaint,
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
private fun ImportActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Row(
        modifier = modifier
            .clip(Radius.pill)
            .background(if (primary) colors.accent else colors.surfaceAlt)
            .border(1.dp, if (primary) colors.accent else colors.hairline, Radius.pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = label, tint = if (primary) colors.onAccent else colors.text, modifier = Modifier.size(15.dp))
        Text(
            label,
            style = BrowserTheme.type.meta,
            color = if (primary) colors.onAccent else colors.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
