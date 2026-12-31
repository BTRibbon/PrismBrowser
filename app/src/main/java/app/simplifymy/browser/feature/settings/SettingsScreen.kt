package app.simplifymy.browser.feature.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.simplifymy.browser.R
import app.simplifymy.browser.core.history.HistoryPeriod
import app.simplifymy.browser.core.manga.LocalLlamaServerManager
import app.simplifymy.browser.core.manga.ModelDownloadProgress
import app.simplifymy.browser.core.previews.PreviewRateLimitConfig
import app.simplifymy.browser.core.settings.BrowserSettings
import app.simplifymy.browser.core.settings.DefaultBrowser
import app.simplifymy.browser.core.settings.Language
import app.simplifymy.browser.core.settings.MangaEngineMode
import app.simplifymy.browser.core.settings.MangaGeminiModel
import app.simplifymy.browser.core.settings.MangaOnDeviceModel
import app.simplifymy.browser.core.settings.MangaPronounStyle
import app.simplifymy.browser.core.settings.MangaTargetLang
import app.simplifymy.browser.core.settings.SPEED_DIAL_COLUMNS
import app.simplifymy.browser.core.settings.SettingsRepository
import app.simplifymy.browser.core.settings.SpeedDialStyle
import app.simplifymy.browser.core.settings.TabStripPosition
import app.simplifymy.browser.core.settings.ToolbarPosition
import app.simplifymy.browser.core.sync.DriveSyncUiState
import app.simplifymy.browser.feature.library.HistoryPeriodSetting
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.component.AppIconSetting
import app.simplifymy.browser.ui.component.BindVerticalScrollFeedback
import app.simplifymy.browser.ui.component.BrowserDialog
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.DropdownSetting
import app.simplifymy.browser.ui.component.HeaderScreen
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.InputField
import app.simplifymy.browser.ui.component.LinkSetting
import app.simplifymy.browser.ui.component.PickerSetting
import app.simplifymy.browser.ui.component.SegmentedPicker
import app.simplifymy.browser.ui.component.SettingsSection
import app.simplifymy.browser.ui.component.Snackbar
import app.simplifymy.browser.ui.component.StepperSetting
import app.simplifymy.browser.ui.component.SwatchSetting
import app.simplifymy.browser.ui.component.ToggleSetting
import app.simplifymy.browser.ui.component.ValueSetting
import app.simplifymy.browser.ui.component.VerticalScrollbarOverlay
import app.simplifymy.browser.ui.theme.Accent
import app.simplifymy.browser.ui.theme.AppIcon
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Contrast
import app.simplifymy.browser.ui.theme.CornerStyle
import app.simplifymy.browser.ui.theme.InterfaceFamily
import app.simplifymy.browser.ui.theme.MenuDensity
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.TextScale
import app.simplifymy.browser.ui.theme.ThemeMode
import org.mozilla.geckoview.BuildConfig as GeckoBuildConfig
import java.time.LocalDate

