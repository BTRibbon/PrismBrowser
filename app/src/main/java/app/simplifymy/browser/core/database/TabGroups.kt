package app.simplifymy.browser.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

enum class PreviewMode {
    NONE,
    OG_IMAGE,
    AUTO_VIEWPORT,
    PINNED_VIEWPORT,
    CUSTOM_CROP,
    CUSTOM_IMAGE;

    val isCustomLocked: Boolean
        get() = this == PINNED_VIEWPORT || this == CUSTOM_CROP || this == CUSTOM_IMAGE

    val hasPreview: Boolean
        get() = this != NONE
}

enum class TabGroupSortMode(val label: String) {
    MANUAL("Manual"),
    ADDED_DESC("Newest"),
    ADDED_ASC("Oldest"),
    VISITED_DESC("Recently Visited"),
    TITLE_ASC("Title A–Z"),
    TITLE_DESC("Title Z–A"),
    DOMAIN_ASC("Domain"),
    CUSTOM_PREVIEW_FIRST("Pinned Previews"),
}

@Entity(tableName = "tab_groups")
data class TabGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorArgb: Long,
    val iconKey: String = "folder",
    val sortOrder: Int = 0,
    val sortMode: String = TabGroupSortMode.ADDED_DESC.name,
    val gridColumns: Int = 0, // 0 = inherit adaptive default; 2..8 = explicit per-group columns
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "saved_tabs",
    indices = [Index(value = ["normalizedUrl"], unique = true)],
)
data class SavedTabEntity(
    @PrimaryKey val id: String,
    val url: String,
    val normalizedUrl: String,
    val title: String,
    val domain: String,
    val liveTabId: String? = null,
    val previewKey: String,
    val previewMode: String = PreviewMode.NONE.name,
    val previewUpdatedAt: Long = 0L,
    val previewScrollY: Float = 0f,
    val faviconPath: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val lastVisitedAt: Long = System.currentTimeMillis(),
    val visitCount: Int = 1,
) {
    val parsedPreviewMode: PreviewMode
        get() = PreviewMode.entries.find { it.name == previewMode } ?: PreviewMode.NONE
}

