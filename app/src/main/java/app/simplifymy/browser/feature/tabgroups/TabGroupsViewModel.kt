package app.simplifymy.browser.feature.tabgroups

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.simplifymy.browser.Components
import app.simplifymy.browser.componentsFactory
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.SavedTabInGroup
import app.simplifymy.browser.core.database.TabGroupEntity
import app.simplifymy.browser.core.database.TabGroupSortMode
import app.simplifymy.browser.core.database.TabGroupSummary
import app.simplifymy.browser.core.importexport.ImportedTabGroup
import app.simplifymy.browser.core.previews.BadPreviewDetector
import app.simplifymy.browser.core.previews.BadPreviewMatch
import app.simplifymy.browser.core.previews.BadPreviewScanProgress
import app.simplifymy.browser.core.previews.HydrationProgress
import app.simplifymy.browser.core.tabgroups.GROUP_PALETTE
import app.simplifymy.browser.core.tabgroups.TabGroupRepository
import app.simplifymy.browser.core.tabgroups.TabGroupSorter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class TabGroupsViewModel(private val components: Components) : ViewModel() {

    private val repo = components.tabGroupRepository
    private val hydrator = components.previewHydrator

    val groups: StateFlow<List<TabGroupSummary>> = repo.groupSummaries
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _activeGroupId = MutableStateFlow<String?>(null)
    val activeGroupId: StateFlow<String?> = _activeGroupId.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val activeGroup: StateFlow<TabGroupEntity?> = _activeGroupId
        .flatMapLatest { id -> if (id == null) flowOf(null) else repo.observeGroup(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val activeTabs: StateFlow<List<SavedTabInGroup>> = combine(
        _activeGroupId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repo.observeTabsInGroup(id) },
        activeGroup,
        _searchQuery,
    ) { items, group, query ->
        val mode = group?.sortMode?.let { name -> TabGroupSortMode.entries.find { it.name == name } }
            ?: TabGroupSortMode.ADDED_DESC
        val sorted = TabGroupSorter.sort(items, mode)
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            sorted
        } else {
            sorted.filter {
                it.tab.title.lowercase().contains(q) ||
                    it.tab.domain.lowercase().contains(q) ||
                    it.tab.url.lowercase().contains(q)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val hydrationProgress: StateFlow<HydrationProgress> = hydrator.progress
    val renderQueue: StateFlow<List<SavedTabEntity>> = hydrator.renderQueue

    private val _badScanProgress = MutableStateFlow(BadPreviewScanProgress())
    val badScanProgress: StateFlow<BadPreviewScanProgress> = _badScanProgress.asStateFlow()

    private val _badScanResults = MutableStateFlow<List<BadPreviewMatch>?>(null)
    val badScanResults: StateFlow<List<BadPreviewMatch>?> = _badScanResults.asStateFlow()

    fun dismissBadScanResults() {
        _badScanResults.value = null
    }

    fun scanBadPreviews(groupId: String? = null) {
        if (_badScanProgress.value.scanning) return
        viewModelScope.launch {
            _badScanResults.value = null
            _badScanProgress.value = BadPreviewScanProgress(scanning = true, scanned = 0, total = 0)
            val tabs = if (groupId != null) {
                repo.getTabsInGroupSnapshot(groupId)
            } else {
                components.database.tabGroups().getAllSavedTabs()
            }
            val matches = BadPreviewDetector.scanExistingPreviews(
                tabs = tabs,
                previewStore = components.previewStore,
                onProgress = { scanned, total ->
                    _badScanProgress.value = BadPreviewScanProgress(scanning = true, scanned = scanned, total = total)
                },
            )
            _badScanProgress.value = BadPreviewScanProgress()
            _badScanResults.value = matches
        }
    }

    fun repairBadPreviews(matches: List<BadPreviewMatch>, rehydrateAfter: Boolean, onDone: (Int) -> Unit = {}) {
        _badScanResults.value = null
        if (matches.isEmpty()) {
            onDone(0)
            return
        }
        viewModelScope.launch {
            val dao = components.database.tabGroups()
            val tabs = matches.map { it.tab }
            tabs.forEach { tab ->
                components.previewStore.deleteSavedPreview(tab.previewKey)
                dao.updatePreviewMetadata(
                    tab.id,
                    app.simplifymy.browser.core.database.PreviewMode.NONE.name,
                    0L,
                    0f,
                )
            }
            if (rehydrateAfter) {
                hydrator.startLiveRenderQueue(tabs.map { it.copy(previewMode = app.simplifymy.browser.core.database.PreviewMode.NONE.name) }, onlyMissing = true)
            }
            onDone(tabs.size)
        }
    }

    fun selectGroup(groupId: String?) {
        _activeGroupId.value = groupId
        _searchQuery.value = ""
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun observeGroupIdsForUrl(url: String): Flow<List<String>> = repo.observeGroupIdsForUrl(url)

    fun observeTabsInGroup(groupId: String): Flow<List<SavedTabInGroup>> = repo.observeTabsInGroup(groupId)

    fun createGroup(name: String, colorArgb: Long = GROUP_PALETTE.first(), onCreated: ((TabGroupEntity) -> Unit)? = null) {
        viewModelScope.launch {
            val g = repo.createGroup(name, colorArgb)
            onCreated?.invoke(g)
        }
    }

    fun updateGroupInfo(groupId: String, name: String, colorArgb: Long, isPinned: Boolean) {
        viewModelScope.launch {
            repo.updateGroupInfo(groupId, name, colorArgb, isPinned)
            components.groupSessionTracker.updateGroupMeta(groupId, name, colorArgb)
        }
    }

    fun deleteGroup(groupId: String) {
        viewModelScope.launch {
            if (_activeGroupId.value == groupId) _activeGroupId.value = null
            components.groupSessionTracker.unbindGroup(groupId)
            components.appSessionState.clearGroup(groupId)
            repo.deleteGroup(groupId)
        }
    }

    fun setSortMode(groupId: String, mode: TabGroupSortMode) {
        viewModelScope.launch { repo.setGroupSortMode(groupId, mode) }
    }

    fun setGridColumns(groupId: String, columns: Int) {
        viewModelScope.launch { repo.setGroupGridColumns(groupId, columns) }
    }

    fun savePageToGroups(
        url: String,
        title: String,
        liveTabId: String?,
        selectedGroupIds: Set<String>,
        liveBitmap: Bitmap? = null,
        pinCurrentView: Boolean = false,
        onDone: ((SavedTabEntity) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            val saved = repo.savePageToGroups(url, title, liveTabId, selectedGroupIds, liveBitmap, pinCurrentView)
            onDone?.invoke(saved)
        }
    }

    fun addPageToGroup(
        url: String,
        title: String,
        liveTabId: String?,
        groupId: String,
        onDone: ((SavedTabEntity) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            val saved = repo.addPageToGroup(url, title, liveTabId, groupId)
            onDone?.invoke(saved)
        }
    }

    fun saveGeneralTabsToGroups(
        entries: List<Triple<String, String, String>>, // (liveTabId, url, title)
        targetGroupIds: Set<String>,
        bitmapProvider: (String) -> Bitmap?,
        onDone: ((Int) -> Unit)? = null,
    ) {
        if (entries.isEmpty() || targetGroupIds.isEmpty()) {
            onDone?.invoke(0)
            return
        }
        viewModelScope.launch {
            var savedCount = 0
            entries.forEach { (liveTabId, url, title) ->
                val bmp = bitmapProvider(liveTabId)
                runCatching {
                    repo.savePageToGroups(
                        url = url,
                        title = title.ifBlank { url },
                        liveTabId = liveTabId,
                        selectedGroupIds = targetGroupIds,
                        liveBitmap = bmp,
                        pinCurrentView = false,
                    )
                    savedCount++
                }
            }
            onDone?.invoke(savedCount)
        }
    }

    fun ensureSavedTab(url: String, title: String, liveTabId: String?, onDone: (SavedTabEntity) -> Unit) {
        viewModelScope.launch {
            val saved = repo.ensureSavedTab(url, title, liveTabId)
            onDone(saved)
        }
    }

    fun pinViewportPreview(savedTabId: String, bitmap: Bitmap, onDone: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            val ok = repo.pinViewportPreview(savedTabId, bitmap)
            onDone?.invoke(ok)
        }
    }

    fun saveCroppedPreview(
        savedTabId: String,
        source: Bitmap,
        leftNorm: Float,
        topNorm: Float,
        rightNorm: Float,
        bottomNorm: Float,
        onDone: ((Boolean) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            val ok = repo.saveCroppedPreview(savedTabId, source, leftNorm, topNorm, rightNorm, bottomNorm)
            onDone?.invoke(ok)
        }
    }

    fun saveCustomImage(savedTabId: String, uri: Uri, onDone: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            val ok = repo.saveCustomImage(savedTabId, uri)
            onDone?.invoke(ok)
        }
    }

    fun resetPreviewToAuto(savedTabId: String) {
        viewModelScope.launch { repo.resetPreviewToAuto(savedTabId) }
    }

    fun renameSavedTab(savedTabId: String, title: String) {
        viewModelScope.launch { repo.renameSavedTab(savedTabId, title) }
    }

    fun recordVisit(savedTabId: String, liveTabId: String?) {
        viewModelScope.launch { repo.recordVisit(savedTabId, liveTabId) }
    }

    fun moveTabs(savedTabIds: List<String>, fromGroupId: String, toGroupId: String, onDone: (() -> Unit)? = null) {
        viewModelScope.launch {
            repo.moveTabs(savedTabIds, fromGroupId, toGroupId)
            onDone?.invoke()
        }
    }

    fun addTabsToGroups(savedTabIds: List<String>, targetGroupIds: Collection<String>, onDone: (() -> Unit)? = null) {
        viewModelScope.launch {
            repo.addTabsToGroups(savedTabIds, targetGroupIds)
            onDone?.invoke()
        }
    }

    fun removeTabsFromGroup(groupId: String, savedTabIds: List<String>) {
        viewModelScope.launch { repo.removeTabsFromGroup(groupId, savedTabIds) }
    }

    fun deleteTabsEverywhere(savedTabIds: List<String>) {
        viewModelScope.launch { repo.deleteTabsEverywhere(savedTabIds) }
    }

    fun alignTranslatedTabToSource(
        groupId: String,
        savedTabId: String,
        onDone: (TabGroupRepository.AlignSingleResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = repo.alignTranslatedTabToSource(groupId, savedTabId, components.translatedChapterStore)
            onDone(result)
        }
    }

    fun alignTranslatedTabsToSources(
        groupId: String,
        savedTabIds: List<String>,
        onDone: (TabGroupRepository.AlignGroupResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = repo.alignTranslatedTabsToSources(groupId, savedTabIds, components.translatedChapterStore)
            onDone(result)
        }
    }

    fun alignAllTranslatedTabsInGroup(
        groupId: String,
        onDone: (TabGroupRepository.AlignGroupResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = repo.alignAllTranslatedTabsInGroup(groupId, components.translatedChapterStore)
            onDone(result)
        }
    }

    fun alignChapterToSourceInGroup(
        groupId: String,
        chapterId: String,
        onDone: (TabGroupRepository.AlignSingleResult) -> Unit,
    ) {
        viewModelScope.launch {
            val savedId = repo.findSavedTabIdByChapterId(groupId, chapterId)
            if (savedId == null) {
                onDone(TabGroupRepository.AlignSingleResult(TabGroupRepository.AlignSingleStatus.NOT_TRANSLATED, false))
                return@launch
            }
            val result = repo.alignTranslatedTabToSource(groupId, savedId, components.translatedChapterStore)
            onDone(result)
        }
    }

    fun startHydrateGroup(groupId: String, onlyMissing: Boolean = true) {
        viewModelScope.launch {
            val tabs = repo.getTabsInGroupSnapshot(groupId)
            hydrator.startLiveRenderQueue(tabs, onlyMissing = onlyMissing)
        }
    }

    fun startHydrateSingle(tab: SavedTabEntity) {
        hydrator.startLiveRenderQueue(listOf(tab), onlyMissing = false)
    }

    fun startHydrateSelected(tabs: List<SavedTabEntity>, onlyMissing: Boolean) {
        hydrator.startLiveRenderQueue(tabs, onlyMissing = onlyMissing)
    }

    fun rewriteTabsUrlPrefix(
        groupId: String,
        selectedIds: Set<String>?,
        oldPrefix: String,
        newPrefix: String,
        rehydrateAfter: Boolean,
        onDone: (Int) -> Unit,
    ) {
        viewModelScope.launch {
            val updated = repo.rewriteTabsUrlPrefix(groupId, selectedIds, oldPrefix, newPrefix, rehydrateAfter)
            if (rehydrateAfter && updated.isNotEmpty()) {
                hydrator.startLiveRenderQueue(updated, onlyMissing = false)
            }
            onDone(updated.size)
        }
    }

    fun startHydrateAll(onlyMissing: Boolean = true) {
        viewModelScope.launch {
            val targets = if (onlyMissing) {
                repo.getTabsNeedingPreview()
            } else {
                components.database.tabGroups().getAllSavedTabs()
            }
            hydrator.startLiveRenderQueue(targets, onlyMissing = onlyMissing)
        }
    }

    fun startHydrateMissing() = startHydrateAll(onlyMissing = true)

    fun togglePauseHydration() {
        hydrator.setPaused(!hydrator.isPaused())
    }

    fun cancelHydration() {
        hydrator.cancelAll()
    }

    fun importParsedGroups(groups: List<ImportedTabGroup>, onDone: (Int, Int) -> Unit) {
        viewModelScope.launch {
            val imported = repo.importGroups(groups)
            onDone(groups.count { it.tabs.isNotEmpty() }, imported.size)
        }
    }

    suspend fun exportGroupsJson(): String = repo.exportAllAsJson()

    suspend fun loadFullPreviewForCrop(previewKey: String): Bitmap? =
        components.previewStore.loadSavedPreviewFull(previewKey)

    companion object {
        val Factory = componentsFactory { TabGroupsViewModel(it) }
    }
}
