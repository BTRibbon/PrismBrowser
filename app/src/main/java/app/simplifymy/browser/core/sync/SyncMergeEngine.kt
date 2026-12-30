package app.simplifymy.browser.core.sync

import app.simplifymy.browser.core.database.PreviewMode

/**
 * Pure Kotlin 2-way merge engine with tombstone propagation, same-name group unification
 * (prevents duplicates on first S25U ↔ Tab S9 pairing), custom-locked preview priority,
 * and last-write-wins ordering metadata that preserves adjacent translated tab placement.
 */
object SyncMergeEngine {

    private const val MAX_HISTORY_ITEMS = 1_500

    fun merge(
        local: SyncStateDocument,
        remote: SyncStateDocument?,
        nowMs: Long = System.currentTimeMillis(),
    ): SyncMergeResult {
        if (remote == null) {
            return SyncMergeResult(
                document = local.copy(updatedAt = maxOf(local.updatedAt, nowMs)),
                shouldUploadState = true,
                remappedGroupIds = emptyMap(),
            )
        }

        val cutoff = nowMs - SyncTombstoneStore.RETENTION_MS
        val tombstones = SyncTombstones(
            deletedGroups = mergeLongMaps(local.tombstones.deletedGroups, remote.tombstones.deletedGroups, cutoff),
            deletedMemberships = mergeLongMaps(local.tombstones.deletedMemberships, remote.tombstones.deletedMemberships, cutoff),
            deletedSpeedDial = mergeLongMaps(local.tombstones.deletedSpeedDial, remote.tombstones.deletedSpeedDial, cutoff),
            deletedBookmarks = mergeLongMaps(local.tombstones.deletedBookmarks, remote.tombstones.deletedBookmarks, cutoff),
            deletedChapters = mergeLongMaps(local.tombstones.deletedChapters, remote.tombstones.deletedChapters, cutoff),
        )

        // 1. Merge groups by ID, filtering out deleted groups unless recreated/updated strictly after deletion.
        val groupById = LinkedHashMap<String, SyncGroup>()
        for (g in (local.groups + remote.groups)) {
            val delAt = tombstones.deletedGroups[g.id] ?: 0L
            if (delAt > 0L && delAt >= g.updatedAt) continue
            val prev = groupById[g.id]
            groupById[g.id] = if (prev == null) g else pickWinningGroup(prev, g)
        }

        // Unify independently created groups sharing the exact same trimmed lowercase name under the oldest createdAt ID.
        val canonicalByName = LinkedHashMap<String, SyncGroup>()
        val remappedGroupIds = HashMap<String, String>()
        val orderedCandidates = groupById.values.sortedWith(
            compareBy<SyncGroup> { if (it.createdAt > 0L) it.createdAt else Long.MAX_VALUE }
                .thenBy { it.id },
        )
        for (g in orderedCandidates) {
            val key = g.name.trim().lowercase()
            val canonical = canonicalByName[key]
            if (canonical == null) {
                canonicalByName[key] = g
                remappedGroupIds[g.id] = g.id
            } else {
                remappedGroupIds[g.id] = canonical.id
                canonicalByName[key] = pickWinningGroup(canonical, g).copy(id = canonical.id)
            }
        }
        val mergedGroups = canonicalByName.values
            .sortedWith(compareByDescending<SyncGroup> { it.isPinned }.thenBy { it.sortOrder }.thenBy { it.createdAt })
        val liveGroupIds = mergedGroups.map { it.id }.toSet()

        // 2. Merge memberships using remapped group IDs and respecting deletion tombstones.
        val membershipMap = LinkedHashMap<String, SyncMembership>()
        for (m in (local.memberships + remote.memberships)) {
            val mappedGid = remappedGroupIds[m.groupId] ?: continue
            if (mappedGid !in liveGroupIds) continue
            val origKey = "${m.groupId}|${m.normalizedUrl}"
            val mappedKey = "$mappedGid|${m.normalizedUrl}"
            val delAt = maxOf(
                tombstones.deletedMemberships[origKey] ?: 0L,
                tombstones.deletedMemberships[mappedKey] ?: 0L,
            )
            if (delAt > 0L && delAt >= m.addedToGroupAt) continue
            val candidate = m.copy(groupId = mappedGid)
            val prev = membershipMap[mappedKey]
            membershipMap[mappedKey] = if (prev == null) {
                candidate
            } else {
                // Keep the newer membership order so adjacent-insert position & timestamp stay aligned.
                if (candidate.addedToGroupAt > prev.addedToGroupAt ||
                    (candidate.addedToGroupAt == prev.addedToGroupAt && candidate.position < prev.position)
                ) {
                    candidate
                } else {
                    prev
                }
            }
        }
        val activeNormUrls = membershipMap.values.map { it.normalizedUrl }.toSet()

        // 3. Merge saved tabs by normalizedUrl (keep tabs referenced by surviving memberships).
        val tabByNorm = LinkedHashMap<String, SyncSavedTab>()
        for (t in (local.savedTabs + remote.savedTabs)) {
            if (t.normalizedUrl !in activeNormUrls) continue
            val prev = tabByNorm[t.normalizedUrl]
            tabByNorm[t.normalizedUrl] = if (prev == null) t else mergeTab(prev, t)
        }
        val mergedTabs = tabByNorm.values.toList()
        val mergedMemberships = membershipMap.values
            .filter { it.normalizedUrl in tabByNorm }
            .sortedWith(compareBy<SyncMembership> { it.groupId }.thenBy { it.position }.thenByDescending { it.addedToGroupAt })

        // 4. Merge Speed Dial & Bookmarks with tombstones.
        val mergedSpeedDial = mergeLinks(local.speedDial, remote.speedDial, tombstones.deletedSpeedDial)
        val mergedBookmarks = mergeLinks(local.bookmarks, remote.bookmarks, tombstones.deletedBookmarks)

        // 5. Merge History (keep latest visit per URL, capped).
        val historyMap = LinkedHashMap<String, SyncHistoryItem>()
        for (h in (local.history + remote.history)) {
            val prev = historyMap[h.url]
            if (prev == null || h.visitTime > prev.visitTime) {
                historyMap[h.url] = if (prev != null && h.title.isBlank()) h.copy(title = prev.title) else h
            }
        }
        val mergedHistory = historyMap.values
            .sortedByDescending { it.visitTime }
            .take(MAX_HISTORY_ITEMS)

        // 6. Merge portable settings (LWW by settingsUpdatedAt).
        val (mergedSettings, mergedSettingsAt) = when {
            remote.settings == null -> local.settings to local.settingsUpdatedAt
            local.settings == null -> remote.settings to remote.settingsUpdatedAt
            remote.settingsUpdatedAt > local.settingsUpdatedAt -> remote.settings to remote.settingsUpdatedAt
            else -> local.settings to local.settingsUpdatedAt
        }

        val mergedDoc = SyncStateDocument(
            schemaVersion = SyncStateDocument.CURRENT_SCHEMA_VERSION,
            updatedAt = maxOf(local.updatedAt, remote.updatedAt, nowMs),
            deviceId = local.deviceId,
            deviceName = local.deviceName,
            groups = mergedGroups,
            savedTabs = mergedTabs,
            memberships = mergedMemberships,
            speedDial = mergedSpeedDial,
            bookmarks = mergedBookmarks,
            history = mergedHistory,
            settings = mergedSettings,
            settingsUpdatedAt = mergedSettingsAt,
            tombstones = tombstones,
        )

        val contentDiffersFromRemote = !semanticallyEqual(mergedDoc, remote)
        return SyncMergeResult(
            document = mergedDoc,
            shouldUploadState = contentDiffersFromRemote,
            remappedGroupIds = remappedGroupIds,
        )
    }

