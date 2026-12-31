package app.simplifymy.browser.core.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.simplifymy.browser.R
import app.simplifymy.browser.ui.theme.Accent
import app.simplifymy.browser.ui.theme.AppIcon
import app.simplifymy.browser.ui.theme.Contrast
import app.simplifymy.browser.ui.theme.CornerStyle
import app.simplifymy.browser.ui.theme.InterfaceFamily
import app.simplifymy.browser.ui.theme.MenuDensity
import app.simplifymy.browser.ui.theme.TextScale
import app.simplifymy.browser.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class SpeedDialStyle(@StringRes val labelRes: Int) {
    IconAndTitle(R.string.tiles_icon_title),
    Icon(R.string.tiles_icon),
    Snapshot(R.string.tiles_snapshot),
}

val SPEED_DIAL_COLUMNS = 2..6

enum class ToolbarPosition(@StringRes val labelRes: Int) {
    Top(R.string.toolbar_top),
    Bottom(R.string.toolbar_bottom),
}

enum class TabStripPosition(@StringRes val labelRes: Int) {
    Top(R.string.toolbar_top),
    Bottom(R.string.toolbar_bottom),
    Hidden(R.string.position_hidden),
}

enum class SiteNetworkMode(@StringRes val labelRes: Int) {
    Default(R.string.dns_mode_default),
    AutoFastest(R.string.dns_mode_auto_fastest),
    Dns1111(R.string.dns_mode_1111),
    Warp1111(R.string.dns_mode_warp),
}

enum class MangaTargetLang(val code: String, @StringRes val labelRes: Int) {
    Vietnamese("vi", R.string.manga_lang_vi),
    English("en", R.string.manga_lang_en),
    Romaji("romaji", R.string.manga_lang_romaji),
}

enum class MangaPronounStyle(@StringRes val labelRes: Int) {
    Auto(R.string.manga_pronoun_auto),
    EmAnh(R.string.manga_pronoun_em_anh),
    EmSensei(R.string.manga_pronoun_em_sensei),
    ToCau(R.string.manga_pronoun_to_cau),
    ToiCau(R.string.manga_pronoun_toi_cau),
}

enum class MangaEngineMode(@StringRes val labelRes: Int) {
    Auto(R.string.manga_engine_auto),
    PcLocal(R.string.manga_engine_pc),
    OnDevice(R.string.manga_engine_on_device),
    Gemini(R.string.manga_engine_gemini),
    Offline(R.string.manga_engine_offline),
}

enum class MangaOnDeviceModel(
    val id: String,
    @StringRes val labelRes: Int,
    val approxSizeGb: String,
) {
    Gemma4_E2B_Uncensored("gemma4_e2b_heretic", R.string.manga_ondevice_gemma4_e2b, "3.1 GB"),
    Qwen35_4B_Uncensored("qwen35_4b_uncensored", R.string.manga_ondevice_4b, "2.7 GB"),
    Qwen35_2B_Uncensored("qwen35_2b_uncensored", R.string.manga_ondevice_2b, "1.3 GB"),
}

enum class MangaGeminiModel(val apiModel: String, @StringRes val labelRes: Int) {
    FlashLite("gemini-3.5-flash-lite", R.string.manga_model_flash_lite),
    Helium("gemini-helium", R.string.manga_model_helium),
}

