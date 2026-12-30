package app.simplifymy.browser.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.simplifymy.browser.Components
import app.simplifymy.browser.componentsFactory
import app.simplifymy.browser.core.backup.BackupCounts
import app.simplifymy.browser.core.history.HistoryPeriod
import app.simplifymy.browser.core.history.clear
import app.simplifymy.browser.core.manga.LocalLlamaServerManager
import app.simplifymy.browser.core.manga.ModelDownloadProgress
import app.simplifymy.browser.core.search.choices
import app.simplifymy.browser.core.search.selectSearchEngine
import app.simplifymy.browser.core.search.selectedId
import app.simplifymy.browser.core.settings.BrowserSettings
import app.simplifymy.browser.core.settings.MangaOnDeviceModel
import app.simplifymy.browser.core.settings.SettingsRepository
import app.simplifymy.browser.core.sync.DriveSyncUiState
import app.simplifymy.browser.ui.theme.AppIcon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.concept.engine.Engine
import mozilla.components.lib.state.ext.flow

sealed interface BackupResult {
    data class Exported(val counts: BackupCounts) : BackupResult
    data class Imported(val counts: BackupCounts) : BackupResult
    data object Failed : BackupResult
}

data class SearchEngines(val choices: List<SearchEngine> = emptyList(), val selectedId: String? = null)

class SettingsViewModel(private val components: Components) : ViewModel() {

    val settings: StateFlow<BrowserSettings> =
        components.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, BrowserSettings())

    val searchEngines: StateFlow<SearchEngines> = components.store.flow()
        .map { SearchEngines(it.search.choices, it.search.selectedId) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchEngines())

    private val _backup = MutableStateFlow<BackupResult?>(null)
    val backup: StateFlow<BackupResult?> = _backup.asStateFlow()

    fun export(uri: Uri) = runBackup { BackupResult.Exported(components.backup.exportFullJson(uri)) }

    fun exportFullZip(uri: Uri) = runBackup { BackupResult.Exported(components.backup.exportFullZip(uri)) }

    fun exportNetscapeHtml(uri: Uri) = runBackup { BackupResult.Exported(components.backup.exportNetscapeHtml(uri)) }

    fun import(uri: Uri) = runBackup { BackupResult.Imported(components.backup.import(uri)) }

    fun backupShown() {
        _backup.value = null
    }

    private fun runBackup(block: suspend () -> BackupResult) {
        viewModelScope.launch { _backup.value = runCatching { block() }.getOrDefault(BackupResult.Failed) }
    }

    fun setAppIcon(icon: AppIcon) {
        update { setAppIcon(icon) }
        components.appIcons.request(icon)
    }

    fun update(change: suspend SettingsRepository.() -> Unit) {
        viewModelScope.launch { components.settings.change() }
    }

    fun selectSearchEngine(engine: SearchEngine) = components.store.selectSearchEngine(engine)

    fun clearMangaCache(): Int = components.mangaTranslator.clearCache()

    val mangaDownloadProgress: StateFlow<ModelDownloadProgress> =
        components.mangaTranslator.modelManager.downloadProgress

    val mangaModelsVersion: StateFlow<Int> =
        components.mangaTranslator.modelManager.installedVersion

    val mangaServerState: StateFlow<LocalLlamaServerManager.ServerRunState> =
        components.mangaTranslator.serverState

    val driveSyncState: StateFlow<DriveSyncUiState> =
        components.driveSyncManager.uiState

    fun driveClientId(): String = components.driveSyncManager.tokenStore.getClientId()

    fun driveClientSecret(): String = components.driveSyncManager.tokenStore.getClientSecret()

    fun driveShareConfigJson(): String = components.driveSyncManager.getShareConfigJson()

    fun saveDriveOAuthConfig(clientId: String, clientSecret: String) {
        components.driveSyncManager.saveOAuthConfig(clientId, clientSecret)
    }

    fun importDriveOAuthJson(raw: String): Boolean =
        components.driveSyncManager.importOAuthConfigJson(raw)

    fun startDriveSignIn(onOpenAuthUrl: (String) -> Unit, onComplete: (Boolean, String) -> Unit) {
        components.driveSyncManager.startSignIn(onOpenAuthUrl, onComplete)
    }

    fun cancelDriveSignIn() {
        components.driveSyncManager.cancelSignIn()
    }

    fun triggerDriveSyncNow(onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = components.driveSyncManager.syncNow(reason = "manual_settings")
            onDone(ok)
        }
    }

    fun signOutDrive(onDone: () -> Unit) {
        viewModelScope.launch {
            components.driveSyncManager.signOut()
            onDone()
        }
    }

    fun unloadMangaAi() {
        viewModelScope.launch {
            components.settings.setMangaTranslateEnabled(false)
            components.mangaTranslator.unloadAiNow()
        }
    }

    fun isMangaOnDeviceReady(preset: MangaOnDeviceModel): Boolean =
        components.mangaTranslator.modelManager.isReady(preset)

    fun isMangaOcrInstalled(): Boolean =
        components.mangaTranslator.modelManager.isOcrPackInstalled()

    fun isMangaMmprojInstalled(preset: MangaOnDeviceModel): Boolean =
        components.mangaTranslator.modelManager.isMmprojInstalled(preset)

    fun mangaModelsSizeMb(): Long =
        components.mangaTranslator.modelManager.installedSizeBytes() / (1024L * 1024L)

    fun startMangaModelDownload(preset: MangaOnDeviceModel, includeVision: Boolean) {
        components.mangaTranslator.modelManager.startDownload(
            scope = components.scope,
            preset = preset,
            includeVision = includeVision,
        )
    }

    fun cancelMangaModelDownload() {
        components.mangaTranslator.modelManager.cancelDownload()
    }

    fun deleteMangaModels() {
        viewModelScope.launch {
            components.mangaTranslator.localLlama.stop()
            components.mangaTranslator.modelManager.deleteAllModels()
            components.mangaTranslator.clearCache()
        }
    }

    fun clearData(history: HistoryPeriod?, siteData: Boolean, cache: Boolean) {
        viewModelScope.launch {
            history?.let { components.history.clear(it) }
            val types = listOfNotNull(
                Engine.BrowsingData.ALL_SITE_DATA.takeIf { siteData },
                Engine.BrowsingData.ALL_CACHES.takeIf { cache },
            )
            if (types.isNotEmpty()) components.engine.clearData(Engine.BrowsingData.select(*types.toIntArray()))
        }
    }

    companion object {
        val Factory = componentsFactory { SettingsViewModel(it) }
    }
}