private const val BACKUP_MIME = "application/json"
private const val BACKUP_ZIP_MIME = "application/zip"
private const val BACKUP_HTML_MIME = "text/html"
private val BACKUP_OPEN_TYPES = arrayOf("application/zip", "application/json", "text/html", "text/plain", "application/octet-stream")
private val PREVIEW_DELAY_OPTIONS = listOf(0L, 1_000L, 2_000L, 3_000L, 5_000L, 10_000L)
private val WARM_POOL_OPTIONS = listOf(5, 10, 15, 25)
private val DRIVE_SYNC_INTERVAL_OPTIONS = listOf(15, 30, 60, 0)
private const val CONTACT_URL = "https://www.simplifymy.app/contact/"
private const val LICENSES_URL = "about:license"

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onOpenUrl: (String) -> Unit, onOpenImport: () -> Unit = {}, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val engines by viewModel.searchEngines.collectAsStateWithLifecycle()
    val backup by viewModel.backup.collectAsStateWithLifecycle()
    val mangaDownload by viewModel.mangaDownloadProgress.collectAsStateWithLifecycle()
    val mangaModelsVersion by viewModel.mangaModelsVersion.collectAsStateWithLifecycle()
    val mangaServerState by viewModel.mangaServerState.collectAsStateWithLifecycle()
    val driveSyncState by viewModel.driveSyncState.collectAsStateWithLifecycle()
    val exporterJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri ->
        uri?.let(viewModel::export)
    }
    val exporterZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_ZIP_MIME)) { uri ->
        uri?.let(viewModel::exportFullZip)
    }
    val exporterHtml = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_HTML_MIME)) { uri ->
        uri?.let(viewModel::exportNetscapeHtml)
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::import)
    }
    val context = LocalContext.current
    var driveNotice by remember { mutableStateOf<String?>(null) }
    val oauthJsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull().orEmpty()
        if (viewModel.importDriveOAuthJson(raw)) {
            driveNotice = context.getString(R.string.drive_sync_oauth_saved)
        } else {
            driveNotice = context.getString(R.string.drive_sync_oauth_invalid)
        }
    }
    var isDefaultBrowser by remember { mutableStateOf(DefaultBrowser.isDefault(context)) }
    val defaultBrowserRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefaultBrowser = DefaultBrowser.isDefault(context)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isDefaultBrowser = DefaultBrowser.isDefault(context) }
    BackHandler(onBack = onBack)
    SettingsContent(
        isDefaultBrowser = isDefaultBrowser,
        onDefaultBrowser = {
            defaultBrowserRequest.launch(if (isDefaultBrowser) DefaultBrowser.manageIntent(context) else DefaultBrowser.requestIntent(context))
        },
        backupMessage = backup?.message(),
        onBackupShown = viewModel::backupShown,
        onExport = { exporterJson.launch("prismbrowser-backup-${LocalDate.now()}.json") },
        onExportZip = { exporterZip.launch("prismbrowser-full-${LocalDate.now()}.zip") },
        onExportHtml = { exporterHtml.launch("prismbrowser-bookmarks-${LocalDate.now()}.html") },
        onImport = { importer.launch(BACKUP_OPEN_TYPES) },
        settings = settings,
        engines = engines,
        update = viewModel::update,
        onSelectEngine = { id -> engines.choices.find { it.id == id }?.let(viewModel::selectSearchEngine) },
        onSelectAppIcon = viewModel::setAppIcon,
        onClearData = viewModel::clearData,
        onClearMangaCache = viewModel::clearMangaCache,
        mangaDownload = mangaDownload,
        mangaOnDeviceReady = remember(settings.mangaOnDeviceModel, mangaModelsVersion) {
            viewModel.isMangaOnDeviceReady(settings.mangaOnDeviceModel)
        },
        mangaOcrReady = remember(mangaModelsVersion) { viewModel.isMangaOcrInstalled() },
        mangaMmprojReady = remember(settings.mangaOnDeviceModel, mangaModelsVersion) {
            viewModel.isMangaMmprojInstalled(settings.mangaOnDeviceModel)
        },
        mangaModelsSizeMb = remember(mangaModelsVersion) { viewModel.mangaModelsSizeMb() },
        onDownloadMangaModels = { viewModel.startMangaModelDownload(settings.mangaOnDeviceModel, settings.mangaOnDeviceVision) },
        onCancelMangaDownload = viewModel::cancelMangaModelDownload,
        onDeleteMangaModels = viewModel::deleteMangaModels,
        mangaServerState = mangaServerState,
        onUnloadMangaAi = viewModel::unloadMangaAi,
        driveSyncState = driveSyncState,
        driveClientId = remember(driveSyncState.clientId) { viewModel.driveClientId() },
        driveClientSecret = remember(driveSyncState.clientId, driveSyncState.configured) { viewModel.driveClientSecret() },
        driveExternalNotice = driveNotice,
        onDriveExternalNoticeShown = { driveNotice = null },
        onPickDriveOAuthJson = { oauthJsonPicker.launch(arrayOf("application/json", "text/plain", "*/*")) },
        onSaveDriveOAuth = { cid, csec ->
            viewModel.saveDriveOAuthConfig(cid, csec)
            driveNotice = context.getString(R.string.drive_sync_oauth_saved)
        },
        onImportDriveOAuthRaw = { raw ->
            val ok = viewModel.importDriveOAuthJson(raw)
            driveNotice = context.getString(if (ok) R.string.drive_sync_oauth_saved else R.string.drive_sync_oauth_invalid)
            ok
        },
        onCopyDriveConfig = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("PrismBrowser Drive OAuth", viewModel.driveShareConfigJson()))
            driveNotice = context.getString(R.string.drive_sync_config_copied)
        },
        onStartDriveSignIn = {
            viewModel.startDriveSignIn(
                onOpenAuthUrl = { authUrl -> openOAuthBrowserOrTab(context, authUrl, onOpenUrl) },
                onComplete = { _, msg -> driveNotice = msg },
            )
        },
        onCancelDriveSignIn = viewModel::cancelDriveSignIn,
        onSyncDriveNow = {
            viewModel.triggerDriveSyncNow { ok ->
                driveNotice = context.getString(if (ok) R.string.drive_sync_done_toast else R.string.drive_sync_failed_toast)
            }
        },
        onSignOutDrive = {
            viewModel.signOutDrive { driveNotice = context.getString(R.string.drive_sync_not_connected) }
        },
        onOpenUrl = onOpenUrl,
        onOpenImport = onOpenImport,
        onBack = onBack,
    )
}