data class BrowserSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val accent: Accent = Accent.Indigo,
    val appIcon: AppIcon = AppIcon.Blue,
    val contrast: Contrast = Contrast.Normal,
    val corners: CornerStyle = CornerStyle.Default,
    val font: InterfaceFamily = InterfaceFamily.SpaceGrotesk,
    val textScale: TextScale = TextScale.Default,
    val toolbarPosition: ToolbarPosition = ToolbarPosition.Top,
    val tabStripPosition: TabStripPosition = TabStripPosition.Top,
    val switcherBarPosition: ToolbarPosition = ToolbarPosition.Bottom,
    val generalTabsColumns: Int = 2,
    val bottomNavBar: Boolean = true,
    val menuDensity: MenuDensity = MenuDensity.Medium,
    val oneHanded: Boolean = false,
    val mobileView: Boolean = true,
    val showTabStrip: Boolean = true,
    val hideToolbarOnScroll: Boolean = true,
    val hideStatusBar: Boolean = false,
    val restoreTabs: Boolean = true,
    val searchSuggestions: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val soundEffectsEnabled: Boolean = true,
    val scrollFeedbackEnabled: Boolean = false,
    val speedDialColumns: Int = 3,
    val speedDialStyle: SpeedDialStyle = SpeedDialStyle.IconAndTitle,
    val previewDefaultDelayMs: Long = 1_000L,
    val previewDomainDelaysJson: String = "{}",
    val maxWarmGroupTabs: Int = 15,
    val mangaTranslateEnabled: Boolean = false,
    val mangaTargetLang: MangaTargetLang = MangaTargetLang.Vietnamese,
    val mangaPronounStyle: MangaPronounStyle = MangaPronounStyle.Auto,
    val mangaEngineMode: MangaEngineMode = MangaEngineMode.Auto,
    val mangaGeminiApiKey: String = "",
    val mangaGeminiModel: MangaGeminiModel = MangaGeminiModel.FlashLite,
    val mangaCustomEndpoint: String = "",
    val mangaCustomModel: String = "",
    val mangaCustomPrompt: String = "",
    val mangaPretranslateNext: Boolean = true,
    val mangaTranslateNoBubble: Boolean = true,
    val mangaVisionContext: Boolean = true,
    val mangaCrossPageContext: Boolean = true,
    val mangaOnDeviceModel: MangaOnDeviceModel = MangaOnDeviceModel.Gemma4_E2B_Uncensored,
    val mangaOnDeviceVision: Boolean = false,
    val mangaPreferPcWhenOnline: Boolean = true,
    val globalDns1111Enabled: Boolean = false,
    val siteNetworkRulesJson: String = "{}",
    val driveSyncEnabled: Boolean = true,
    val driveSyncIntervalMinutes: Int = 30,
    val driveSyncWifiOnly: Boolean = false,
    val driveSyncPreviews: Boolean = true,
    val driveSyncMangaChapters: Boolean = false,
    val driveAutoDownloadMangaChapters: Boolean = false,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("settings")