@Entity(
    tableName = "tab_group_memberships",
    primaryKeys = ["groupId", "savedTabId"],
    foreignKeys = [
        ForeignKey(
            entity = TabGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = SavedTabEntity::class,
            parentColumns = ["id"],
            childColumns = ["savedTabId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("groupId"), Index("savedTabId")],
)
data class TabGroupMembershipEntity(
    val groupId: String,
    val savedTabId: String,
    val position: Int = 0,
    val addedToGroupAt: Long = System.currentTimeMillis(),
)

data class SavedTabInGroup(
    @Embedded val tab: SavedTabEntity,
    @ColumnInfo(name = "member_position") val position: Int,
    @ColumnInfo(name = "member_added_at") val addedToGroupAt: Long,
    @ColumnInfo(name = "group_count") val groupCount: Int = 1,
)

data class TabGroupSummary(
    val group: TabGroupEntity,
    val tabCount: Int,
    val previewKeys: List<String>,
)

@Dao
interface TabGroupDao {
    @Query("SELECT * FROM tab_groups ORDER BY isPinned DESC, sortOrder ASC, createdAt ASC")
    fun observeGroups(): Flow<List<TabGroupEntity>>

    @Query("SELECT * FROM tab_groups ORDER BY isPinned DESC, sortOrder ASC, createdAt ASC")
    suspend fun getAllGroups(): List<TabGroupEntity>

    @Query("SELECT * FROM tab_groups WHERE id = :id LIMIT 1")
    fun observeGroup(id: String): Flow<TabGroupEntity?>

    @Query("SELECT * FROM tab_groups WHERE id = :id LIMIT 1")
    suspend fun getGroup(id: String): TabGroupEntity?

    @Query("SELECT COALESCE(MAX(sortOrder) + 1, 0) FROM tab_groups")
    suspend fun nextGroupSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGroupIgnore(group: TabGroupEntity): Long

    @Transaction
    suspend fun upsertGroup(group: TabGroupEntity) {
        if (insertGroupIgnore(group) == -1L) {
            updateGroup(group)
        }
    }

    @Update
    suspend fun updateGroup(group: TabGroupEntity)

    @Query("DELETE FROM tab_groups WHERE id = :groupId")
    suspend fun deleteGroupById(groupId: String)

    @Query("SELECT * FROM tab_group_memberships")
    fun observeAllMemberships(): Flow<List<TabGroupMembershipEntity>>

    @Query("SELECT * FROM saved_tabs")
    fun observeAllSavedTabs(): Flow<List<SavedTabEntity>>

    @Query("SELECT * FROM saved_tabs")
    suspend fun getAllSavedTabs(): List<SavedTabEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSavedTabsBatch(tabs: List<SavedTabEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembershipsBatch(memberships: List<TabGroupMembershipEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGroupsBatch(groups: List<TabGroupEntity>)

    @Query("SELECT * FROM saved_tabs WHERE normalizedUrl = :normalizedUrl LIMIT 1")
    suspend fun findSavedTabByNormalizedUrl(normalizedUrl: String): SavedTabEntity?

    @Query("SELECT * FROM saved_tabs WHERE id = :id LIMIT 1")
    suspend fun findSavedTabById(id: String): SavedTabEntity?

    @Query("SELECT * FROM saved_tabs WHERE liveTabId = :liveTabId LIMIT 1")
    suspend fun findSavedTabByLiveTabId(liveTabId: String): SavedTabEntity?

    @Query("SELECT * FROM saved_tabs WHERE previewMode IN ('NONE', 'OG_IMAGE') ORDER BY addedAt DESC")
    suspend fun getTabsNeedingPreview(): List<SavedTabEntity>

    @Query(
        """
        SELECT st.*, m.position AS member_position, m.addedToGroupAt AS member_added_at,
               (SELECT COUNT(*) FROM tab_group_memberships m2 WHERE m2.savedTabId = st.id) AS group_count
        FROM saved_tabs st
        INNER JOIN tab_group_memberships m ON m.savedTabId = st.id
        WHERE m.groupId = :groupId
        ORDER BY m.position ASC, m.addedToGroupAt DESC
        """,
    )
    fun observeTabsInGroup(groupId: String): Flow<List<SavedTabInGroup>>

    @Query(
        """
        SELECT st.*, m.position AS member_position, m.addedToGroupAt AS member_added_at,
               (SELECT COUNT(*) FROM tab_group_memberships m2 WHERE m2.savedTabId = st.id) AS group_count
        FROM saved_tabs st
        INNER JOIN tab_group_memberships m ON m.savedTabId = st.id
        WHERE m.groupId = :groupId
        ORDER BY m.position ASC, m.addedToGroupAt DESC
        """,
    )
    suspend fun getTabsInGroup(groupId: String): List<SavedTabInGroup>

    @Query(
        """
        SELECT st.*, 0 AS member_position, st.addedAt AS member_added_at,
               (SELECT COUNT(*) FROM tab_group_memberships m2 WHERE m2.savedTabId = st.id) AS group_count
        FROM saved_tabs st
        WHERE st.url LIKE 'https://prism-manga.local/chapter/%'
        ORDER BY st.addedAt DESC
        """,
    )
    fun observeAllTranslatedTabs(): Flow<List<SavedTabInGroup>>

    @Query(
        """
        SELECT m.groupId FROM tab_group_memberships m
        INNER JOIN saved_tabs st ON st.id = m.savedTabId
        WHERE st.normalizedUrl = :normalizedUrl
        """,
    )
    fun observeGroupIdsForUrl(normalizedUrl: String): Flow<List<String>>

    @Query(
        """
        SELECT m.groupId FROM tab_group_memberships m
        WHERE m.savedTabId = :savedTabId
        """,
    )
    suspend fun getGroupIdsForTab(savedTabId: String): List<String>

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM tab_group_memberships WHERE groupId = :groupId")
    suspend fun nextMemberPosition(groupId: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSavedTabIgnore(tab: SavedTabEntity): Long

    @Transaction
    suspend fun upsertSavedTab(tab: SavedTabEntity) {
        if (insertSavedTabIgnore(tab) == -1L) {
            updateSavedTab(tab)
        }
    }

    @Update
    suspend fun updateSavedTab(tab: SavedTabEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembership(membership: TabGroupMembershipEntity)

    @Query("DELETE FROM tab_group_memberships WHERE groupId = :groupId AND savedTabId = :savedTabId")
    suspend fun deleteMembership(groupId: String, savedTabId: String)

    @Query("DELETE FROM tab_group_memberships WHERE groupId = :groupId AND savedTabId IN (:savedTabIds)")
    suspend fun deleteMemberships(groupId: String, savedTabIds: List<String>)

    @Query("DELETE FROM tab_group_memberships WHERE savedTabId IN (:savedTabIds)")
    suspend fun deleteAllMembershipsForTabs(savedTabIds: List<String>)

    @Query("DELETE FROM saved_tabs WHERE id IN (:savedTabIds)")
    suspend fun deleteSavedTabs(savedTabIds: List<String>)

    @Query("DELETE FROM saved_tabs WHERE id NOT IN (SELECT DISTINCT savedTabId FROM tab_group_memberships)")
    suspend fun pruneOrphanedTabs()

    @Query("UPDATE tab_group_memberships SET position = :position WHERE groupId = :groupId AND savedTabId = :savedTabId")
    suspend fun updateMembershipPosition(groupId: String, savedTabId: String, position: Int)

    @Query("UPDATE tab_group_memberships SET position = position + 1 WHERE groupId = :groupId AND position > :afterPosition")
    suspend fun shiftPositionsAfter(groupId: String, afterPosition: Int)

    @Query("UPDATE tab_group_memberships SET addedToGroupAt = addedToGroupAt + :deltaMs WHERE groupId = :groupId AND addedToGroupAt > :afterAddedAt")
    suspend fun shiftAddedAtAfter(groupId: String, afterAddedAt: Long, deltaMs: Long)

    @Query("UPDATE tab_group_memberships SET addedToGroupAt = addedToGroupAt - :deltaMs WHERE groupId = :groupId AND addedToGroupAt < :beforeAddedAt")
    suspend fun shiftAddedAtBefore(groupId: String, beforeAddedAt: Long, deltaMs: Long)

    @Query("UPDATE tab_group_memberships SET position = :position, addedToGroupAt = :addedAt WHERE groupId = :groupId AND savedTabId = :savedTabId")
    suspend fun updateMembershipOrder(groupId: String, savedTabId: String, position: Int, addedAt: Long)

    @Transaction
    suspend fun insertMembershipAdjacentTo(
        groupId: String,
        newSavedTabId: String,
        anchorSavedTabId: String,
        sortMode: TabGroupSortMode,
    ) {
        val members = getTabsInGroup(groupId)
        val now = System.currentTimeMillis()
        val updates = app.simplifymy.browser.core.tabgroups.TabGroupAdjacentPlanner.plan(
            members = members,
            newSavedTabId = newSavedTabId,
            anchorSavedTabId = anchorSavedTabId,
            sortMode = sortMode,
        )
        if (updates.isEmpty()) {
            val alreadyIn = members.any { it.tab.id == newSavedTabId }
            if (!alreadyIn) {
                insertMembership(TabGroupMembershipEntity(groupId, newSavedTabId, nextMemberPosition(groupId), now))
                touchGroup(groupId, now)
            }
            return
        }
        for (u in updates) {
            if (u.isNew) {
                insertMembership(TabGroupMembershipEntity(groupId, u.savedTabId, u.position, u.addedToGroupAt))
            } else {
                updateMembershipOrder(groupId, u.savedTabId, u.position, u.addedToGroupAt)
            }
        }
        touchGroup(groupId, now)
    }

    @Query(
        """
        UPDATE saved_tabs
        SET url = :url, normalizedUrl = :normalizedUrl, domain = :domain,
            previewKey = :previewKey, previewMode = :previewMode,
            previewUpdatedAt = :previewUpdatedAt, previewScrollY = 0
        WHERE id = :savedTabId
        """,
    )
    suspend fun updateSavedTabUrlAndPreview(
        savedTabId: String,
        url: String,
        normalizedUrl: String,
        domain: String,
        previewKey: String,
        previewMode: String,
        previewUpdatedAt: Long,
    )

    @Query("UPDATE tab_group_memberships SET savedTabId = :newSavedTabId WHERE savedTabId = :oldSavedTabId AND groupId NOT IN (SELECT groupId FROM tab_group_memberships WHERE savedTabId = :newSavedTabId)")
    suspend fun reassignNonConflictingMemberships(oldSavedTabId: String, newSavedTabId: String)

    @Query("UPDATE saved_tabs SET previewMode = :mode, previewUpdatedAt = :updatedAt, previewScrollY = :scrollY WHERE id = :savedTabId")
    suspend fun updatePreviewMetadata(savedTabId: String, mode: String, updatedAt: Long, scrollY: Float)

    @Query("UPDATE saved_tabs SET title = :title WHERE id = :savedTabId")
    suspend fun updateTabTitle(savedTabId: String, title: String)

    @Query("UPDATE saved_tabs SET liveTabId = :liveTabId WHERE id = :savedTabId")
    suspend fun updateLiveTabId(savedTabId: String, liveTabId: String?)

    @Query("UPDATE saved_tabs SET lastVisitedAt = :visitedAt, visitCount = visitCount + 1 WHERE id = :savedTabId")
    suspend fun recordTabVisit(savedTabId: String, visitedAt: Long)

    @Query("UPDATE tab_groups SET sortMode = :sortMode, updatedAt = :updatedAt WHERE id = :groupId")
    suspend fun updateGroupSortMode(groupId: String, sortMode: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE tab_groups SET gridColumns = :columns, updatedAt = :updatedAt WHERE id = :groupId")
    suspend fun updateGroupGridColumns(groupId: String, columns: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE tab_groups SET name = :name, colorArgb = :colorArgb, isPinned = :isPinned, updatedAt = :updatedAt WHERE id = :groupId")
    suspend fun updateGroupInfo(groupId: String, name: String, colorArgb: Long, isPinned: Boolean, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE tab_groups SET updatedAt = :updatedAt WHERE id = :groupId")
    suspend fun touchGroup(groupId: String, updatedAt: Long = System.currentTimeMillis())

    @Transaction
    suspend fun setTabGroups(savedTabId: String, selectedGroupIds: Set<String>) {
        val current = getGroupIdsForTab(savedTabId).toSet()
        val toRemove = current - selectedGroupIds
        val toAdd = selectedGroupIds - current
        val now = System.currentTimeMillis()
        toRemove.forEach { groupId ->
            deleteMembership(groupId, savedTabId)
            touchGroup(groupId, now)
        }
        toAdd.forEach { groupId ->
            val pos = nextMemberPosition(groupId)
            insertMembership(TabGroupMembershipEntity(groupId, savedTabId, pos, now))
            touchGroup(groupId, now)
        }
    }

    @Transaction
    suspend fun addTabsToGroups(savedTabIds: List<String>, targetGroupIds: Collection<String>) {
        val now = System.currentTimeMillis()
        targetGroupIds.distinct().forEach { groupId ->
            var pos = nextMemberPosition(groupId)
            savedTabIds.forEachIndexed { idx, tabId ->
                insertMembership(TabGroupMembershipEntity(groupId, tabId, pos++, now + idx * 10L))
            }
            touchGroup(groupId, now)
        }
    }

    @Transaction
    suspend fun moveTabs(savedTabIds: List<String>, fromGroupId: String, toGroupId: String) {
        if (fromGroupId == toGroupId || savedTabIds.isEmpty()) return
        val now = System.currentTimeMillis()
        deleteMemberships(fromGroupId, savedTabIds)
        var pos = nextMemberPosition(toGroupId)
        savedTabIds.forEachIndexed { idx, tabId ->
            insertMembership(TabGroupMembershipEntity(toGroupId, tabId, pos++, now + idx * 10L))
        }
        touchGroup(fromGroupId, now)
        touchGroup(toGroupId, now)
    }

    @Transaction
    suspend fun removeTabsFromGroup(groupId: String, savedTabIds: List<String>) {
        if (savedTabIds.isEmpty()) return
        deleteMemberships(groupId, savedTabIds)
        touchGroup(groupId)
        pruneOrphanedTabs()
    }

    @Transaction
    suspend fun deleteTabsEverywhere(savedTabIds: List<String>) {
        if (savedTabIds.isEmpty()) return
        deleteAllMembershipsForTabs(savedTabIds)
        deleteSavedTabs(savedTabIds)
    }

    @Transaction
    suspend fun reorderTabsInGroup(groupId: String, orderedTabIds: List<String>) {
        orderedTabIds.forEachIndexed { index, tabId ->
            updateMembershipPosition(groupId, tabId, index)
        }
        touchGroup(groupId)
    }

    @Transaction
    suspend fun batchImport(
        groups: List<TabGroupEntity>,
        tabs: List<SavedTabEntity>,
        memberships: List<TabGroupMembershipEntity>,
    ) {
        if (groups.isNotEmpty()) insertGroupsBatch(groups)
        if (tabs.isNotEmpty()) insertSavedTabsBatch(tabs)
        if (memberships.isNotEmpty()) insertMembershipsBatch(memberships)
    }

    @Transaction
    suspend fun deleteGroupAndPrune(groupId: String) {
        deleteGroupById(groupId)
        pruneOrphanedTabs()
    }

    @Transaction
    suspend fun applySyncedBatch(
        groupsToDelete: List<String>,
        groupsToInsert: List<TabGroupEntity>,
        groupsToUpdate: List<TabGroupEntity>,
        tabsToInsert: List<SavedTabEntity>,
        tabsToUpdate: List<SavedTabEntity>,
        membershipDeletes: List<TabGroupMembershipEntity>,
        membershipsToInsert: List<TabGroupMembershipEntity>,
        membershipOrderUpdates: List<TabGroupMembershipEntity>,
    ) {
        for (gid in groupsToDelete) deleteGroupById(gid)
        if (groupsToInsert.isNotEmpty()) insertGroupsBatch(groupsToInsert)
        for (g in groupsToUpdate) updateGroup(g)
        if (tabsToInsert.isNotEmpty()) insertSavedTabsBatch(tabsToInsert)
        for (t in tabsToUpdate) updateSavedTab(t)
        if (membershipDeletes.isNotEmpty()) {
            membershipDeletes.groupBy { it.groupId }.forEach { (gid, rows) ->
                rows.map { it.savedTabId }.chunked(500).forEach { chunk ->
                    deleteMemberships(gid, chunk)
                }
            }
        }
        if (membershipsToInsert.isNotEmpty()) insertMembershipsBatch(membershipsToInsert)
        for (m in membershipOrderUpdates) updateMembershipOrder(m.groupId, m.savedTabId, m.position, m.addedToGroupAt)
        pruneOrphanedTabs()
    }
}
