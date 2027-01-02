package app.simplifymy.browser.core.tabgroups

import android.graphics.Bitmap
import android.net.Uri
import app.simplifymy.browser.core.database.PreviewMode
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.SavedTabInGroup
import app.simplifymy.browser.core.database.TabGroupDao
import app.simplifymy.browser.core.database.TabGroupEntity
import app.simplifymy.browser.core.database.TabGroupMembershipEntity
import app.simplifymy.browser.core.database.TabGroupSortMode
import app.simplifymy.browser.core.database.TabGroupSummary
import app.simplifymy.browser.core.importexport.ImportedTabGroup
import app.simplifymy.browser.core.manga.TranslatedChapterStore
import app.simplifymy.browser.core.previews.PermanentPreviewStore
import app.simplifymy.browser.core.previews.PreviewHydrator
import app.simplifymy.browser.core.previews.PreviewOverwritePolicy
import app.simplifymy.browser.core.sync.SyncGroup
import app.simplifymy.browser.core.sync.SyncMembership
import app.simplifymy.browser.core.sync.SyncSavedTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

val GROUP_PALETTE = listOf(
    0xFF6E8BFFL, // Indigo
    0xFF5FBF8FL, // Jade
    0xFFE0A458L, // Amber
    0xFFD96A8BL, // Rose
    0xFFA98BFFL, // Violet
    0xFF4ECDC4L, // Teal
    0xFFFF7A59L, // Coral
    0xFF64B5F6L, // Sky
)