private object Keys {
    val themeMode = stringPreferencesKey("theme_mode")
    val accent = stringPreferencesKey("accent")
    val appIcon = stringPreferencesKey("app_icon")
    val contrast = stringPreferencesKey("contrast")
    val corners = stringPreferencesKey("corners")
    val font = stringPreferencesKey("font")
    val textScale = stringPreferencesKey("text_scale")
    val toolbarPosition = stringPreferencesKey("toolbar_position")
    val tabStripPosition = stringPreferencesKey("tab_strip_position")
    val switcherBarPosition = stringPreferencesKey("switcher_bar_position")
    val generalTabsColumns = intPreferencesKey("general_tabs_columns")
    val bottomNavBar = booleanPreferencesKey("bottom_nav_bar")
    val menuDensity = stringPreferencesKey("menu_density")
    val oneHanded = booleanPreferencesKey("one_handed")
    val mobileView = booleanPreferencesKey("mobile_view")
    val showTabStrip = booleanPreferencesKey("show_tab_strip")
    val hideToolbarOnScroll = booleanPreferencesKey("hide_toolbar_on_scroll")
    val hideStatusBar = booleanPreferencesKey("hide_status_bar")
    val restoreTabs = booleanPreferencesKey("restore_tabs")
    val searchSuggestions = booleanPreferencesKey("search_suggestions")
    val adBlockEnabled = booleanPreferencesKey("ad_block_enabled")
    val hapticsEnabled = booleanPreferencesKey("haptics_enabled")
    val soundEffectsEnabled = booleanPreferencesKey("sound_effects_enabled")
    val scrollFeedbackEnabled = booleanPreferencesKey("scroll_feedback_enabled")
    val speedDialColumns = intPreferencesKey("speed_dial_columns")
    val speedDialStyle = stringPreferencesKey("speed_dial_style")
    val previewDefaultDelayMs = longPreferencesKey("preview_default_delay_ms")
    val previewDomainDelaysJson = stringPreferencesKey("preview_domain_delays_json")
    val maxWarmGroupTabs = intPreferencesKey("max_warm_group_tabs")
    val mangaTranslateEnabled = booleanPreferencesKey("manga_translate_enabled")
    val mangaTargetLang = stringPreferencesKey("manga_target_lang")
    val mangaPronounStyle = stringPreferencesKey("manga_pronoun_style")
    val mangaEngineMode = stringPreferencesKey("manga_engine_mode")
    val mangaGeminiApiKey = stringPreferencesKey("manga_gemini_api_key")
    val mangaGeminiModel = stringPreferencesKey("manga_gemini_model")
    val mangaCustomEndpoint = stringPreferencesKey("manga_custom_endpoint")
    val mangaCustomModel = stringPreferencesKey("manga_custom_model")
    val mangaCustomPrompt = stringPreferencesKey("manga_custom_prompt")
    val mangaPretranslateNext = booleanPreferencesKey("manga_pretranslate_next")
    val mangaTranslateNoBubble = booleanPreferencesKey("manga_translate_no_bubble")
    val mangaVisionContext = booleanPreferencesKey("manga_vision_context")
    val mangaCrossPageContext = booleanPreferencesKey("manga_cross_page_context")
    val mangaOnDeviceModel = stringPreferencesKey("manga_ondevice_model")
    val mangaOnDeviceVision = booleanPreferencesKey("manga_ondevice_vision")
    val mangaPreferPcWhenOnline = booleanPreferencesKey("manga_prefer_pc_when_online")
    val globalDns1111Enabled = booleanPreferencesKey("global_dns_1111_enabled")
    val siteNetworkRulesJson = stringPreferencesKey("site_network_rules_json")
    val driveSyncEnabled = booleanPreferencesKey("drive_sync_enabled")
    val driveSyncIntervalMinutes = intPreferencesKey("drive_sync_interval_minutes")
    val driveSyncWifiOnly = booleanPreferencesKey("drive_sync_wifi_only")
    val driveSyncPreviews = booleanPreferencesKey("drive_sync_previews")
    val driveSyncMangaChapters = booleanPreferencesKey("drive_sync_manga_chapters")
    val driveAutoDownloadMangaChapters = booleanPreferencesKey("drive_auto_download_manga_chapters")
    val defaultBrowserOffered = booleanPreferencesKey("default_browser_offered")
    val layoutV13Migrated = booleanPreferencesKey("layout_v13_migrated")
    val mangaV29DefaultMigrated = booleanPreferencesKey("manga_v29_gemma4_migrated")
}

private inline fun <reified T : Enum<T>> Preferences.enum(key: Preferences.Key<String>, fallback: T): T =
    enumValues<T>().find { it.name == this[key] } ?: fallback

class SettingsRepository(private val context: Context) {

    var onSettingsChanged: (() -> Unit)? = null