@Composable
fun SettingsContent(
    isDefaultBrowser: Boolean,
    onDefaultBrowser: () -> Unit,
    backupMessage: String?,
    onBackupShown: () -> Unit,
    onExport: () -> Unit,
    onExportZip: () -> Unit = {},
    onExportHtml: () -> Unit = {},
    onImport: () -> Unit,
    settings: BrowserSettings,
    engines: SearchEngines,
    update: (suspend SettingsRepository.() -> Unit) -> Unit,
    onSelectEngine: (String) -> Unit,
    onSelectAppIcon: (AppIcon) -> Unit,
    onClearData: (history: HistoryPeriod?, siteData: Boolean, cache: Boolean) -> Unit,
    onClearMangaCache: () -> Int = { 0 },
    mangaDownload: ModelDownloadProgress = ModelDownloadProgress(),
    mangaOnDeviceReady: Boolean = false,
    mangaOcrReady: Boolean = false,
    mangaMmprojReady: Boolean = false,
    mangaModelsSizeMb: Long = 0L,
    onDownloadMangaModels: () -> Unit = {},
    onCancelMangaDownload: () -> Unit = {},
    onDeleteMangaModels: () -> Unit = {},
    mangaServerState: LocalLlamaServerManager.ServerRunState = LocalLlamaServerManager.ServerRunState.Stopped,
    onUnloadMangaAi: () -> Unit = {},
    driveSyncState: DriveSyncUiState = DriveSyncUiState(),
    driveClientId: String = "",
    driveClientSecret: String = "",
    driveExternalNotice: String? = null,
    onDriveExternalNoticeShown: () -> Unit = {},
    onPickDriveOAuthJson: () -> Unit = {},
    onSaveDriveOAuth: (String, String) -> Unit = { _, _ -> },
    onImportDriveOAuthRaw: (String) -> Boolean = { false },
    onCopyDriveConfig: () -> Unit = {},
    onStartDriveSignIn: () -> Unit = {},
    onCancelDriveSignIn: () -> Unit = {},
    onSyncDriveNow: () -> Unit = {},
    onSignOutDrive: () -> Unit = {},
    onOpenUrl: (String) -> Unit,
    onOpenImport: () -> Unit = {},
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var clearing by remember { mutableStateOf(false) }
    var addingDomainRule by remember { mutableStateOf(false) }
    var editingMangaKey by remember { mutableStateOf(false) }
    var editingMangaEndpoint by remember { mutableStateOf(false) }
    var editingMangaCustomPrompt by remember { mutableStateOf(false) }
    var editingDriveOAuth by remember { mutableStateOf(false) }
    var confirmingDriveSignOut by remember { mutableStateOf(false) }
    var localNotice by remember { mutableStateOf<String?>(null) }
    val rateConfig = remember(settings.previewDefaultDelayMs, settings.previewDomainDelaysJson) {
        PreviewRateLimitConfig.fromJson(settings.previewDefaultDelayMs, settings.previewDomainDelaysJson)
    }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }

    Box(Modifier.fillMaxSize()) {
        val oneHanded = BrowserTheme.oneHanded
        val scrollState = rememberScrollState()
        BindVerticalScrollFeedback(scrollState)
        HeaderScreen(stringResource(R.string.action_settings), onBack, Modifier.fillMaxSize(), titleAtBottom = true) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .then(if (oneHanded) Modifier else Modifier.navigationBarsPadding())
                        .padding(bottom = Space.screen),
                    verticalArrangement = Arrangement.spacedBy(Space.section),
                ) {
                SettingsSection(stringResource(R.string.section_browser)) {
                    if (isDefaultBrowser) {
                        ValueSetting(
                            stringResource(R.string.default_browser_is),
                            "✓",
                            hint = stringResource(R.string.default_browser_change_hint),
                            onClick = onDefaultBrowser,
                        )
                    } else {
                        LinkSetting(stringResource(R.string.default_browser_set), onDefaultBrowser, stringResource(R.string.default_browser_hint))
                    }
                    DropdownSetting(
                        label = stringResource(R.string.setting_search_engine),
                        options = engines.choices.map { it.id },
                        selected = engines.selectedId.orEmpty(),
                        onSelect = onSelectEngine,
                    ) { id -> engines.choices.find { it.id == id }?.name.orEmpty() }
                    ToggleSetting(
                        stringResource(R.string.mobile_view),
                        settings.mobileView,
                        { update { setMobileView(it) } },
                        hint = stringResource(R.string.setting_mobile_view_hint),
                    )
                ToggleSetting(
                    stringResource(R.string.setting_bottom_nav),
                    settings.bottomNavBar,
                    { update { setBottomNavBar(it) } },
                    hint = stringResource(R.string.setting_bottom_nav_hint),
                )
                ToggleSetting(
                    stringResource(R.string.setting_one_handed),
                    settings.oneHanded,
                    {
                        update {
                            setOneHanded(it)
                            if (it) setToolbarPosition(ToolbarPosition.Bottom)
                        }
                    },
                    hint = stringResource(R.string.setting_one_handed_hint),
                )
                ToggleSetting(
                    stringResource(R.string.setting_hide_toolbar),
                    settings.hideToolbarOnScroll,
                    { update { setHideToolbarOnScroll(it) } },
                    hint = stringResource(R.string.setting_hide_toolbar_hint),
                )
                ToggleSetting(
                    stringResource(R.string.setting_hide_status_bar),
                    settings.hideStatusBar,
                    { update { setHideStatusBar(it) } },
                    hint = stringResource(R.string.setting_hide_status_bar_hint),
                )
                ToggleSetting(
                    stringResource(R.string.setting_restore_tabs),
                    settings.restoreTabs,
                    { update { setRestoreTabs(it) } },
                    hint = stringResource(R.string.setting_restore_tabs_hint),
                )
                PickerSetting(stringResource(R.string.toolbar_position)) {
                    SegmentedPicker(ToolbarPosition.entries, settings.toolbarPosition, { update { setToolbarPosition(it) } }) {
                        stringResource(it.labelRes)
                    }
                }
                ToggleSetting(
                    stringResource(R.string.setting_tab_strip_toggle),
                    settings.showTabStrip,
                    { update { setShowTabStrip(it) } },
                    hint = stringResource(R.string.setting_tab_strip_toggle_hint),
                )
                if (settings.showTabStrip) {
                    PickerSetting(stringResource(R.string.setting_tab_strip_pos)) {
                        SegmentedPicker(
                            listOf(TabStripPosition.Top, TabStripPosition.Bottom),
                            if (settings.tabStripPosition == TabStripPosition.Bottom) TabStripPosition.Bottom else TabStripPosition.Top,
                            { update { setTabStripPosition(it) } },
                        ) {
                            stringResource(it.labelRes)
                        }
                    }
                }
                PickerSetting(stringResource(R.string.setting_switcher_bar_pos)) {
                    SegmentedPicker(ToolbarPosition.entries, settings.switcherBarPosition, { update { setSwitcherBarPosition(it) } }) {
                        stringResource(it.labelRes)
                    }
                }
                ToggleSetting(
                    stringResource(R.string.setting_haptics),
                    settings.hapticsEnabled,
                    { update { setHapticsEnabled(it) } },
                    hint = stringResource(R.string.setting_haptics_hint),
                )
                ToggleSetting(
                    stringResource(R.string.setting_sfx),
                    settings.soundEffectsEnabled,
                    { update { setSoundEffectsEnabled(it) } },
                    hint = stringResource(R.string.setting_sfx_hint),
                )
                ToggleSetting(
                    stringResource(R.string.setting_scroll_feedback),
                    settings.scrollFeedbackEnabled,
                    { update { setScrollFeedbackEnabled(it) } },
                    hint = stringResource(R.string.setting_scroll_feedback_hint),
                )
                PickerSetting(stringResource(R.string.setting_menu_density)) {
                    SegmentedPicker(MenuDensity.entries, settings.menuDensity, { update { setMenuDensity(it) } }) {
                        stringResource(it.labelRes)
                    }
                }
                }

                SettingsSection(stringResource(R.string.speed_dial)) {
                    StepperSetting(stringResource(R.string.setting_columns), settings.speedDialColumns, SPEED_DIAL_COLUMNS) {
                        update { setSpeedDialColumns(it) }
                    }
                    DropdownSetting(
                        label = stringResource(R.string.setting_tiles),
                        options = SpeedDialStyle.entries,
                        selected = settings.speedDialStyle,
                        onSelect = { update { setSpeedDialStyle(it) } },
                        hint = stringResource(R.string.setting_tiles_hint).takeIf { settings.speedDialStyle == SpeedDialStyle.Snapshot },
                    ) { stringResource(it.labelRes) }
                }

                SettingsSection(stringResource(R.string.section_theme)) {
                    DropdownSetting(
                        label = stringResource(R.string.setting_mode),
                        options = ThemeMode.entries,
                        selected = settings.themeMode,
                        onSelect = { update { setThemeMode(it) } },
                    ) { stringResource(it.labelRes) }
                    SwatchSetting(
                        label = stringResource(R.string.setting_accent),
                        swatches = Accent.entries.map { if (BrowserTheme.colors.isLight) it.lightFill else it.darkFill },
                        selected = settings.accent.ordinal,
                        onSelect = { update { setAccent(Accent.entries[it]) } },
                    )
                    PickerSetting(stringResource(R.string.setting_contrast)) {
                        SegmentedPicker(Contrast.entries, settings.contrast, { update { setContrast(it) } }) { stringResource(it.labelRes) }
                    }
                    PickerSetting(stringResource(R.string.setting_corner_radius)) {
                        SegmentedPicker(CornerStyle.entries, settings.corners, { update { setCorners(it) } }) { it.label }
                    }
                }

                SettingsSection(stringResource(R.string.setting_app_icon)) {
                    AppIconSetting(settings.appIcon, stringResource(R.string.setting_app_icon_hint), onSelectAppIcon)
                }

                SettingsSection(stringResource(R.string.section_typography)) {
                    DropdownSetting(
                        label = stringResource(R.string.setting_font),
                        options = InterfaceFamily.entries,
                        selected = settings.font,
                        onSelect = { update { setFont(it) } },
                    ) { font -> font.labelRes?.let { stringResource(it) } ?: font.label }
                    DropdownSetting(
                        label = stringResource(R.string.setting_language),
                        options = Language.entries,
                        selected = Language.current(),
                        onSelect = Language::apply,
                    ) { if (it == Language.System) stringResource(R.string.follow_system) else it.label }
                    PickerSetting(stringResource(R.string.setting_text_size)) {
                        SegmentedPicker(TextScale.entries, settings.textScale, { update { setTextScale(it) } }) { it.label }
                    }
                }

                SettingsSection(stringResource(R.string.section_privacy)) {
                    ToggleSetting(
                        stringResource(R.string.setting_adblock),
                        settings.adBlockEnabled,
                        { update { setAdBlockEnabled(it) } },
                        hint = stringResource(R.string.setting_adblock_hint),
                    )
                    ToggleSetting(
                        stringResource(R.string.setting_global_dns_1111),
                        settings.globalDns1111Enabled,
                        { update { setGlobalDns1111Enabled(it) } },
                        hint = stringResource(R.string.setting_global_dns_1111_hint),
                    )
                    ToggleSetting(
                        stringResource(R.string.setting_search_suggestions),
                        settings.searchSuggestions,
                        { update { setSearchSuggestions(it) } },
                        hint = stringResource(R.string.setting_search_suggestions_hint),
                    )
                    LinkSetting(stringResource(R.string.setting_clear_data), { clearing = true }, stringResource(R.string.setting_clear_data_hint))
                }

                SettingsSection(stringResource(R.string.section_manga_translate)) {
                    ToggleSetting(
                        stringResource(R.string.setting_manga_enable),
                        settings.mangaTranslateEnabled,
                        { update { setMangaTranslateEnabled(it) } },
                        hint = stringResource(R.string.setting_manga_enable_hint),
                    )
                    ToggleSetting(
                        stringResource(R.string.manga_prefer_pc),
                        settings.mangaPreferPcWhenOnline,
                        { update { setMangaPreferPcWhenOnline(it) } },
                        hint = stringResource(R.string.manga_pc_offline_hint),
                    )
                    PickerSetting(stringResource(R.string.setting_manga_target_lang)) {
                        SegmentedPicker(
                            MangaTargetLang.entries,
                            settings.mangaTargetLang,
                            { update { setMangaTargetLang(it) } },
                        ) { stringResource(it.labelRes) }
                    }
                    if (settings.mangaTargetLang == MangaTargetLang.Vietnamese) {
                        DropdownSetting(
                            label = stringResource(R.string.setting_manga_pronoun_style),
                            options = MangaPronounStyle.entries,
                            selected = settings.mangaPronounStyle,
                            onSelect = { update { setMangaPronounStyle(it) } },
                            hint = stringResource(R.string.setting_manga_pronoun_style_hint),
                        ) { stringResource(it.labelRes) }
                    }
                    ValueSetting(
                        label = stringResource(R.string.setting_manga_custom_prompt),
                        value = if (settings.mangaCustomPrompt.isBlank()) {
                            stringResource(R.string.manga_endpoint_not_set)
                        } else {
                            settings.mangaCustomPrompt.take(22)
                        },
                        hint = stringResource(R.string.setting_manga_custom_prompt_hint),
                        onClick = { editingMangaCustomPrompt = true },
                    )
                    DropdownSetting(
                        label = stringResource(R.string.setting_manga_engine_mode),
                        options = MangaEngineMode.entries,
                        selected = settings.mangaEngineMode,
                        onSelect = { update { setMangaEngineMode(it) } },
                    ) { stringResource(it.labelRes) }
                    DropdownSetting(
                        label = stringResource(R.string.setting_manga_ondevice_model),
                        options = MangaOnDeviceModel.entries,
                        selected = settings.mangaOnDeviceModel,
                        onSelect = { update { setMangaOnDeviceModel(it) } },
                        hint = stringResource(R.string.setting_manga_ondevice_hint),
                    ) { "${stringResource(it.labelRes)} (${it.approxSizeGb})" }
                    if (settings.mangaOnDeviceModel != MangaOnDeviceModel.Gemma4_E2B_Uncensored) {
                        ToggleSetting(
                            stringResource(R.string.setting_manga_ondevice_vision),
                            settings.mangaOnDeviceVision,
                            { update { setMangaOnDeviceVision(it) } },
                            hint = stringResource(R.string.setting_manga_ondevice_vision_hint),
                        )
                    }
                    val needsMmproj = settings.mangaOnDeviceVision &&
                        settings.mangaOnDeviceModel != MangaOnDeviceModel.Gemma4_E2B_Uncensored
                    val statusValue = when {
                        mangaDownload.isDownloading -> "${mangaDownload.percent}%"
                        mangaOnDeviceReady && (!needsMmproj || mangaMmprojReady) ->
                            stringResource(R.string.manga_ondevice_ready, mangaModelsSizeMb)
                        mangaOcrReady -> stringResource(R.string.manga_ondevice_missing_llm)
                        else -> stringResource(R.string.manga_ondevice_not_downloaded)
                    }
                    val statusHint = when {
                        mangaDownload.isDownloading ->
                            "${mangaDownload.currentFile} (${mangaDownload.overallDownloadedBytes / (1024 * 1024)} / ${mangaDownload.overallTotalBytes / (1024 * 1024)} MB)"
                        mangaDownload.error != null -> mangaDownload.error
                        mangaOnDeviceReady -> stringResource(R.string.manga_ondevice_ready_hint)
                        else -> stringResource(R.string.manga_ondevice_download_hint)
                    }
                    ValueSetting(
                        label = stringResource(R.string.setting_manga_ondevice_pack),
                        value = statusValue,
                        hint = statusHint,
                        onClick = {
                            if (mangaDownload.isDownloading) {
                                onCancelMangaDownload()
                            } else if (!mangaOnDeviceReady || (needsMmproj && !mangaMmprojReady)) {
                                onDownloadMangaModels()
                            }
                        },
                    )
                    if (mangaDownload.isDownloading) {
                        LinearProgressIndicator(
                            progress = { (mangaDownload.percent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Space.screen, vertical = 6.dp)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = BrowserTheme.colors.accent,
                            trackColor = BrowserTheme.colors.hairline.copy(alpha = 0.35f),
                        )
                    }
                    if (mangaModelsSizeMb > 0L && !mangaDownload.isDownloading) {
                        val unloadedMsg = stringResource(R.string.manga_toast_ai_unloaded)
                        val aiActive = mangaServerState != LocalLlamaServerManager.ServerRunState.Stopped
                        ValueSetting(
                            label = stringResource(R.string.setting_manga_ai_runtime),
                            value = when (mangaServerState) {
                                LocalLlamaServerManager.ServerRunState.Running -> stringResource(R.string.manga_ai_state_running)
                                LocalLlamaServerManager.ServerRunState.Starting -> stringResource(R.string.manga_ai_state_starting)
                                LocalLlamaServerManager.ServerRunState.Stopped -> stringResource(R.string.manga_ai_state_stopped)
                            },
                            hint = stringResource(
                                if (aiActive) R.string.setting_manga_ai_runtime_running_hint
                                else R.string.setting_manga_ai_runtime_stopped_hint,
                            ),
                            onClick = if (aiActive) {
                                {
                                    onUnloadMangaAi()
                                    localNotice = unloadedMsg
                                }
                            } else null,
                        )
                        val deletedMsg = stringResource(R.string.manga_ondevice_deleted)
                        LinkSetting(
                            label = stringResource(R.string.setting_manga_ondevice_delete),
                            onClick = {
                                onDeleteMangaModels()
                                localNotice = deletedMsg
                            },
                            hint = stringResource(R.string.setting_manga_ondevice_delete_hint, mangaModelsSizeMb),
                        )
                    }
                    val keyMasked = if (settings.mangaGeminiApiKey.isBlank()) {
                        stringResource(R.string.manga_key_not_set)
                    } else {
                        stringResource(R.string.manga_key_saved, settings.mangaGeminiApiKey.take(6))
                    }
                    ValueSetting(
                        label = stringResource(R.string.setting_manga_api_key),
                        value = keyMasked,
                        hint = stringResource(R.string.setting_manga_api_key_hint),
                        onClick = { editingMangaKey = true },
                    )
                    DropdownSetting(
                        label = stringResource(R.string.setting_manga_model),
                        options = MangaGeminiModel.entries,
                        selected = settings.mangaGeminiModel,
                        onSelect = { update { setMangaGeminiModel(it) } },
                    ) { stringResource(it.labelRes) }
                    val endpointDisplay = if (settings.mangaCustomEndpoint.isBlank()) {
                        stringResource(R.string.manga_endpoint_not_set)
                    } else {
                        settings.mangaCustomEndpoint
                            .removePrefix("http://")
                            .removePrefix("https://")
                            .substringBefore('/')
                    }
                    ValueSetting(
                        label = stringResource(R.string.setting_manga_custom_endpoint),
                        value = endpointDisplay,
                        hint = stringResource(R.string.setting_manga_custom_endpoint_hint),
                        onClick = { editingMangaEndpoint = true },
                    )
                    ToggleSetting(
                        stringResource(R.string.setting_manga_pretranslate),
                        settings.mangaPretranslateNext,
                        { update { setMangaPretranslateNext(it) } },
                        hint = stringResource(R.string.setting_manga_pretranslate_hint),
                    )
                    ToggleSetting(
                        stringResource(R.string.setting_manga_no_bubble),
                        settings.mangaTranslateNoBubble,
                        { update { setMangaTranslateNoBubble(it) } },
                        hint = stringResource(R.string.setting_manga_no_bubble_hint),
                    )
                    ToggleSetting(
                        stringResource(R.string.setting_manga_vision_context),
                        settings.mangaVisionContext,
                        { update { setMangaVisionContext(it) } },
                        hint = stringResource(R.string.setting_manga_vision_context_hint),
                    )
                    ToggleSetting(
                        stringResource(R.string.setting_manga_cross_page_context),
                        settings.mangaCrossPageContext,
                        { update { setMangaCrossPageContext(it) } },
                        hint = stringResource(R.string.setting_manga_cross_page_context_hint),
                    )
                    val clearedLabel = stringResource(R.string.manga_cache_cleared)
                    LinkSetting(
                        label = stringResource(R.string.setting_manga_clear_cache),
                        onClick = {
                            onClearMangaCache()
                            localNotice = clearedLabel
                        },
                        hint = stringResource(R.string.setting_manga_clear_cache_hint),
                    )
                }

                SettingsSection(stringResource(R.string.section_preview_perf)) {
                    DropdownSetting(
                        label = stringResource(R.string.setting_preview_default_delay),
                        options = PREVIEW_DELAY_OPTIONS,
                        selected = settings.previewDefaultDelayMs,
                        onSelect = { update { setPreviewDefaultDelayMs(it) } },
                        hint = stringResource(R.string.setting_preview_default_delay_hint),
                    ) { ms -> if (ms == 0L) stringResource(R.string.delay_none) else "${ms / 1000}s" }

                    LinkSetting(
                        label = stringResource(R.string.setting_preview_add_domain),
                        onClick = { addingDomainRule = true },
                        hint = stringResource(R.string.setting_preview_add_domain_hint),
                    )

                    rateConfig.domainDelaysMs.toSortedMap().forEach { (host, ms) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Space.screen, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.base),
                        ) {
                            Text(
                                host,
                                style = BrowserTheme.type.body,
                                color = BrowserTheme.colors.text,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${ms / 1000}s",
                                style = BrowserTheme.type.value,
                                color = BrowserTheme.colors.accent,
                            )
                            IconAction(
                                icon = BrowserIcons.Close,
                                label = stringResource(R.string.action_close),
                                onClick = {
                                    val updated = rateConfig.domainDelaysMs - host
                                    val nextJson = rateConfig.copy(domainDelaysMs = updated).toJson()
                                    update { setPreviewDomainDelaysJson(nextJson) }
                                },
                            )
                        }
                    }

                    DropdownSetting(
                        label = stringResource(R.string.setting_warm_pool),
                        options = WARM_POOL_OPTIONS,
                        selected = WARM_POOL_OPTIONS.minBy { kotlin.math.abs(it - settings.maxWarmGroupTabs) },
                        onSelect = { update { setMaxWarmGroupTabs(it) } },
                        hint = stringResource(R.string.setting_warm_pool_hint),
                    ) { count -> stringResource(R.string.warm_pool_count, count) }
                }

                SettingsSection(stringResource(R.string.section_drive_sync)) {
                    DriveSyncStatusCard(driveSyncState)
                    ValueSetting(
                        label = stringResource(R.string.drive_sync_oauth_config),
                        value = if (driveSyncState.configured) {
                            stringResource(R.string.drive_sync_oauth_configured, driveSyncState.clientId.take(6))
                        } else {
                            stringResource(R.string.drive_sync_not_configured)
                        },
                        hint = stringResource(R.string.drive_sync_oauth_hint),
                        onClick = { editingDriveOAuth = true },
                    )
                    if (!driveSyncState.signedIn) {
                        if (driveSyncState.authInProgress) {
                            LinkSetting(
                                label = stringResource(R.string.drive_sync_cancel_sign_in),
                                onClick = onCancelDriveSignIn,
                                hint = driveSyncState.statusText,
                            )
                        } else {
                            LinkSetting(
                                label = stringResource(R.string.drive_sync_sign_in),
                                onClick = {
                                    if (!driveSyncState.configured) {
                                        editingDriveOAuth = true
                                    } else {
                                        onStartDriveSignIn()
                                    }
                                },
                                hint = stringResource(R.string.drive_sync_sign_in_hint),
                            )
                        }
                    } else {
                        LinkSetting(
                            label = stringResource(R.string.drive_sync_now),
                            onClick = { if (!driveSyncState.syncing) onSyncDriveNow() },
                            hint = stringResource(R.string.drive_sync_now_hint),
                        )
                        ToggleSetting(
                            label = stringResource(R.string.drive_sync_auto),
                            checked = settings.driveSyncEnabled,
                            onChange = { update { setDriveSyncEnabled(it) } },
                            hint = stringResource(R.string.drive_sync_auto_hint),
                        )
                        DropdownSetting(
                            label = stringResource(R.string.drive_sync_interval),
                            options = DRIVE_SYNC_INTERVAL_OPTIONS,
                            selected = settings.driveSyncIntervalMinutes,
                            onSelect = { update { setDriveSyncIntervalMinutes(it) } },
                        ) { min ->
                            when (min) {
                                15 -> stringResource(R.string.drive_sync_interval_15m)
                                30 -> stringResource(R.string.drive_sync_interval_30m)
                                60 -> stringResource(R.string.drive_sync_interval_60m)
                                else -> stringResource(R.string.drive_sync_interval_manual)
                            }
                        }
                        ToggleSetting(
                            label = stringResource(R.string.drive_sync_wifi_only),
                            checked = settings.driveSyncWifiOnly,
                            onChange = { update { setDriveSyncWifiOnly(it) } },
                            hint = stringResource(R.string.drive_sync_wifi_only_hint),
                        )
                        ToggleSetting(
                            label = stringResource(R.string.drive_sync_previews),
                            checked = settings.driveSyncPreviews,
                            onChange = { update { setDriveSyncPreviews(it) } },
                            hint = stringResource(R.string.drive_sync_previews_hint),
                        )
                        ToggleSetting(
                            label = stringResource(R.string.drive_sync_manga),
                            checked = settings.driveSyncMangaChapters,
                            onChange = { update { setDriveSyncMangaChapters(it) } },
                            hint = stringResource(R.string.drive_sync_manga_hint),
                        )
                        ToggleSetting(
                            label = stringResource(R.string.drive_sync_manga_autodownload),
                            checked = settings.driveAutoDownloadMangaChapters,
                            onChange = { update { setDriveAutoDownloadMangaChapters(it) } },
                            hint = stringResource(R.string.drive_sync_manga_autodownload_hint),
                        )
                        LinkSetting(
                            label = stringResource(R.string.drive_sync_copy_config),
                            onClick = onCopyDriveConfig,
                            hint = stringResource(R.string.drive_sync_copy_config_hint),
                        )
                        LinkSetting(
                            label = stringResource(R.string.drive_sync_sign_out),
                            onClick = { confirmingDriveSignOut = true },
                        )
                    }
                }

                SettingsSection(stringResource(R.string.section_backup)) {
                    LinkSetting(stringResource(R.string.import_settings_row), onOpenImport, stringResource(R.string.import_settings_hint))
                    LinkSetting(stringResource(R.string.backup_export_zip), onExportZip, stringResource(R.string.backup_export_zip_hint))
                    LinkSetting(stringResource(R.string.backup_export), onExport, stringResource(R.string.backup_export_hint))
                    LinkSetting(stringResource(R.string.backup_export_html), onExportHtml, stringResource(R.string.backup_export_html_hint))
                    LinkSetting(stringResource(R.string.backup_import), onImport, stringResource(R.string.backup_import_hint))
                }

                SettingsSection(stringResource(R.string.section_about)) {
                    ValueSetting(stringResource(R.string.setting_version), version)
                    ValueSetting(stringResource(R.string.setting_engine), stringResource(R.string.powered_by_gecko, GeckoBuildConfig.MOZILLA_VERSION))
                    LinkSetting(stringResource(R.string.setting_licenses), { onOpenUrl(LICENSES_URL) })
                    LinkSetting(stringResource(R.string.setting_contact), { uriHandler.openUri(CONTACT_URL) }, stringResource(R.string.setting_contact_hint))
                }
                }
                VerticalScrollbarOverlay(
                    scrollState = scrollState,
                    bottomClearance = 20.dp,
                    modifier = Modifier.align(Alignment.CenterEnd).navigationBarsPadding(),
                )
            }
        }

        (backupMessage ?: driveExternalNotice ?: localNotice)?.let {
            Snackbar(
                it,
                {
                    when {
                        backupMessage != null -> onBackupShown()
                        driveExternalNotice != null -> onDriveExternalNoticeShown()
                        else -> localNotice = null
                    }
                },
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
            )
        }
    }

    if (clearing) ClearDataDialog(onDismiss = { clearing = false }, onClear = { h, s, c -> onClearData(h, s, c); clearing = false })

    if (editingMangaKey) {
        GeminiApiKeyDialog(
            initialKey = settings.mangaGeminiApiKey,
            onDismiss = { editingMangaKey = false },
            onSave = { key ->
                update { setMangaGeminiApiKey(key) }
                editingMangaKey = false
            },
        )
    }

    if (editingMangaEndpoint) {
        CustomEndpointDialog(
            initialUrl = settings.mangaCustomEndpoint,
            initialModel = settings.mangaCustomModel,
            onDismiss = { editingMangaEndpoint = false },
            onSave = { url, model ->
                update {
                    setMangaCustomEndpoint(url)
                    setMangaCustomModel(model)
                }
                editingMangaEndpoint = false
            },
        )
    }

    if (editingMangaCustomPrompt) {
        app.simplifymy.browser.feature.manga.MangaCustomPromptDialog(
            initialPrompt = settings.mangaCustomPrompt,
            onDismiss = { editingMangaCustomPrompt = false },
            onSave = { prompt ->
                update { setMangaCustomPrompt(prompt) }
                editingMangaCustomPrompt = false
            },
        )
    }

    if (addingDomainRule) {
        AddDomainDelayDialog(
            onDismiss = { addingDomainRule = false },
            onSave = { host, seconds ->
                val clean = PreviewRateLimitConfig.normalizeHost(host)
                if (clean.isNotEmpty()) {
                    val updated = rateConfig.domainDelaysMs + (clean to (seconds.coerceIn(0, 60) * 1000L))
                    val nextJson = rateConfig.copy(domainDelaysMs = updated).toJson()
                    update { setPreviewDomainDelaysJson(nextJson) }
                }
                addingDomainRule = false
            },
        )
    }

    if (editingDriveOAuth) {
        DriveOAuthConfigDialog(
            initialClientId = driveClientId,
            initialClientSecret = driveClientSecret,
            onPickJsonFile = {
                editingDriveOAuth = false
                onPickDriveOAuthJson()
            },
            onPasteJson = { raw ->
                if (onImportDriveOAuthRaw(raw)) editingDriveOAuth = false
            },
            onSave = { cid, csec ->
                onSaveDriveOAuth(cid, csec)
                editingDriveOAuth = false
            },
            onDismiss = { editingDriveOAuth = false },
        )
    }

    if (confirmingDriveSignOut) {
        BrowserDialog(
            title = stringResource(R.string.drive_sync_sign_out_title),
            onDismiss = { confirmingDriveSignOut = false },
            confirmLabel = stringResource(R.string.drive_sync_sign_out),
            onConfirm = {
                confirmingDriveSignOut = false
                onSignOutDrive()
            },
            dismissLabel = stringResource(R.string.action_cancel),
            destructiveConfirm = true,
        ) {
            Text(
                stringResource(R.string.drive_sync_sign_out_msg),
                style = BrowserTheme.type.body,
                color = BrowserTheme.colors.textMuted,
            )
        }
    }
}