    private fun pickWinningGroup(a: SyncGroup, b: SyncGroup): SyncGroup =
        if (b.updatedAt > a.updatedAt) b else a

    private fun mergeTab(a: SyncSavedTab, b: SyncSavedTab): SyncSavedTab {
        val aMode = PreviewMode.entries.find { it.name == a.previewMode } ?: PreviewMode.NONE
        val bMode = PreviewMode.entries.find { it.name == b.previewMode } ?: PreviewMode.NONE

        val previewWinner = when {
            aMode.isCustomLocked && !bMode.isCustomLocked -> a
            bMode.isCustomLocked && !aMode.isCustomLocked -> b
            aMode.hasPreview && !bMode.hasPreview -> a
            bMode.hasPreview && !aMode.hasPreview -> b
            b.previewUpdatedAt > a.previewUpdatedAt -> b
            else -> a
        }

        val titleWinner = when {
            a.title.isBlank() && b.title.isNotBlank() -> b.title
            b.title.isBlank() && a.title.isNotBlank() -> a.title
            b.lastVisitedAt >= a.lastVisitedAt -> b.title
            else -> a.title
        }

        val addedAt = listOf(a.addedAt, b.addedAt).filter { it > 0L }.minOrNull() ?: 0L
        return SyncSavedTab(
            id = if (a.id.isNotBlank()) a.id else b.id,
            url = if (b.lastVisitedAt > a.lastVisitedAt && b.url.isNotBlank()) b.url else a.url,
            normalizedUrl = a.normalizedUrl,
            title = titleWinner,
            domain = a.domain.ifBlank { b.domain },
            previewKey = previewWinner.previewKey.ifBlank { a.previewKey.ifBlank { b.previewKey } },
            previewMode = previewWinner.previewMode,
            previewUpdatedAt = previewWinner.previewUpdatedAt,
            previewScrollY = previewWinner.previewScrollY,
            addedAt = addedAt,
            lastVisitedAt = maxOf(a.lastVisitedAt, b.lastVisitedAt),
            visitCount = maxOf(a.visitCount, b.visitCount),
        )
    }

    private fun mergeLinks(
        local: List<SyncLink>,
        remote: List<SyncLink>,
        deleted: Map<String, Long>,
    ): List<SyncLink> {
        val byUrl = LinkedHashMap<String, SyncLink>()
        for (item in (local + remote)) {
            if (deleted.containsKey(item.url)) continue
            val prev = byUrl[item.url]
            if (prev == null) {
                byUrl[item.url] = item
            } else if (prev.title.isBlank() && item.title.isNotBlank()) {
                byUrl[item.url] = item.copy(position = prev.position)
            }
        }
        return byUrl.values.sortedBy { it.position }
    }

    private fun mergeLongMaps(a: Map<String, Long>, b: Map<String, Long>, cutoffMs: Long): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for ((k, v) in a) if (v >= cutoffMs) out[k] = v
        for ((k, v) in b) if (v >= cutoffMs) out[k] = maxOf(out[k] ?: 0L, v)
        return out
    }

    private fun semanticallyEqual(a: SyncStateDocument, b: SyncStateDocument): Boolean =
        a.groups == b.groups &&
            a.savedTabs == b.savedTabs &&
            a.memberships == b.memberships &&
            a.speedDial == b.speedDial &&
            a.bookmarks == b.bookmarks &&
            a.history == b.history &&
            a.settings == b.settings &&
            a.settingsUpdatedAt == b.settingsUpdatedAt &&
            a.tombstones == b.tombstones
}