    val settings: Flow<BrowserSettings> = context.dataStore.data.map { p ->
        val defaults = BrowserSettings()
        val legacyShowStrip = p[Keys.showTabStrip] ?: defaults.showTabStrip
        val stripPos = if (p[Keys.tabStripPosition] != null) {
            p.enum(Keys.tabStripPosition, defaults.tabStripPosition)
        } else if (!legacyShowStrip) {
            TabStripPosition.Hidden
        } else {
            defaults.tabStripPosition
        }
        BrowserSettings(
            themeMode = p.enum(Keys.themeMode, defaults.themeMode),
            accent = p.enum(Keys.accent, defaults.accent),
            appIcon = p.enum(Keys.appIcon, defaults.appIcon),
            contrast = p.enum(Keys.contrast, defaults.contrast),
            corners = p.enum(Keys.corners, defaults.corners),
            font = p.enum(Keys.font, defaults.font),
            textScale = p.enum(Keys.textScale, defaults.textScale),
            toolbarPosition = p.enum(Keys.toolbarPosition, defaults.toolbarPosition),
            tabStripPosition = stripPos,
            switcherBarPosition = p.enum(Keys.switcherBarPosition, defaults.switcherBarPosition),
            generalTabsColumns = (p[Keys.generalTabsColumns] ?: defaults.generalTabsColumns).coerceIn(1, 8),
            bottomNavBar = p[Keys.bottomNavBar] ?: defaults.bottomNavBar,
            menuDensity = p.enum(Keys.menuDensity, defaults.menuDensity),
            oneHanded = p[Keys.oneHanded] ?: defaults.oneHanded,
            mobileView = p[Keys.mobileView] ?: defaults.mobileView,
            showTabStrip = stripPos != TabStripPosition.Hidden,
            hideToolbarOnScroll = p[Keys.hideToolbarOnScroll] ?: defaults.hideToolbarOnScroll,
            hideStatusBar = p[Keys.hideStatusBar] ?: defaults.hideStatusBar,
            restoreTabs = p[Keys.restoreTabs] ?: defaults.restoreTabs,
            searchSuggestions = p[Keys.searchSuggestions] ?: defaults.searchSuggestions,
            adBlockEnabled = p[Keys.adBlockEnabled] ?: defaults.adBlockEnabled,
            hapticsEnabled = p[Keys.hapticsEnabled] ?: defaults.hapticsEnabled,
            soundEffectsEnabled = p[Keys.soundEffectsEnabled] ?: defaults.soundEffectsEnabled,
            scrollFeedbackEnabled = p[Keys.scrollFeedbackEnabled] ?: defaults.scrollFeedbackEnabled,
            speedDialColumns = p[Keys.speedDialColumns] ?: defaults.speedDialColumns,
            speedDialStyle = p.enum(Keys.speedDialStyle, defaults.speedDialStyle),
            previewDefaultDelayMs = (p[Keys.previewDefaultDelayMs] ?: defaults.previewDefaultDelayMs).coerceIn(0L, 60_000L),
            previewDomainDelaysJson = p[Keys.previewDomainDelaysJson] ?: defaults.previewDomainDelaysJson,
            maxWarmGroupTabs = (p[Keys.maxWarmGroupTabs] ?: defaults.maxWarmGroupTabs).coerceIn(3, 30),
            mangaTranslateEnabled = p[Keys.mangaTranslateEnabled] ?: defaults.mangaTranslateEnabled,
            mangaTargetLang = p.enum(Keys.mangaTargetLang, defaults.mangaTargetLang),
            mangaPronounStyle = p.enum(Keys.mangaPronounStyle, defaults.mangaPronounStyle),
            mangaEngineMode = p.enum(Keys.mangaEngineMode, defaults.mangaEngineMode),
            mangaGeminiApiKey = p[Keys.mangaGeminiApiKey] ?: defaults.mangaGeminiApiKey,
            mangaGeminiModel = p.enum(Keys.mangaGeminiModel, defaults.mangaGeminiModel),
            mangaCustomEndpoint = p[Keys.mangaCustomEndpoint] ?: defaults.mangaCustomEndpoint,
            mangaCustomModel = p[Keys.mangaCustomModel] ?: defaults.mangaCustomModel,
            mangaCustomPrompt = p[Keys.mangaCustomPrompt] ?: defaults.mangaCustomPrompt,
            mangaPretranslateNext = p[Keys.mangaPretranslateNext] ?: defaults.mangaPretranslateNext,
            mangaTranslateNoBubble = p[Keys.mangaTranslateNoBubble] ?: defaults.mangaTranslateNoBubble,
            mangaVisionContext = p[Keys.mangaVisionContext] ?: defaults.mangaVisionContext,
            mangaCrossPageContext = p[Keys.mangaCrossPageContext] ?: defaults.mangaCrossPageContext,
            mangaOnDeviceModel = p.enum(Keys.mangaOnDeviceModel, defaults.mangaOnDeviceModel),
            mangaOnDeviceVision = p[Keys.mangaOnDeviceVision] ?: defaults.mangaOnDeviceVision,
            mangaPreferPcWhenOnline = p[Keys.mangaPreferPcWhenOnline] ?: defaults.mangaPreferPcWhenOnline,
            globalDns1111Enabled = p[Keys.globalDns1111Enabled] ?: defaults.globalDns1111Enabled,
            siteNetworkRulesJson = p[Keys.siteNetworkRulesJson] ?: defaults.siteNetworkRulesJson,
            driveSyncEnabled = p[Keys.driveSyncEnabled] ?: defaults.driveSyncEnabled,
            driveSyncIntervalMinutes = p[Keys.driveSyncIntervalMinutes] ?: defaults.driveSyncIntervalMinutes,
            driveSyncWifiOnly = p[Keys.driveSyncWifiOnly] ?: defaults.driveSyncWifiOnly,
            driveSyncPreviews = p[Keys.driveSyncPreviews] ?: defaults.driveSyncPreviews,
            driveSyncMangaChapters = p[Keys.driveSyncMangaChapters] ?: defaults.driveSyncMangaChapters,
            driveAutoDownloadMangaChapters = p[Keys.driveAutoDownloadMangaChapters] ?: defaults.driveAutoDownloadMangaChapters,
        )
    }