@Composable
private fun DriveSyncStatusCard(state: DriveSyncUiState) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val dotColor = when {
        state.lastError.isNotBlank() -> Color(0xFFFF453A)
        state.syncing || state.authInProgress -> colors.accent
        state.signedIn -> Color(0xFF34C759)
        else -> colors.textFaint
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.screen, vertical = 6.dp)
            .liquidGlass(shape = RoundedCornerShape(16.dp), elevated = false, useBackdropBlur = false)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
            Text(
                text = when {
                    state.signedIn && state.accountEmail.isNotBlank() -> state.accountEmail
                    state.signedIn -> "Google Drive"
                    else -> stringResource(R.string.drive_sync_not_connected)
                },
                style = BrowserTheme.type.label,
                color = colors.text,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (state.appDataUsageBytes > 0L) {
                Text(
                    Formatter.formatShortFileSize(context, state.appDataUsageBytes),
                    style = BrowserTheme.type.meta,
                    color = colors.textMuted,
                )
            }
        }
        Text(
            stringResource(R.string.drive_sync_appdata_badge),
            style = BrowserTheme.type.meta,
            color = colors.accent,
        )
        val detailLine = when {
            state.statusText.isNotBlank() -> state.statusText
            state.lastSyncAtMs > 0L -> {
                val rel = DateUtils.getRelativeTimeSpanString(
                    state.lastSyncAtMs,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                ).toString()
                val base = stringResource(R.string.drive_sync_last, rel)
                if (state.lastSyncSummary.isNotBlank()) "$base · ${state.lastSyncSummary}" else base
            }
            else -> stringResource(R.string.drive_sync_never)
        }
        Text(
            detailLine,
            style = BrowserTheme.type.meta,
            color = colors.textMuted,
        )
        if (state.syncing) {
            LinearProgressIndicator(
                progress = { state.progressFraction.coerceIn(0.05f, 1f) },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(99.dp)),
                color = colors.accent,
                trackColor = colors.background,
            )
        }
        if (state.lastError.isNotBlank()) {
            Text(
                state.lastError,
                style = BrowserTheme.type.meta,
                color = Color(0xFFFF453A),
            )
        }
    }
}