class TabGroupRepository(
    private val dao: TabGroupDao,
    val previewStore: PermanentPreviewStore,
    val hydrator: PreviewHydrator,
) {
    enum class AlignSingleStatus {
        MOVED,
        ALREADY_ADJACENT,
        SOURCE_NOT_FOUND,
        NOT_TRANSLATED,
    }

    data class AlignSingleResult(
        val status: AlignSingleStatus,
        val nonPositionalSort: Boolean,
    )

    data class AlignGroupResult(
        val movedCount: Int,
        val alreadyAlignedCount: Int,
        val unmatchedCount: Int,
        val totalTranslated: Int,
        val nonPositionalSort: Boolean,
    )

    var onSavedTabsDeleted: ((List<SavedTabEntity>) -> Unit)? = null
    var onLocalDataChanged: (() -> Unit)? = null
    var onGroupDeleted: ((groupId: String) -> Unit)? = null
    var onMembershipsRemoved: ((groupId: String, normalizedUrls: List<String>) -> Unit)? = null

    suspend fun exportSyncSnapshot(): Triple<List<SyncGroup>, List<SyncSavedTab>, List<SyncMembership>> =
        withContext(Dispatchers.IO) {
            val groups = dao.getAllGroups().map { g ->
                SyncGroup(
                    id = g.id,
                    name = g.name,
                    colorArgb = g.colorArgb,
                    iconKey = g.iconKey,
                    sortOrder = g.sortOrder,
                    sortMode = g.sortMode,
                    gridColumns = g.gridColumns,
                    isPinned = g.isPinned,
                    createdAt = g.createdAt,
                    updatedAt = g.updatedAt,
                )
            }
            val tabs = dao.getAllSavedTabs()
            val tabNormById = tabs.associate { it.id to it.normalizedUrl }
            val syncTabs = tabs.map { t ->
                SyncSavedTab(
                    id = t.id,
                    url = t.url,
                    normalizedUrl = t.normalizedUrl,
                    title = t.title,
                    domain = t.domain,
                    previewKey = t.previewKey,
                    previewMode = t.previewMode,
                    previewUpdatedAt = t.previewUpdatedAt,
                    previewScrollY = t.previewScrollY,
                    addedAt = t.addedAt,
                    lastVisitedAt = t.lastVisitedAt,
                    visitCount = t.visitCount,
                )
            }
            val memberships = dao.observeAllMemberships().first().mapNotNull { m ->
                val norm = tabNormById[m.savedTabId] ?: return@mapNotNull null
                SyncMembership(
                    groupId = m.groupId,
                    normalizedUrl = norm,
                    position = m.position,
                    addedToGroupAt = m.addedToGroupAt,
                )
            }
            Triple(groups, syncTabs, memberships)
        }

    suspend fun applySyncedSnapshot(
        groups: List<SyncGroup>,
        tabs: List<SyncSavedTab>,
        memberships: List<SyncMembership>,
    ) = withContext(Dispatchers.IO) {
        val localGroups = dao.getAllGroups()
        val localGroupsById = localGroups.associateBy { it.id }
        val desiredGroupIds = groups.map { it.id }.toSet()
        val groupsToDelete = localGroups.filter { it.id !in desiredGroupIds }.map { it.id }
        val groupsToInsert = ArrayList<TabGroupEntity>()
        val groupsToUpdate = ArrayList<TabGroupEntity>()
        for (g in groups) {
            val desired = TabGroupEntity(
                id = g.id,
                name = g.name,
                colorArgb = g.colorArgb,
                iconKey = g.iconKey,
                sortOrder = g.sortOrder,
                sortMode = g.sortMode,
                gridColumns = g.gridColumns,
                isPinned = g.isPinned,
                createdAt = g.createdAt,
                updatedAt = g.updatedAt,
            )
            val existing = localGroupsById[g.id]
            if (existing == null) {
                groupsToInsert += desired
            } else if (existing != desired) {
                groupsToUpdate += desired
            }
        }

        // Upsert saved tabs by normalizedUrl (preserving existing local IDs to avoid breaking live tabs)
        val existingTabsByNorm = dao.getAllSavedTabs().associateBy { it.normalizedUrl }.toMutableMap()
        val resolvedIdByNorm = HashMap<String, String>()
        val tabsToInsert = ArrayList<SavedTabEntity>()
        val tabsToUpdate = ArrayList<SavedTabEntity>()
        for (t in tabs) {
            val existing = existingTabsByNorm[t.normalizedUrl]
            if (existing != null) {
                val updated = existing.copy(
                    url = t.url,
                    title = t.title,
                    domain = t.domain,
                    previewKey = t.previewKey.ifBlank { existing.previewKey },
                    previewMode = t.previewMode,
                    previewUpdatedAt = t.previewUpdatedAt,
                    previewScrollY = t.previewScrollY,
                    addedAt = if (t.addedAt > 0L) t.addedAt else existing.addedAt,
                    lastVisitedAt = maxOf(existing.lastVisitedAt, t.lastVisitedAt),
                    visitCount = maxOf(existing.visitCount, t.visitCount),
                )
                if (updated != existing) tabsToUpdate += updated
                resolvedIdByNorm[t.normalizedUrl] = existing.id
            } else {
                val newId = t.id.ifBlank { "t_${UUID.randomUUID().toString().take(12)}" }
                val entity = SavedTabEntity(
                    id = newId,
                    url = t.url,
                    normalizedUrl = t.normalizedUrl,
                    title = t.title,
                    domain = t.domain,
                    previewKey = t.previewKey.ifBlank { PermanentPreviewStore.previewKeyFor(t.normalizedUrl) },
                    previewMode = t.previewMode,
                    previewUpdatedAt = t.previewUpdatedAt,
                    previewScrollY = t.previewScrollY,
                    addedAt = if (t.addedAt > 0L) t.addedAt else System.currentTimeMillis(),
                    lastVisitedAt = t.lastVisitedAt,
                    visitCount = t.visitCount.coerceAtLeast(1),
                )
                tabsToInsert += entity
                existingTabsByNorm[t.normalizedUrl] = entity
                resolvedIdByNorm[t.normalizedUrl] = newId
            }
        }

        // Reconcile memberships per group inside a single atomic transaction
        val desiredByGroup = memberships.groupBy { it.groupId }
        val localByGroup = dao.observeAllMemberships().first().groupBy { it.groupId }
        val membershipDeletes = ArrayList<TabGroupMembershipEntity>()
        val membershipsToInsert = ArrayList<TabGroupMembershipEntity>()
        val membershipOrderUpdates = ArrayList<TabGroupMembershipEntity>()

        for (g in groups) {
            val desired = desiredByGroup[g.id].orEmpty()
            val desiredTabIds = desired.mapNotNull { resolvedIdByNorm[it.normalizedUrl] }.toSet()
            val current = localByGroup[g.id].orEmpty()
            current.filter { it.savedTabId !in desiredTabIds }.forEach { membershipDeletes += it }
            val currentByTabId = current.associateBy { it.savedTabId }
            for (m in desired) {
                val sid = resolvedIdByNorm[m.normalizedUrl] ?: continue
                val cur = currentByTabId[sid]
                if (cur == null) {
                    membershipsToInsert += TabGroupMembershipEntity(g.id, sid, m.position, m.addedToGroupAt)
                } else if (cur.position != m.position || cur.addedToGroupAt != m.addedToGroupAt) {
                    membershipOrderUpdates += TabGroupMembershipEntity(g.id, sid, m.position, m.addedToGroupAt)
                }
            }
        }

        dao.applySyncedBatch(
            groupsToDelete = groupsToDelete,
            groupsToInsert = groupsToInsert,
            groupsToUpdate = groupsToUpdate,
            tabsToInsert = tabsToInsert,
            tabsToUpdate = tabsToUpdate,
            membershipDeletes = membershipDeletes,
            membershipsToInsert = membershipsToInsert,
            membershipOrderUpdates = membershipOrderUpdates,
        )
    }
    val groupSummaries: Flow<List<TabGroupSummary>> = combine(
        dao.observeGroups(),
        dao.observeAllMemberships(),
        dao.observeAllSavedTabs(),
    ) { groups, memberships, savedTabs ->
        val tabMap = savedTabs.associateBy { it.id }
        val membersByGroup = memberships.groupBy { it.groupId }
        groups.map { group ->
            val orderedMembers = membersByGroup[group.id]
                .orEmpty()
                .sortedWith(compareBy<TabGroupMembershipEntity> { it.position }.thenByDescending { it.addedToGroupAt })
            val previewKeys = orderedMembers.mapNotNull { tabMap[it.savedTabId] }
                .filter { it.parsedPreviewMode.hasPreview }
                .take(4)
                .map { it.previewKey }
            TabGroupSummary(
                group = group,
                tabCount = orderedMembers.size,
                previewKeys = previewKeys,
            )
        }
    }

    fun observeGroup(groupId: String): Flow<TabGroupEntity?> = dao.observeGroup(groupId)

    fun observeTabsInGroup(groupId: String): Flow<List<SavedTabInGroup>> = dao.observeTabsInGroup(groupId)

    fun observeTranslatedTabs(): Flow<List<SavedTabInGroup>> = dao.observeAllTranslatedTabs()

    fun observeAllMemberships(): Flow<List<TabGroupMembershipEntity>> = dao.observeAllMemberships()

    fun observeAllGroups(): Flow<List<TabGroupEntity>> = dao.observeGroups()

    fun observeGroupIdsForUrl(url: String): Flow<List<String>> {
        val norm = UrlNormalizer.normalize(url)
        return if (norm.isEmpty()) flowOf(emptyList()) else dao.observeGroupIdsForUrl(norm)
    }

    suspend fun createGroup(name: String, colorArgb: Long = GROUP_PALETTE.first(), isPinned: Boolean = false): TabGroupEntity {
        val cleanName = name.trim().ifBlank { "New Group" }
        val group = TabGroupEntity(
            id = "g_${UUID.randomUUID().toString().take(12)}",
            name = cleanName,
            colorArgb = colorArgb,
            sortOrder = dao.nextGroupSortOrder(),
            isPinned = isPinned,
        )
        dao.upsertGroup(group)
        onLocalDataChanged?.invoke()
        return group
    }

    suspend fun updateGroupInfo(groupId: String, name: String, colorArgb: Long, isPinned: Boolean) {
        dao.updateGroupInfo(groupId, name.trim().ifBlank { "Untitled Group" }, colorArgb, isPinned)
        onLocalDataChanged?.invoke()
    }

    suspend fun setGroupSortMode(groupId: String, sortMode: TabGroupSortMode) {
        dao.updateGroupSortMode(groupId, sortMode.name)
        onLocalDataChanged?.invoke()
    }

    suspend fun setGroupGridColumns(groupId: String, columns: Int) {
        dao.updateGroupGridColumns(groupId, columns.coerceIn(PinchGridMath.MIN_COLUMNS, PinchGridMath.MAX_COLUMNS))
    }

    suspend fun deleteGroup(groupId: String) {
        val candidates = dao.getTabsInGroup(groupId).map { it.tab }
        dao.deleteGroupAndPrune(groupId)
        val deleted = candidates.filter { dao.findSavedTabById(it.id) == null }
        if (deleted.isNotEmpty()) onSavedTabsDeleted?.invoke(deleted)
        onGroupDeleted?.invoke(groupId)
    }

    suspend fun ensureSavedTab(url: String, title: String, liveTabId: String? = null): SavedTabEntity {
        val norm = UrlNormalizer.normalize(url)
        val existing = dao.findSavedTabByNormalizedUrl(norm)
        val now = System.currentTimeMillis()
        if (existing != null) {
            val updated = existing.copy(
                title = title.trim().ifBlank { existing.title.ifBlank { existing.domain } },
                liveTabId = liveTabId ?: existing.liveTabId,
                lastVisitedAt = now,
            )
            if (updated != existing) dao.updateSavedTab(updated)
            return updated
        }
        val domain = UrlNormalizer.domainOf(url)
        val created = SavedTabEntity(
            id = "t_${UUID.randomUUID().toString().take(12)}",
            url = url.trim(),
            normalizedUrl = norm,
            title = title.trim().ifBlank { domain.ifBlank { url } },
            domain = domain,
            liveTabId = liveTabId,
            previewKey = PermanentPreviewStore.previewKeyFor(norm),
            previewMode = PreviewMode.NONE.name,
            addedAt = now,
            lastVisitedAt = now,
        )
        val rowId = dao.insertSavedTabIgnore(created)
        if (rowId == -1L) {
            val winner = dao.findSavedTabByNormalizedUrl(norm)
            if (winner != null) {
                val updated = winner.copy(
                    title = created.title.ifBlank { winner.title },
                    liveTabId = liveTabId ?: winner.liveTabId,
                    lastVisitedAt = now,
                )
                if (updated != winner) dao.updateSavedTab(updated)
                return updated
            }
        }
        return created
    }

    /**
     * Quick-save current page into multiple Tab Groups simultaneously.
     * Immediately captures/copies preview so it appears in ALL selected groups.
     */
    suspend fun savePageToGroups(
        url: String,
        title: String,
        liveTabId: String?,
        selectedGroupIds: Set<String>,
        liveBitmap: Bitmap? = null,
        pinCurrentView: Boolean = false,
    ): SavedTabEntity {
        val saved = ensureSavedTab(url, title, liveTabId)
        if (liveBitmap != null && !liveBitmap.isRecycled) {
            val mode = if (pinCurrentView) PreviewMode.PINNED_VIEWPORT else PreviewMode.AUTO_VIEWPORT
            if (pinCurrentView || PreviewOverwritePolicy.canAutoOverwrite(saved.parsedPreviewMode)) {
                if (previewStore.saveTabPreview(saved.previewKey, liveBitmap)) {
                    dao.updatePreviewMetadata(saved.id, mode.name, System.currentTimeMillis(), 0f)
                }
            }
        } else if (liveTabId != null && PreviewOverwritePolicy.canAutoOverwrite(saved.parsedPreviewMode)) {
            if (previewStore.copyLiveToSaved(liveTabId, saved.previewKey)) {
                dao.updatePreviewMetadata(saved.id, PreviewMode.AUTO_VIEWPORT.name, System.currentTimeMillis(), 0f)
            }
        }
        dao.setTabGroups(saved.id, selectedGroupIds)
        if (selectedGroupIds.isEmpty()) {
            dao.pruneOrphanedTabs()
            if (dao.findSavedTabById(saved.id) == null) {
                onSavedTabsDeleted?.invoke(listOf(saved))
            }
        }
        onLocalDataChanged?.invoke()
        return dao.findSavedTabById(saved.id) ?: saved
    }

    /**
     * Additive save: ensures [url] is linked inside [groupId] WITHOUT removing memberships from
     * any other Tab Group (safe for auto-saving newly opened tabs inside a group).
     */
    suspend fun addPageToGroup(
        url: String,
        title: String,
        liveTabId: String?,
        groupId: String,
    ): SavedTabEntity = withContext(Dispatchers.IO) {
        val saved = ensureSavedTab(url, title, liveTabId)
        val existingGroups = dao.getGroupIdsForTab(saved.id)
        if (groupId !in existingGroups) {
            val pos = dao.nextMemberPosition(groupId)
            dao.insertMembership(
                TabGroupMembershipEntity(
                    groupId = groupId,
                    savedTabId = saved.id,
                    position = pos,
                    addedToGroupAt = System.currentTimeMillis(),
                ),
            )
            dao.touchGroup(groupId)
        }
        if (liveTabId != null && PreviewOverwritePolicy.canAutoOverwrite(saved.parsedPreviewMode)) {
            if (previewStore.copyLiveToSaved(liveTabId, saved.previewKey)) {
                dao.updatePreviewMetadata(saved.id, PreviewMode.AUTO_VIEWPORT.name, System.currentTimeMillis(), 0f)
            }
        }
        onLocalDataChanged?.invoke()
        dao.findSavedTabById(saved.id) ?: saved
    }

    /**
     * Saves a tab into [targetGroupId] positioned IMMEDIATELY adjacent to the source tab
     * (by explicit [sourceSavedTabId], matching normalized URL, or matching manga series key)
     * across `ADDED_ASC` (Oldest), `ADDED_DESC` (Newest), and `MANUAL` sort modes.
     */
    suspend fun savePageAdjacentToSource(
        url: String,
        title: String,
        targetGroupId: String,
        sourceSavedTabId: String?,
        sourceUrl: String?,
    ): SavedTabEntity {
        val saved = ensureSavedTab(url, title, null)
        val groupTabs = dao.getTabsInGroup(targetGroupId)
        val anchorId = TabGroupAdjacentPlanner.findAnchorTabId(
            groupTabs = groupTabs,
            excludeSavedTabId = saved.id,
            sourceSavedTabId = sourceSavedTabId,
            sourceUrl = sourceUrl,
            translatedTitle = title,
        )
        if (anchorId != null) {
            val group = dao.getGroup(targetGroupId)
            val sortMode = TabGroupSortMode.entries.find { it.name == group?.sortMode } ?: TabGroupSortMode.ADDED_DESC
            dao.insertMembershipAdjacentTo(targetGroupId, saved.id, anchorId, sortMode)
        } else {
            dao.setTabGroups(saved.id, setOf(targetGroupId))
        }
        onLocalDataChanged?.invoke()
        return dao.findSavedTabById(saved.id) ?: saved
    }

    suspend fun handleAutoCapturedThumbnail(url: String, liveTabId: String, bitmap: Bitmap) {
        // Always persist live tab preview permanently (so even ungrouped open tabs keep previews across restarts).
        previewStore.saveLivePreview(liveTabId, bitmap)
        val norm = UrlNormalizer.normalize(url)
        val saved = dao.findSavedTabByNormalizedUrl(norm) ?: dao.findSavedTabByLiveTabId(liveTabId) ?: return
        if (PreviewOverwritePolicy.canAutoOverwrite(saved.parsedPreviewMode)) {
            if (previewStore.saveTabPreview(saved.previewKey, bitmap)) {
                dao.updatePreviewMetadata(saved.id, PreviewMode.AUTO_VIEWPORT.name, System.currentTimeMillis(), 0f)
            }
        }
    }

    suspend fun pinViewportPreview(savedTabId: String, bitmap: Bitmap, scrollY: Float = 0f): Boolean {
        val saved = dao.findSavedTabById(savedTabId) ?: return false
        val ok = previewStore.saveTabPreview(saved.previewKey, bitmap)
        if (ok) {
            dao.updatePreviewMetadata(saved.id, PreviewMode.PINNED_VIEWPORT.name, System.currentTimeMillis(), scrollY)
            onLocalDataChanged?.invoke()
        }
        return ok
    }

    suspend fun saveCroppedPreview(
        savedTabId: String,
        source: Bitmap,
        leftNorm: Float,
        topNorm: Float,
        rightNorm: Float,
        bottomNorm: Float,
    ): Boolean {
        val saved = dao.findSavedTabById(savedTabId) ?: return false
        val ok = previewStore.saveCroppedPreview(saved.previewKey, source, leftNorm, topNorm, rightNorm, bottomNorm)
        if (ok) {
            dao.updatePreviewMetadata(saved.id, PreviewMode.CUSTOM_CROP.name, System.currentTimeMillis(), 0f)
            onLocalDataChanged?.invoke()
        }
        return ok
    }

    suspend fun saveCustomImage(savedTabId: String, uri: Uri): Boolean {
        val saved = dao.findSavedTabById(savedTabId) ?: return false
        val ok = previewStore.saveCustomImageFromUri(saved.previewKey, uri)
        if (ok) {
            dao.updatePreviewMetadata(saved.id, PreviewMode.CUSTOM_IMAGE.name, System.currentTimeMillis(), 0f)
            onLocalDataChanged?.invoke()
        }
        return ok
    }

    suspend fun resetPreviewToAuto(savedTabId: String) {
        val saved = dao.findSavedTabById(savedTabId) ?: return
        dao.updatePreviewMetadata(saved.id, PreviewMode.AUTO_VIEWPORT.name, System.currentTimeMillis(), 0f)
    }

    suspend fun renameSavedTab(savedTabId: String, title: String) {
        val clean = title.trim()
        if (clean.isNotEmpty()) {
            dao.updateTabTitle(savedTabId, clean)
            onLocalDataChanged?.invoke()
        }
    }

    suspend fun recordVisit(savedTabId: String, liveTabId: String?) {
        dao.recordTabVisit(savedTabId, System.currentTimeMillis())
        if (liveTabId != null) dao.updateLiveTabId(savedTabId, liveTabId)
    }

    suspend fun moveTabs(savedTabIds: List<String>, fromGroupId: String, toGroupId: String) {
        val movedNorms = savedTabIds.mapNotNull { dao.findSavedTabById(it)?.normalizedUrl }
        dao.moveTabs(savedTabIds, fromGroupId, toGroupId)
        if (movedNorms.isNotEmpty()) onMembershipsRemoved?.invoke(fromGroupId, movedNorms)
        onLocalDataChanged?.invoke()
    }

    suspend fun addTabsToGroups(savedTabIds: List<String>, targetGroupIds: Collection<String>) {
        dao.addTabsToGroups(savedTabIds, targetGroupIds)
        onLocalDataChanged?.invoke()
    }

    suspend fun removeTabsFromGroup(groupId: String, savedTabIds: List<String>) {
        val candidates = savedTabIds.mapNotNull { dao.findSavedTabById(it) }
        dao.removeTabsFromGroup(groupId, savedTabIds)
        val deleted = candidates.filter { dao.findSavedTabById(it.id) == null }
        if (deleted.isNotEmpty()) onSavedTabsDeleted?.invoke(deleted)
        val removedNorms = candidates.map { it.normalizedUrl }
        if (removedNorms.isNotEmpty()) onMembershipsRemoved?.invoke(groupId, removedNorms)
        onLocalDataChanged?.invoke()
    }

    suspend fun deleteTabsEverywhere(savedTabIds: List<String>) {
        val candidates = savedTabIds.mapNotNull { dao.findSavedTabById(it) }
        val membershipsByTab = candidates.associate { it.id to dao.getGroupIdsForTab(it.id) }
        dao.deleteTabsEverywhere(savedTabIds)
        if (candidates.isNotEmpty()) onSavedTabsDeleted?.invoke(candidates)
        val removedByGroup = HashMap<String, MutableList<String>>()
        for (tab in candidates) {
            for (gid in membershipsByTab[tab.id].orEmpty()) {
                removedByGroup.getOrPut(gid) { mutableListOf() }.add(tab.normalizedUrl)
            }
        }
        for ((gid, norms) in removedByGroup) {
            onMembershipsRemoved?.invoke(gid, norms)
        }
        onLocalDataChanged?.invoke()
    }

    suspend fun reorderTabsInGroup(groupId: String, orderedTabIds: List<String>) {
        dao.reorderTabsInGroup(groupId, orderedTabIds)
    }

    suspend fun findSavedTabIdByChapterId(groupId: String, chapterId: String): String? = withContext(Dispatchers.IO) {
        val norm = UrlNormalizer.normalize(TranslatedChapterStore.chapterUrl(chapterId))
        dao.getTabsInGroup(groupId).firstOrNull { it.tab.normalizedUrl == norm }?.tab?.id
    }

    suspend fun alignTranslatedTabToSource(
        groupId: String,
        savedTabId: String,
        chapterStore: TranslatedChapterStore,
    ): AlignSingleResult = withContext(Dispatchers.IO) {
        val members = dao.getTabsInGroup(groupId)
        val group = dao.getGroup(groupId)
        val sortMode = TabGroupSortMode.entries.find { it.name == group?.sortMode } ?: TabGroupSortMode.ADDED_DESC
        val nonPositionalSort = !TabGroupAdjacentPlanner.isPositionalSort(sortMode)

        val target = members.firstOrNull { it.tab.id == savedTabId }
            ?: return@withContext AlignSingleResult(AlignSingleStatus.NOT_TRANSLATED, nonPositionalSort)
        val chapterId = TranslatedChapterStore.extractChapterId(target.tab.url)
            ?: return@withContext AlignSingleResult(AlignSingleStatus.NOT_TRANSLATED, nonPositionalSort)

        val meta = chapterStore.loadMeta(chapterId)
        val anchorId = TabGroupAdjacentPlanner.findAnchorTabId(
            groupTabs = members,
            excludeSavedTabId = savedTabId,
            sourceSavedTabId = meta?.sourceSavedTabId?.takeIf { it.isNotBlank() },
            sourceUrl = meta?.sourceUrl,
            translatedTitle = meta?.title?.ifBlank { target.tab.title } ?: target.tab.title,
        ) ?: return@withContext AlignSingleResult(AlignSingleStatus.SOURCE_NOT_FOUND, nonPositionalSort)

        if (!nonPositionalSort && TabGroupAdjacentPlanner.isAlreadyImmediatelyAdjacent(members, savedTabId, anchorId, sortMode)) {
            return@withContext AlignSingleResult(AlignSingleStatus.ALREADY_ADJACENT, false)
        }

        dao.insertMembershipAdjacentTo(groupId, savedTabId, anchorId, sortMode)
        onLocalDataChanged?.invoke()
        AlignSingleResult(AlignSingleStatus.MOVED, nonPositionalSort)
    }

    suspend fun alignTranslatedTabsToSources(
        groupId: String,
        savedTabIds: Collection<String>?,
        chapterStore: TranslatedChapterStore,
    ): AlignGroupResult = withContext(Dispatchers.IO) {
        val initialMembers = dao.getTabsInGroup(groupId)
        val group = dao.getGroup(groupId)
        val sortMode = TabGroupSortMode.entries.find { it.name == group?.sortMode } ?: TabGroupSortMode.ADDED_DESC
        val nonPositionalSort = !TabGroupAdjacentPlanner.isPositionalSort(sortMode)
        val filterSet = savedTabIds?.toSet()

        data class TranslatedCandidate(
            val savedTabId: String,
            val anchorId: String,
            val fromPage: Int,
            val createdAt: Long,
        )

        val translatedItems = initialMembers.filter { item ->
            (filterSet == null || item.tab.id in filterSet) &&
                TranslatedChapterStore.extractChapterId(item.tab.url) != null
        }
        if (translatedItems.isEmpty()) {
            return@withContext AlignGroupResult(0, 0, 0, 0, nonPositionalSort)
        }

        val byAnchor = LinkedHashMap<String, MutableList<TranslatedCandidate>>()
        var unmatchedCount = 0
        for (item in translatedItems) {
            val chapterId = TranslatedChapterStore.extractChapterId(item.tab.url) ?: continue
            val meta = chapterStore.loadMeta(chapterId)
            val anchorId = TabGroupAdjacentPlanner.findAnchorTabId(
                groupTabs = initialMembers,
                excludeSavedTabId = item.tab.id,
                sourceSavedTabId = meta?.sourceSavedTabId?.takeIf { it.isNotBlank() },
                sourceUrl = meta?.sourceUrl,
                translatedTitle = meta?.title?.ifBlank { item.tab.title } ?: item.tab.title,
            )
            if (anchorId == null) {
                unmatchedCount++
            } else {
                byAnchor.getOrPut(anchorId) { mutableListOf() }.add(
                    TranslatedCandidate(
                        savedTabId = item.tab.id,
                        anchorId = anchorId,
                        fromPage = meta?.fromPage ?: Int.MAX_VALUE,
                        createdAt = meta?.createdAt ?: item.tab.addedAt,
                    ),
                )
            }
        }

        var movedCount = 0
        var alreadyAlignedCount = 0
        for ((anchorId, candidates) in byAnchor) {
            // Desired visual order after anchor: lower fromPage first, then earlier createdAt.
            val desiredAsc = candidates.sortedWith(
                compareBy<TranslatedCandidate> { it.fromPage }.thenBy { it.createdAt },
            )
            val beforeMembers = dao.getTabsInGroup(groupId)
            val beforeVisual = if (nonPositionalSort) null else TabGroupSorter.sort(beforeMembers, sortMode)
            val anchorIdx = beforeVisual?.indexOfFirst { it.tab.id == anchorId } ?: -1
            val allConsecutive = beforeVisual != null && anchorIdx >= 0 &&
                desiredAsc.indices.all { offset ->
                    beforeVisual.getOrNull(anchorIdx + 1 + offset)?.tab?.id == desiredAsc[offset].savedTabId
                }
            if (allConsecutive) {
                alreadyAlignedCount += desiredAsc.size
                continue
            }
            // Insert in reverse order right after anchor so desiredAsc[0] ends up at anchorIdx + 1.
            for (c in desiredAsc.asReversed()) {
                dao.insertMembershipAdjacentTo(groupId, c.savedTabId, anchorId, sortMode)
            }
            movedCount += desiredAsc.size
        }

        if (movedCount > 0) onLocalDataChanged?.invoke()
        AlignGroupResult(
            movedCount = movedCount,
            alreadyAlignedCount = alreadyAlignedCount,
            unmatchedCount = unmatchedCount,
            totalTranslated = translatedItems.size,
            nonPositionalSort = nonPositionalSort,
        )
    }

    suspend fun alignAllTranslatedTabsInGroup(
        groupId: String,
        chapterStore: TranslatedChapterStore,
    ): AlignGroupResult = alignTranslatedTabsToSources(groupId, null, chapterStore)

    suspend fun importGroups(groups: List<ImportedTabGroup>): List<SavedTabEntity> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val existingGroups = dao.getAllGroups().associateBy { it.name.lowercase() }.toMutableMap()
        val existingTabs = dao.getAllSavedTabs().associateBy { it.normalizedUrl }.toMutableMap()
        var nextGroupOrder = dao.nextGroupSortOrder()

        val newGroups = mutableListOf<TabGroupEntity>()
        val newTabs = mutableListOf<SavedTabEntity>()
        val newMemberships = mutableListOf<TabGroupMembershipEntity>()
        val importedSaved = mutableListOf<SavedTabEntity>()

        groups.forEachIndexed { idx, groupData ->
            val cleanName = groupData.name.trim().ifBlank { "Imported Group" }
            val existingG = existingGroups[cleanName.lowercase()]
            val targetGroup = if (existingG != null) {
                existingG
            } else {
                TabGroupEntity(
                    id = "g_${UUID.randomUUID().toString().take(12)}",
                    name = cleanName,
                    colorArgb = groupData.colorArgb ?: GROUP_PALETTE[idx % GROUP_PALETTE.size],
                    sortOrder = nextGroupOrder++,
                    createdAt = now,
                    updatedAt = now,
                ).also {
                    newGroups.add(it)
                    existingGroups[cleanName.lowercase()] = it
                }
            }

            groupData.tabs.forEachIndexed { pos, tab ->
                val norm = UrlNormalizer.normalize(tab.url)
                if (norm.isEmpty()) return@forEachIndexed
                val existingT = existingTabs[norm]
                val saved = if (existingT != null) {
                    existingT
                } else {
                    val domain = UrlNormalizer.domainOf(tab.url)
                    SavedTabEntity(
                        id = "t_${UUID.randomUUID().toString().take(12)}",
                        url = tab.url.trim(),
                        normalizedUrl = norm,
                        title = tab.title.trim().ifBlank { domain.ifBlank { tab.url } },
                        domain = domain,
                        previewKey = PermanentPreviewStore.previewKeyFor(norm),
                        previewMode = PreviewMode.NONE.name,
                        addedAt = now,
                        lastVisitedAt = if (tab.visitTime > 0L) tab.visitTime else now,
                    ).also {
                        newTabs.add(it)
                        existingTabs[norm] = it
                    }
                }
                newMemberships.add(
                    TabGroupMembershipEntity(
                        groupId = targetGroup.id,
                        savedTabId = saved.id,
                        position = pos,
                        addedToGroupAt = now + pos * 10L,
                    ),
                )
                importedSaved.add(saved)
            }
        }

        // Single atomic transaction: imports 2,360+ tabs in < 2 seconds!
        dao.batchImport(newGroups, newTabs, newMemberships)

        val unique = importedSaved.distinctBy { it.id }
        // Zero-lag hydration rule: for huge imports (>30 tabs), only auto-fetch the first 12 previews immediately.
        if (unique.isNotEmpty()) {
            val batch = if (unique.size > 30) unique.take(12) else unique
            hydrator.hydrateMetadataAsync(batch)
            onLocalDataChanged?.invoke()
        }
        unique
    }

    suspend fun exportAllAsJson(): String = withContext(Dispatchers.IO) {
        val groups = dao.getAllGroups()
        val arr = JSONArray()
        for (group in groups) {
            val members = dao.getTabsInGroup(group.id)
            val tabsArr = JSONArray()
            members.forEach { m ->
                tabsArr.put(
                    JSONObject()
                        .put("title", m.tab.title)
                        .put("url", m.tab.url)
                        .put("domain", m.tab.domain)
                        .put("previewMode", m.tab.previewMode),
                )
            }
            arr.put(
                JSONObject()
                    .put("name", group.name)
                    .put("colorArgb", group.colorArgb)
                    .put("sortMode", group.sortMode)
                    .put("gridColumns", group.gridColumns)
                    .put("tabs", tabsArr),
            )
        }
        JSONObject()
            .put("format", "prismbrowser-tab-groups")
            .put("version", 1)
            .put("groups", arr)
            .toString(2)
    }

    suspend fun getTabsNeedingPreview(): List<SavedTabEntity> = dao.getTabsNeedingPreview()

    suspend fun getTabsInGroupSnapshot(groupId: String): List<SavedTabEntity> =
        dao.getTabsInGroup(groupId).map { it.tab }

    /**
     * Rewrites the host / URL prefix for tabs in [groupId] (or just [selectedIds] when provided),
     * safely merging memberships if the target normalized URL already exists, and optionally
     * clearing old previews so they can be re-fetched fresh from the new domain.
     */
    suspend fun rewriteTabsUrlPrefix(
        groupId: String,
        selectedIds: Set<String>?,
        oldPrefix: String,
        newPrefix: String,
        rehydrateAfter: Boolean = true,
    ): List<SavedTabEntity> = withContext(Dispatchers.IO) {
        val groupTabs = dao.getTabsInGroup(groupId).map { it.tab }
        val candidates = if (selectedIds.isNullOrEmpty()) groupTabs else groupTabs.filter { it.id in selectedIds }
        val now = System.currentTimeMillis()
        val updated = ArrayList<SavedTabEntity>()

        for (tab in candidates) {
            val newUrl = UrlPrefixRewriter.rewriteUrlPrefix(tab.url, oldPrefix, newPrefix) ?: continue
            val newNorm = UrlNormalizer.normalize(newUrl)
            val newDomain = UrlNormalizer.domainOf(newUrl)
            val existingTarget = dao.findSavedTabByNormalizedUrl(newNorm)
            if (existingTarget != null && existingTarget.id != tab.id) {
                dao.reassignNonConflictingMemberships(tab.id, existingTarget.id)
                dao.deleteAllMembershipsForTabs(listOf(tab.id))
                dao.deleteSavedTabs(listOf(tab.id))
                if (rehydrateAfter) {
                    previewStore.deleteSavedPreview(existingTarget.previewKey)
                    dao.updatePreviewMetadata(existingTarget.id, PreviewMode.NONE.name, 0L, 0f)
                    updated += existingTarget.copy(previewMode = PreviewMode.NONE.name, previewUpdatedAt = 0L)
                } else {
                    updated += existingTarget
                }
            } else {
                val newKey = if (rehydrateAfter) PermanentPreviewStore.previewKeyFor(newNorm) else tab.previewKey
                if (rehydrateAfter) {
                    previewStore.deleteSavedPreview(tab.previewKey)
                    previewStore.deleteSavedPreview(newKey)
                }
                val newMode = if (rehydrateAfter) PreviewMode.NONE.name else tab.previewMode
                val newUpdatedAt = if (rehydrateAfter) 0L else tab.previewUpdatedAt
                dao.updateSavedTabUrlAndPreview(
                    savedTabId = tab.id,
                    url = newUrl,
                    normalizedUrl = newNorm,
                    domain = newDomain,
                    previewKey = newKey,
                    previewMode = newMode,
                    previewUpdatedAt = newUpdatedAt,
                )
                updated += tab.copy(
                    url = newUrl,
                    normalizedUrl = newNorm,
                    domain = newDomain,
                    previewKey = newKey,
                    previewMode = newMode,
                    previewUpdatedAt = newUpdatedAt,
                )
            }
        }
        if (updated.isNotEmpty()) {
            dao.touchGroup(groupId, now)
            onLocalDataChanged?.invoke()
        }
        updated
    }

    companion object {
        const val VIRTUAL_TRANSLATED_GROUP_ID = "__prism_virtual_translated__"
    }
}