    val defaultBrowserOffered: Flow<Boolean> = context.dataStore.data.map { it[Keys.defaultBrowserOffered] ?: false }

    suspend fun markDefaultBrowserOffered() = put(Keys.defaultBrowserOffered, true)

    suspend fun ensureV13LayoutDefaults() {
        context.dataStore.edit { p ->
            if (p[Keys.layoutV13Migrated] != true) {
                p[Keys.toolbarPosition] = ToolbarPosition.Top.name
                p[Keys.tabStripPosition] = TabStripPosition.Top.name
                p[Keys.showTabStrip] = true
                p[Keys.bottomNavBar] = true
                p[Keys.layoutV13Migrated] = true
            }
            if (p[Keys.mangaV29DefaultMigrated] != true) {
                p[Keys.mangaOnDeviceModel] = MangaOnDeviceModel.Gemma4_E2B_Uncensored.name
                p[Keys.mangaOnDeviceVision] = false
                p[Keys.mangaV29DefaultMigrated] = true
            }
        }
    }

    suspend fun setThemeMode(value: ThemeMode) = put(Keys.themeMode, value)
    suspend fun setAccent(value: Accent) = put(Keys.accent, value)
    suspend fun setAppIcon(value: AppIcon) = put(Keys.appIcon, value)
    suspend fun setContrast(value: Contrast) = put(Keys.contrast, value)
    suspend fun setCorners(value: CornerStyle) = put(Keys.corners, value)
    suspend fun setFont(value: InterfaceFamily) = put(Keys.font, value)
    suspend fun setTextScale(value: TextScale) = put(Keys.textScale, value)
    suspend fun setToolbarPosition(value: ToolbarPosition) = put(Keys.toolbarPosition, value)
    suspend fun setTabStripPosition(value: TabStripPosition) {
        context.dataStore.edit {
            it[Keys.tabStripPosition] = value.name
            it[Keys.showTabStrip] = value != TabStripPosition.Hidden
        }
        onSettingsChanged?.invoke()
    }
    suspend fun setBottomNavBar(value: Boolean) = put(Keys.bottomNavBar, value)
    suspend fun setSwitcherBarPosition(value: ToolbarPosition) = put(Keys.switcherBarPosition, value)
    suspend fun setGeneralTabsColumns(value: Int) = put(Keys.generalTabsColumns, value.coerceIn(1, 8))
    suspend fun setMenuDensity(value: MenuDensity) = put(Keys.menuDensity, value)
    suspend fun setOneHanded(value: Boolean) = put(Keys.oneHanded, value)
    suspend fun setSpeedDialStyle(value: SpeedDialStyle) = put(Keys.speedDialStyle, value)
    suspend fun setSpeedDialColumns(value: Int) = put(Keys.speedDialColumns, value.coerceIn(SPEED_DIAL_COLUMNS))
    suspend fun setMobileView(value: Boolean) = put(Keys.mobileView, value)
    suspend fun setShowTabStrip(value: Boolean) = setTabStripPosition(if (value) TabStripPosition.Top else TabStripPosition.Hidden)
    suspend fun setHideToolbarOnScroll(value: Boolean) = put(Keys.hideToolbarOnScroll, value)
    suspend fun setHideStatusBar(value: Boolean) = put(Keys.hideStatusBar, value)
    suspend fun setRestoreTabs(value: Boolean) = put(Keys.restoreTabs, value)
    suspend fun setSearchSuggestions(value: Boolean) = put(Keys.searchSuggestions, value)
    suspend fun setAdBlockEnabled(value: Boolean) = put(Keys.adBlockEnabled, value)
    suspend fun setHapticsEnabled(value: Boolean) = put(Keys.hapticsEnabled, value)
    suspend fun setSoundEffectsEnabled(value: Boolean) = put(Keys.soundEffectsEnabled, value)
    suspend fun setScrollFeedbackEnabled(value: Boolean) = put(Keys.scrollFeedbackEnabled, value)
    suspend fun setPreviewDefaultDelayMs(value: Long) = put(Keys.previewDefaultDelayMs, value.coerceIn(0L, 60_000L))
    suspend fun setPreviewDomainDelaysJson(value: String) = put(Keys.previewDomainDelaysJson, value)
    suspend fun setMaxWarmGroupTabs(value: Int) = put(Keys.maxWarmGroupTabs, value.coerceIn(3, 30))
    suspend fun setMangaTranslateEnabled(value: Boolean) = put(Keys.mangaTranslateEnabled, value)
    suspend fun setMangaTargetLang(value: MangaTargetLang) = put(Keys.mangaTargetLang, value)
    suspend fun setMangaPronounStyle(value: MangaPronounStyle) = put(Keys.mangaPronounStyle, value)
    suspend fun setMangaEngineMode(value: MangaEngineMode) = put(Keys.mangaEngineMode, value)
    suspend fun setMangaGeminiApiKey(value: String) = put(Keys.mangaGeminiApiKey, value.trim())
    suspend fun setMangaGeminiModel(value: MangaGeminiModel) = put(Keys.mangaGeminiModel, value)
    suspend fun setMangaCustomEndpoint(value: String) = put(Keys.mangaCustomEndpoint, value.trim())
    suspend fun setMangaCustomModel(value: String) = put(Keys.mangaCustomModel, value.trim())
    suspend fun setMangaCustomPrompt(value: String) = put(Keys.mangaCustomPrompt, value.trim())
    suspend fun setMangaPretranslateNext(value: Boolean) = put(Keys.mangaPretranslateNext, value)
    suspend fun setMangaTranslateNoBubble(value: Boolean) = put(Keys.mangaTranslateNoBubble, value)
    suspend fun setMangaVisionContext(value: Boolean) = put(Keys.mangaVisionContext, value)
    suspend fun setMangaCrossPageContext(value: Boolean) = put(Keys.mangaCrossPageContext, value)
    suspend fun setMangaOnDeviceModel(value: MangaOnDeviceModel) = put(Keys.mangaOnDeviceModel, value)
    suspend fun setMangaOnDeviceVision(value: Boolean) = put(Keys.mangaOnDeviceVision, value)
    suspend fun setMangaPreferPcWhenOnline(value: Boolean) = put(Keys.mangaPreferPcWhenOnline, value)
    suspend fun setGlobalDns1111Enabled(value: Boolean) = put(Keys.globalDns1111Enabled, value)
    suspend fun setSiteNetworkRulesJson(value: String) = put(Keys.siteNetworkRulesJson, value)
    suspend fun setDriveSyncEnabled(value: Boolean) = put(Keys.driveSyncEnabled, value)
    suspend fun setDriveSyncIntervalMinutes(value: Int) = put(Keys.driveSyncIntervalMinutes, value)
    suspend fun setDriveSyncWifiOnly(value: Boolean) = put(Keys.driveSyncWifiOnly, value)
    suspend fun setDriveSyncPreviews(value: Boolean) = put(Keys.driveSyncPreviews, value)
    suspend fun setDriveSyncMangaChapters(value: Boolean) = put(Keys.driveSyncMangaChapters, value)
    suspend fun setDriveAutoDownloadMangaChapters(value: Boolean) = put(Keys.driveAutoDownloadMangaChapters, value)

    private suspend fun put(key: Preferences.Key<String>, value: Enum<*>) = put(key, value.name)

    private suspend fun <T> put(key: Preferences.Key<T>, value: T) {
        context.dataStore.edit { it[key] = value }
        if (key != Keys.defaultBrowserOffered &&
            key != Keys.driveSyncEnabled &&
            key != Keys.driveSyncIntervalMinutes &&
            key != Keys.driveSyncWifiOnly &&
            key != Keys.driveSyncPreviews &&
            key != Keys.driveSyncMangaChapters &&
            key != Keys.driveAutoDownloadMangaChapters
        ) {
            onSettingsChanged?.invoke()
        }
    }
}