@Composable
private fun DriveOAuthConfigDialog(
    initialClientId: String,
    initialClientSecret: String,
    onPickJsonFile: () -> Unit,
    onPasteJson: (String) -> Unit,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    var clientId by remember { mutableStateOf(initialClientId) }
    var clientSecret by remember { mutableStateOf(initialClientSecret) }
    BrowserDialog(
        title = stringResource(R.string.drive_sync_oauth_config),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = { onSave(clientId.trim(), clientSecret.trim()) },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        Text(
            stringResource(R.string.drive_sync_oauth_guide),
            style = BrowserTheme.type.meta,
            color = colors.textMuted,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .liquidGlass(shape = RoundedCornerShape(12.dp), elevated = false, accentTint = colors.accent, useBackdropBlur = false)
                    .tactilePress(scaleDown = 0.96f, onClick = onPickJsonFile)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.drive_sync_pick_json),
                    style = BrowserTheme.type.meta,
                    color = colors.accent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .liquidGlass(shape = RoundedCornerShape(12.dp), elevated = false, useBackdropBlur = false)
                    .tactilePress(scaleDown = 0.96f) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (clipText.isNotBlank()) onPasteJson(clipText)
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.drive_sync_paste_json),
                    style = BrowserTheme.type.meta,
                    color = colors.text,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
        InputField(
            value = clientId,
            onValueChange = { clientId = it },
            placeholder = stringResource(R.string.drive_sync_client_id_hint),
            modifier = Modifier.fillMaxWidth(),
        )
        InputField(
            value = clientSecret,
            onValueChange = { clientSecret = it },
            placeholder = stringResource(R.string.drive_sync_client_secret_hint),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun openOAuthBrowserOrTab(
    context: Context,
    authUrl: String,
    fallbackInAppTab: (String) -> Unit,
) {
    val candidates = listOf("com.android.chrome", "com.sec.android.app.sbrowser", "com.microsoft.emmx")
    for (pkg in candidates) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) != null) {
            runCatching {
                context.startActivity(intent)
                return
            }
        }
    }
    fallbackInAppTab(authUrl)
}

@Composable
private fun AddDomainDelayDialog(
    onDismiss: () -> Unit,
    onSave: (host: String, seconds: Int) -> Unit,
) {
    var domain by remember { mutableStateOf("") }
    var seconds by remember { mutableStateOf(5) }
    BrowserDialog(
        title = stringResource(R.string.setting_preview_add_domain),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = { onSave(domain, seconds) },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        InputField(
            value = domain,
            onValueChange = { domain = it },
            placeholder = "youtube.com, pixiv.net…",
            modifier = Modifier.fillMaxWidth(),
        )
        StepperSetting(
            label = stringResource(R.string.setting_preview_delay_seconds),
            value = seconds,
            range = 0..60,
            onChange = { seconds = it },
        )
    }
}

@Composable
private fun CustomEndpointDialog(
    initialUrl: String,
    initialModel: String,
    onDismiss: () -> Unit,
    onSave: (url: String, model: String) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var model by remember { mutableStateOf(initialModel) }
    BrowserDialog(
        title = stringResource(R.string.setting_manga_custom_endpoint),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = { onSave(url.trim(), model.trim()) },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        InputField(
            value = url,
            onValueChange = { url = it },
            placeholder = "http://192.168.1.x:11434/v1/chat/completions",
            modifier = Modifier.fillMaxWidth(),
        )
        InputField(
            value = model,
            onValueChange = { model = it },
            placeholder = "qwen2.5:7b / gemma4",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GeminiApiKeyDialog(
    initialKey: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var key by remember { mutableStateOf(initialKey) }
    BrowserDialog(
        title = stringResource(R.string.setting_manga_api_key),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = { onSave(key.trim()) },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        InputField(
            value = key,
            onValueChange = { key = it },
            placeholder = "AIza…",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ClearDataDialog(onDismiss: () -> Unit, onClear: (HistoryPeriod?, Boolean, Boolean) -> Unit) {
    var history by remember { mutableStateOf(true) }
    var period by remember { mutableStateOf(HistoryPeriod.All) }
    var siteData by remember { mutableStateOf(true) }
    var cache by remember { mutableStateOf(true) }
    BrowserDialog(
        title = stringResource(R.string.setting_clear_data),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.action_clear),
        onConfirm = { onClear(period.takeIf { history }, siteData, cache) },
        dismissLabel = stringResource(R.string.action_cancel),
        destructiveConfirm = true,
    ) {
        ToggleSetting(stringResource(R.string.clear_history), history, { history = it })
        if (history) HistoryPeriodSetting(period) { period = it }
        ToggleSetting(stringResource(R.string.clear_site_data), siteData, { siteData = it })
        ToggleSetting(stringResource(R.string.clear_cache), cache, { cache = it })
    }
}

@Preview
@Composable
private fun SettingsContentPreview() {
    BrowserTheme {
        SettingsContent(
            isDefaultBrowser = false,
            onDefaultBrowser = {},
            backupMessage = null,
            onBackupShown = {},
            onExport = {},
            onImport = {},
            settings = BrowserSettings(),
            engines = SearchEngines(),
            update = {},
            onSelectEngine = {},
            onSelectAppIcon = {},
            onClearData = { _, _, _ -> },
            onOpenUrl = {},
            onBack = {},
        )
    }
}

@Composable
private fun BackupResult.message() = when (this) {
    is BackupResult.Exported -> stringResource(
        R.string.backup_exported_full,
        counts.groups,
        counts.savedTabs,
        counts.bookmarks,
        counts.previews,
    )
    is BackupResult.Imported -> stringResource(
        R.string.backup_imported_full,
        counts.groups,
        counts.savedTabs,
        counts.bookmarks,
        counts.previews,
    )
    BackupResult.Failed -> stringResource(R.string.backup_failed)
}
