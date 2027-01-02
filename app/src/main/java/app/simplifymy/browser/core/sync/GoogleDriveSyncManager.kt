package app.simplifymy.browser.core.sync

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.simplifymy.browser.components
import app.simplifymy.browser.core.backup.MOBILE_BOOKMARKS
import app.simplifymy.browser.core.database.SpeedDialDao
import app.simplifymy.browser.core.manga.TranslatedChapterStore
import app.simplifymy.browser.core.previews.PermanentPreviewStore
import app.simplifymy.browser.core.settings.BrowserSettings
import app.simplifymy.browser.core.settings.MangaPronounStyle
import app.simplifymy.browser.core.settings.MangaTargetLang
import app.simplifymy.browser.core.settings.SettingsRepository
import app.simplifymy.browser.core.settings.TabStripPosition
import app.simplifymy.browser.core.settings.ToolbarPosition
import app.simplifymy.browser.core.tabgroups.TabGroupRepository
import app.simplifymy.browser.ui.theme.Accent
import app.simplifymy.browser.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import mozilla.components.concept.storage.BookmarksStorage
import mozilla.components.concept.storage.HistoryStorage
import mozilla.components.concept.storage.PageObservation
import mozilla.components.concept.storage.PageVisit
import mozilla.components.concept.storage.VisitType
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class DriveSyncUiState(
    val configured: Boolean = false,
    val clientId: String = "",
    val signedIn: Boolean = false,
    val accountEmail: String = "",
    val authInProgress: Boolean = false,
    val syncing: Boolean = false,
    val statusText: String = "",
    val lastSyncAtMs: Long = 0L,
    val lastSyncSummary: String = "",
    val lastError: String = "",
    val appDataUsageBytes: Long = 0L,
    val progressFraction: Float = 0f,
)

class DriveSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val mgr = applicationContext.components.driveSyncManager
        if (!mgr.canRunSync()) return Result.success()
        val ok = mgr.syncNow(reason = "background_worker")
        return if (ok) {
            Result.success()
        } else {
            val err = mgr.uiState.value.lastError
            if (err.contains("expired", ignoreCase = true) || err.contains("OAuth", ignoreCase = true) || err.contains("invalid_grant", ignoreCase = true)) {
                Result.failure()
            } else {
                Result.retry()
            }
        }
    }
}

/**
 * Orchestrates 2-way delta synchronization across S25 Ultra ↔ Galaxy Tab S9 using the user's
 * hidden Google Drive `appDataFolder` (`drive.appdata` scope).
 */
class GoogleDriveSyncManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val tabGroupRepository: TabGroupRepository,
    private val previewStore: PermanentPreviewStore,
    private val chapterStore: TranslatedChapterStore,
    private val speedDialDao: SpeedDialDao,
    private val bookmarks: BookmarksStorage,
    private val history: HistoryStorage,
    private val settings: SettingsRepository,
    private val settingsProvider: () -> BrowserSettings,
) {
    val tokenStore = GDriveTokenStore(context)
    val tombstones = SyncTombstoneStore(context)
    private val driveClient = GoogleDriveAppDataClient()

    private val syncMutex = Mutex()
    private val suppressLocalCounter = AtomicInteger(0)
    private var debounceJob: Job? = null
    private var activeAuthSession: GoogleOAuthPkceClient.ActiveLoopbackSession? = null

    private val _uiState = MutableStateFlow(buildInitialUiState())
    val uiState: StateFlow<DriveSyncUiState> = _uiState.asStateFlow()

    private val _remoteChapterIds = MutableStateFlow(tokenStore.getRemoteChapterIds())
    val remoteChapterIds: StateFlow<Set<String>> = _remoteChapterIds.asStateFlow()

    private val _downloadingChapterIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadingChapterIds: StateFlow<Set<String>> = _downloadingChapterIds.asStateFlow()

    private fun buildInitialUiState(): DriveSyncUiState = DriveSyncUiState(
        configured = tokenStore.isConfigured(),
        clientId = tokenStore.getClientId(),
        signedIn = tokenStore.isSignedIn(),
        accountEmail = tokenStore.getAccountEmail(),
        lastSyncAtMs = tokenStore.getLastSyncAtMs(),
        lastSyncSummary = tokenStore.getLastSyncSummary(),
        lastError = tokenStore.getLastSyncError(),
        appDataUsageBytes = tokenStore.getAppDataUsageBytes(),
    )

    private fun refreshUi(transform: (DriveSyncUiState) -> DriveSyncUiState) {
        _uiState.value = transform(_uiState.value)
    }

    fun canRunSync(): Boolean = tokenStore.isConfigured() && tokenStore.isSignedIn() && settingsProvider().driveSyncEnabled

    fun getShareConfigJson(): String =
        GDriveTokenStore.buildShareConfigJson(tokenStore.getClientId(), tokenStore.getClientSecret())

    fun saveOAuthConfig(clientId: String, clientSecret: String) {
        tokenStore.saveOAuthConfig(clientId, clientSecret)
        refreshUi {
            it.copy(
                configured = tokenStore.isConfigured(),
                clientId = tokenStore.getClientId(),
                lastError = "",
            )
        }
    }

    fun importOAuthConfigJson(rawJson: String): Boolean {
        val parsed = GDriveTokenStore.parseGoogleOAuthClientJson(rawJson) ?: return false
        saveOAuthConfig(parsed.first, parsed.second)
        return true
    }

    fun cancelSignIn() {
        activeAuthSession?.cancel()
        activeAuthSession = null
        refreshUi { it.copy(authInProgress = false, statusText = "") }
    }

    fun startSignIn(
        onOpenAuthUrl: (String) -> Unit,
        onComplete: (Boolean, String) -> Unit,
    ) {
        val clientId = tokenStore.getClientId()
        val clientSecret = tokenStore.getClientSecret()
        if (clientId.isBlank()) {
            onComplete(false, "Chưa cấu hình OAuth Client ID")
            return
        }
        activeAuthSession?.cancel()
        val session = runCatching {
            GoogleOAuthPkceClient.startLoopbackSession(clientId, clientSecret)
        }.getOrElse { err ->
            val msg = err.message ?: "Không mở được phiên đăng nhập OAuth"
            refreshUi { it.copy(authInProgress = false, lastError = msg) }
            onComplete(false, msg)
            return
        }
        activeAuthSession = session
        refreshUi { it.copy(authInProgress = true, lastError = "", statusText = "Đang chờ xác nhận Google…") }
        onOpenAuthUrl(session.authUrl)

        scope.launch {
            try {
                val result = session.awaitResult(
                    onCallbackReceived = {
                        refreshUi { it.copy(statusText = "Đang hoàn tất xác thực Google…") }
                        runCatching {
                            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                            launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                            if (launch != null) context.startActivity(launch)
                        }
                    },
                )
                tokenStore.saveTokens(
                    accessToken = result.accessToken,
                    refreshToken = result.refreshToken,
                    expiresInSeconds = result.expiresInSeconds,
                    accountEmail = result.accountEmail,
                )
                refreshUi {
                    it.copy(
                        signedIn = true,
                        authInProgress = false,
                        accountEmail = result.accountEmail ?: it.accountEmail,
                        statusText = "",
                        lastError = "",
                    )
                }
                val s = settingsProvider()
                schedulePeriodicSync(s.driveSyncEnabled, s.driveSyncIntervalMinutes, s.driveSyncWifiOnly)
                onComplete(true, result.accountEmail ?: "Đã đăng nhập Google Drive")
                // Kick off initial 2-way sync immediately after connecting
                launch { syncNow(reason = "initial_signin") }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val msg = t.message ?: "Đã xảy ra lỗi khi đăng nhập Google Drive"
                tokenStore.recordSyncError(msg)
                refreshUi { it.copy(authInProgress = false, statusText = "", lastError = msg) }
                onComplete(false, msg)
            } finally {
                if (activeAuthSession === session) activeAuthSession = null
            }
        }
    }

    suspend fun signOut() {
        cancelSignIn()
        val token = tokenStore.getRefreshToken() ?: tokenStore.getAccessToken()
        if (!token.isNullOrBlank()) {
            GoogleOAuthPkceClient.revokeToken(token)
        }
        tokenStore.clearTokens()
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(DEBOUNCED_WORK_NAME)
        }
        refreshUi {
            it.copy(
                signedIn = false,
                syncing = false,
                accountEmail = "",
                statusText = "",
                lastError = "",
                progressFraction = 0f,
            )
        }
    }

    fun recordGroupDeleted(groupId: String) {
        if (suppressLocalCounter.get() > 0) return
        tombstones.recordGroupDeleted(groupId)
        scheduleDebouncedSync()
    }

    fun recordMembershipsRemoved(groupId: String, normalizedUrls: Collection<String>) {
        if (suppressLocalCounter.get() > 0) return
        tombstones.recordMembershipsRemoved(groupId, normalizedUrls)
        scheduleDebouncedSync()
    }

    fun recordChaptersDeleted(chapterIds: Collection<String>) {
        if (suppressLocalCounter.get() > 0) return
        tombstones.recordChaptersDeleted(chapterIds)
        scheduleDebouncedSync()
    }

    fun recordLocalChange() {
        if (suppressLocalCounter.get() > 0) return
        scheduleDebouncedSync()
    }

    fun recordLocalSettingsChange() {
        if (suppressLocalCounter.get() > 0) return
        tokenStore.setSettingsUpdatedAtMs(System.currentTimeMillis())
        scheduleDebouncedSync()
    }

    fun scheduleDebouncedSync() {
        if (!canRunSync()) return
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(25_000L)
            if (canRunSync()) {
                syncNow(reason = "debounced_edit")
            }
        }
        // Also enqueue a delayed WorkManager push so changes survive app closing
        runCatching {
            val wifiOnly = settingsProvider().driveSyncWifiOnly
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<DriveSyncWorker>()
                .setInitialDelay(35, TimeUnit.SECONDS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(DEBOUNCED_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        }
    }

    fun schedulePeriodicSync(enabled: Boolean, intervalMinutes: Int, wifiOnly: Boolean) {
        val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
        if (!enabled || !tokenStore.isSignedIn() || intervalMinutes <= 0) {
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val clamped = intervalMinutes.coerceAtLeast(15).toLong()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val req = PeriodicWorkRequestBuilder<DriveSyncWorker>(clamped, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun onAppForegrounded() {
        if (!canRunSync()) return
        val ageMs = System.currentTimeMillis() - tokenStore.getLastSyncAtMs()
        if (ageMs >= FOREGROUND_PULL_MIN_AGE_MS) {
            scope.launch { syncNow(reason = "foreground_pull") }
        }
    }

    suspend fun syncNow(
        reason: String = "manual",
        forceRefreshSettings: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!tokenStore.isConfigured() || !tokenStore.isSignedIn()) {
            return@withContext false
        }
        if (!syncMutex.tryLock()) {
            return@withContext false
        }
        try {
            refreshUi { it.copy(syncing = true, lastError = "", statusText = "Đang kết nối Google Drive…", progressFraction = 0.05f) }
            val currentSettings = settings.settings.first()

            val ok = try {
                performSyncPass(currentSettings, reason, forceRetriedAuth = false)
            } catch (_: DriveAuthExpiredException) {
                refreshUi { it.copy(statusText = "Đang làm mới phiên đăng nhập…") }
                performSyncPass(currentSettings, reason, forceRetriedAuth = true)
            }
            ok
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Lỗi đồng bộ Google Drive"
            Log.w(TAG, "Sync failed ($reason): $msg", t)
            tokenStore.recordSyncError(msg)
            refreshUi {
                it.copy(
                    syncing = false,
                    statusText = "",
                    lastError = msg,
                    progressFraction = 0f,
                )
            }
            false
        } finally {
            syncMutex.unlock()
        }
    }

    private suspend fun performSyncPass(
        currentSettings: BrowserSettings,
        reason: String,
        forceRetriedAuth: Boolean,
    ): Boolean {
        val accessToken = getValidAccessToken(forceRefresh = forceRetriedAuth)
        refreshUi { it.copy(statusText = "Đang kiểm tra kho ẩn AppData…", progressFraction = 0.12f) }

        val allRemote = driveClient.listFiles(accessToken)
        var totalUsageBytes = allRemote.sumOf { it.sizeBytes }
        val knownRemoteChapters = allRemote
            .filter { it.name.startsWith(CHAPTER_PREFIX) && it.name.endsWith(".zip") }
            .map { it.name.removePrefix(CHAPTER_PREFIX).removeSuffix(".zip") }
            .toSet()
        tokenStore.setRemoteChapterIds(knownRemoteChapters)
        _remoteChapterIds.value = knownRemoteChapters
        val stateFiles = allRemote.filter { it.name == STATE_FILE_NAME }.sortedByDescending { it.modifiedTimeMs }
        val primaryStateFile = stateFiles.firstOrNull()

        // Download & merge any duplicate state files caused by simultaneous first uploads.
        var remoteDoc: SyncStateDocument? = null
        for (sf in stateFiles) {
            val rawBytes = driveClient.downloadBytes(accessToken, sf.id)
            val parsed = runCatching { SyncStateDocument.fromJson(JSONObject(rawBytes.toString(Charsets.UTF_8))) }.getOrNull()
            if (parsed != null) {
                remoteDoc = if (remoteDoc == null) parsed else SyncMergeEngine.merge(remoteDoc, parsed).document
            }
        }
        // Clean extra duplicate state files after folding them in.
        if (stateFiles.size > 1) {
            for (extra in stateFiles.drop(1)) {
                runCatching { driveClient.deleteFile(accessToken, extra.id) }
            }
        }

        refreshUi { it.copy(statusText = "Đang gộp dữ liệu 2 chiều…", progressFraction = 0.25f) }
        val localDoc = buildLocalDocument(currentSettings)
        val mergeResult = SyncMergeEngine.merge(localDoc, remoteDoc)
        val mergedDoc = mergeResult.document

        // Apply merged state locally without re-triggering local change debounce hooks!
        applyMergedStateLocally(mergedDoc, currentSettings)
        tombstones.replaceAndPrune(mergedDoc.tombstones)

        // Upload merged sync_state.json when local contributed new data or remote didn't exist.
        var uploadedState = false
        if (mergeResult.shouldUploadState || primaryStateFile == null) {
            refreshUi { it.copy(statusText = "Đang cập nhật trạng thái lên Drive…", progressFraction = 0.36f) }
            val stateBytes = mergedDoc.toJson().toString().toByteArray(Charsets.UTF_8)
            val uploaded = driveClient.uploadMultipart(
                accessToken = accessToken,
                existingFileId = primaryStateFile?.id,
                name = STATE_FILE_NAME,
                mimeType = "application/json",
                bytes = stateBytes,
                appProperties = mapOf("device" to tokenStore.getOrCreateDeviceId()),
            )
            totalUsageBytes = (totalUsageBytes - (primaryStateFile?.sizeBytes ?: 0L)).coerceAtLeast(0L) + uploaded.sizeBytes
            uploadedState = true
        }

        var pvUp = 0
        var pvDown = 0
        if (currentSettings.driveSyncPreviews) {
            val (u, d, usageDelta) = syncPreviewsDelta(accessToken, allRemote, mergedDoc)
            pvUp = u
            pvDown = d
            totalUsageBytes = (totalUsageBytes + usageDelta).coerceAtLeast(0L)
        }

        var chUp = 0
        var chDown = 0
        val autoUploadManga = currentSettings.driveSyncMangaChapters
        val autoDownloadManga = currentSettings.driveAutoDownloadMangaChapters
        if (autoUploadManga || autoDownloadManga || mergedDoc.tombstones.deletedChapters.isNotEmpty()) {
            val (u, d, usageDelta) = syncMangaChaptersDelta(
                accessToken = accessToken,
                allRemote = allRemote,
                mergedDoc = mergedDoc,
                autoUpload = autoUploadManga,
                autoDownload = autoDownloadManga,
            )
            chUp = u
            chDown = d
            totalUsageBytes = (totalUsageBytes + usageDelta).coerceAtLeast(0L)
        }

        val summary = buildString {
            append("${mergedDoc.groups.size} nhóm · ${mergedDoc.savedTabs.size} thẻ")
            if (pvUp > 0 || pvDown > 0) append(" · ảnh ↑$pvUp ↓$pvDown")
            if (chUp > 0 || chDown > 0) append(" · manga ↑$chUp ↓$chDown")
            if (!uploadedState && pvUp == 0 && pvDown == 0 && chUp == 0 && chDown == 0) append(" · đã mới nhất")
        }
        tokenStore.recordSyncSuccess(summary = summary, appDataUsageBytes = totalUsageBytes)
        Log.i(TAG, "Sync OK ($reason): $summary (${totalUsageBytes / 1024} KB)")
        refreshUi {
            it.copy(
                syncing = false,
                statusText = "",
                lastSyncAtMs = tokenStore.getLastSyncAtMs(),
                lastSyncSummary = summary,
                lastError = "",
                appDataUsageBytes = totalUsageBytes,
                progressFraction = 1f,
            )
        }
        return true
    }

    private suspend fun getValidAccessToken(forceRefresh: Boolean): String {
        val currentAccess = tokenStore.getAccessToken()
        val expiresAt = tokenStore.getExpiresAtMs()
        if (!forceRefresh && !currentAccess.isNullOrBlank() && System.currentTimeMillis() < expiresAt) {
            return currentAccess
        }
        val refresh = tokenStore.getRefreshToken()
            ?: throw OAuthFlowException("Phiên Google Drive đã hết hạn, vui lòng đăng nhập lại")
        val refreshed = GoogleOAuthPkceClient.refreshAccessToken(
            clientId = tokenStore.getClientId(),
            clientSecret = tokenStore.getClientSecret(),
            refreshToken = refresh,
        )
        tokenStore.saveTokens(
            accessToken = refreshed.accessToken,
            refreshToken = refreshed.refreshToken,
            expiresInSeconds = refreshed.expiresInSeconds,
        )
        return refreshed.accessToken
    }

    private suspend fun buildLocalDocument(currentSettings: BrowserSettings): SyncStateDocument {
        val (groups, tabs, memberships) = tabGroupRepository.exportSyncSnapshot()
        val dialLinks = speedDialDao.tiles().first().map { SyncLink(it.title, it.url, it.position) }
        val bmLinks = bookmarks.getTree(MOBILE_BOOKMARKS).getOrNull()?.children.orEmpty()
            .mapIndexedNotNull { idx, node -> node.url?.let { SyncLink(node.title.orEmpty(), it, idx) } }
        val histItems = runCatching { history.getVisitsPaginated(0, 1_500L) }.getOrDefault(emptyList())
            .filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
            .distinctBy { it.url }
            .map { SyncHistoryItem(it.title.orEmpty(), it.url, it.visitTime) }

        val snap = SyncSettingsSnapshot(
            themeMode = currentSettings.themeMode.name,
            accent = currentSettings.accent.name,
            toolbarPosition = currentSettings.toolbarPosition.name,
            tabStripPosition = currentSettings.tabStripPosition.name,
            switcherBarPosition = currentSettings.switcherBarPosition.name,
            bottomNavBar = currentSettings.bottomNavBar,
            hideToolbarOnScroll = currentSettings.hideToolbarOnScroll,
            adBlockEnabled = currentSettings.adBlockEnabled,
            hapticsEnabled = currentSettings.hapticsEnabled,
            soundEffectsEnabled = currentSettings.soundEffectsEnabled,
            previewDefaultDelayMs = currentSettings.previewDefaultDelayMs,
            previewDomainDelaysJson = currentSettings.previewDomainDelaysJson,
            maxWarmGroupTabs = currentSettings.maxWarmGroupTabs,
            mangaTargetLang = currentSettings.mangaTargetLang.name,
            mangaPronounStyle = currentSettings.mangaPronounStyle.name,
            mangaCustomPrompt = currentSettings.mangaCustomPrompt,
            globalDns1111Enabled = currentSettings.globalDns1111Enabled,
            siteNetworkRulesJson = currentSettings.siteNetworkRulesJson,
        )

        return SyncStateDocument(
            updatedAt = System.currentTimeMillis(),
            deviceId = tokenStore.getOrCreateDeviceId(),
            deviceName = tokenStore.getDeviceName(),
            groups = groups,
            savedTabs = tabs,
            memberships = memberships,
            speedDial = dialLinks,
            bookmarks = bmLinks,
            history = histItems,
            settings = snap,
            settingsUpdatedAt = tokenStore.getSettingsUpdatedAtMs(),
            tombstones = tombstones.snapshot(),
        )
    }

    private suspend fun applyMergedStateLocally(merged: SyncStateDocument, currentSettings: BrowserSettings) {
        suppressLocalCounter.incrementAndGet()
        try {
            tabGroupRepository.applySyncedSnapshot(merged.groups, merged.savedTabs, merged.memberships)

            // Sync Speed Dial
            val existingDial = speedDialDao.tiles().first()
            val desiredDialUrls = merged.speedDial.map { it.url }.toSet()
            existingDial.filter { it.url !in desiredDialUrls && it.url in merged.tombstones.deletedSpeedDial }
                .forEach { speedDialDao.delete(it) }
            val existingDialUrls = existingDial.map { it.url }.toSet()
            merged.speedDial.filter { it.url !in existingDialUrls }
                .forEach { speedDialDao.add(it.title, it.url) }

            // Sync Bookmarks
            val bmTree = bookmarks.getTree(MOBILE_BOOKMARKS).getOrNull()?.children.orEmpty()
            val existingBmUrls = bmTree.mapNotNull { it.url }.toSet()
            bmTree.filter { node -> node.url != null && node.url in merged.tombstones.deletedBookmarks }
                .forEach { node -> runCatching { bookmarks.deleteNode(node.guid) } }
            merged.bookmarks.filter { it.url !in existingBmUrls }
                .forEach { link -> runCatching { bookmarks.addItem(MOBILE_BOOKMARKS, link.url, link.title, null) } }

            // Sync History (incremental: add missing recent items up to 250 per pass)
            val localHistUrls = runCatching { history.getVisitsPaginated(0, 1_500L) }.getOrDefault(emptyList())
                .map { it.url }.toSet()
            merged.history.filter { it.url !in localHistUrls }.take(250).forEach { h ->
                runCatching {
                    history.recordVisit(h.url, PageVisit(VisitType.LINK))
                    if (h.title.isNotBlank()) history.recordObservation(h.url, PageObservation(h.title))
                }
            }

            // Delete local translated chapters marked deleted on another device
            if (merged.tombstones.deletedChapters.isNotEmpty()) {
                val localIds = chapterStore.listChapterIds().toSet()
                merged.tombstones.deletedChapters.keys.filter { it in localIds }.forEach { chId ->
                    chapterStore.deleteChapter(chId)
                }
            }

            // Apply portable settings if remote is strictly newer
            if (merged.settings != null && merged.settingsUpdatedAt > tokenStore.getSettingsUpdatedAtMs()) {
                val s = merged.settings
                ThemeMode.entries.find { it.name == s.themeMode }?.let { if (it != currentSettings.themeMode) settings.setThemeMode(it) }
                Accent.entries.find { it.name == s.accent }?.let { if (it != currentSettings.accent) settings.setAccent(it) }
                ToolbarPosition.entries.find { it.name == s.toolbarPosition }?.let { if (it != currentSettings.toolbarPosition) settings.setToolbarPosition(it) }
                TabStripPosition.entries.find { it.name == s.tabStripPosition }?.let { if (it != currentSettings.tabStripPosition) settings.setTabStripPosition(it) }
                ToolbarPosition.entries.find { it.name == s.switcherBarPosition }?.let { if (it != currentSettings.switcherBarPosition) settings.setSwitcherBarPosition(it) }
                if (s.bottomNavBar != currentSettings.bottomNavBar) settings.setBottomNavBar(s.bottomNavBar)
                if (s.hideToolbarOnScroll != currentSettings.hideToolbarOnScroll) settings.setHideToolbarOnScroll(s.hideToolbarOnScroll)
                if (s.adBlockEnabled != currentSettings.adBlockEnabled) settings.setAdBlockEnabled(s.adBlockEnabled)
                if (s.hapticsEnabled != currentSettings.hapticsEnabled) settings.setHapticsEnabled(s.hapticsEnabled)
                if (s.soundEffectsEnabled != currentSettings.soundEffectsEnabled) settings.setSoundEffectsEnabled(s.soundEffectsEnabled)
                if (s.previewDefaultDelayMs != currentSettings.previewDefaultDelayMs) settings.setPreviewDefaultDelayMs(s.previewDefaultDelayMs)
                if (s.previewDomainDelaysJson != currentSettings.previewDomainDelaysJson) settings.setPreviewDomainDelaysJson(s.previewDomainDelaysJson)
                if (s.maxWarmGroupTabs != currentSettings.maxWarmGroupTabs) settings.setMaxWarmGroupTabs(s.maxWarmGroupTabs)
                MangaTargetLang.entries.find { it.name == s.mangaTargetLang }?.let { if (it != currentSettings.mangaTargetLang) settings.setMangaTargetLang(it) }
                MangaPronounStyle.entries.find { it.name == s.mangaPronounStyle }?.let { if (it != currentSettings.mangaPronounStyle) settings.setMangaPronounStyle(it) }
                if (s.mangaCustomPrompt != currentSettings.mangaCustomPrompt) settings.setMangaCustomPrompt(s.mangaCustomPrompt)
                if (s.globalDns1111Enabled != currentSettings.globalDns1111Enabled) settings.setGlobalDns1111Enabled(s.globalDns1111Enabled)
                if (s.siteNetworkRulesJson != currentSettings.siteNetworkRulesJson) settings.setSiteNetworkRulesJson(s.siteNetworkRulesJson)
                tokenStore.setSettingsUpdatedAtMs(merged.settingsUpdatedAt)
            }
        } finally {
            suppressLocalCounter.decrementAndGet()
        }
    }

    private suspend fun syncPreviewsDelta(
        accessToken: String,
        allRemote: List<DriveFileMeta>,
        mergedDoc: SyncStateDocument,
    ): Triple<Int, Int, Long> = coroutineScope {
        val activeKeys = mergedDoc.savedTabs.map { it.previewKey }.filter { it.isNotBlank() }.toSet()
        val remotePreviews = allRemote.filter { it.name.startsWith(PREVIEW_PREFIX) && it.name.endsWith(".webp") }
            .associateBy { it.name.removePrefix(PREVIEW_PREFIX).removeSuffix(".webp") }

        val localFiles = previewStore.listSavedPreviewFiles()
            .filter { it.name.removeSuffix(".webp") in activeKeys }
            .associateBy { it.name.removeSuffix(".webp") }

        val toUpload = ArrayList<Pair<String, java.io.File>>()
        val toDownload = ArrayList<DriveFileMeta>()

        for ((key, localFile) in localFiles) {
            val remote = remotePreviews[key]
            val localUpdatedAt = mergedDoc.savedTabs.firstOrNull { it.previewKey == key }?.previewUpdatedAt ?: localFile.lastModified()
            val remoteUpdatedAt = remote?.appProperties?.get("updatedAt")?.toLongOrNull() ?: remote?.modifiedTimeMs ?: 0L
            if (remote == null || localUpdatedAt > remoteUpdatedAt + 2_000L) {
                toUpload += key to localFile
            }
        }
        for ((key, remote) in remotePreviews) {
            if (key !in activeKeys) continue
            val localFile = localFiles[key]
            val remoteUpdatedAt = remote.appProperties["updatedAt"]?.toLongOrNull() ?: remote.modifiedTimeMs
            val localUpdatedAt = mergedDoc.savedTabs.firstOrNull { it.previewKey == key }?.previewUpdatedAt ?: localFile?.lastModified() ?: 0L
            if (localFile == null || remoteUpdatedAt > localUpdatedAt + 2_000L) {
                toDownload += remote
            }
        }

        val totalOps = (toUpload.size + toDownload.size).coerceAtLeast(1)
        val completed = AtomicInteger(0)
        val usageDelta = java.util.concurrent.atomic.AtomicLong(0L)
        val sem = Semaphore(6)

        val upCount = AtomicInteger(0)
        val downCount = AtomicInteger(0)

        refreshUi { it.copy(statusText = "Đồng bộ ảnh xem trước (↑${toUpload.size} ↓${toDownload.size})…", progressFraction = 0.45f) }

        val jobs = ArrayList<kotlinx.coroutines.Deferred<Unit>>()
        for ((key, file) in toUpload) {
            jobs += async {
                sem.withPermit {
                    val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@withPermit
                    val existing = remotePreviews[key]
                    val updatedAt = (mergedDoc.savedTabs.firstOrNull { it.previewKey == key }?.previewUpdatedAt ?: file.lastModified()).toString()
                    var uploaded: DriveFileMeta? = null
                    for (attempt in 1..2) {
                        try {
                            uploaded = driveClient.uploadMultipart(
                                accessToken = accessToken,
                                existingFileId = existing?.id,
                                name = "$PREVIEW_PREFIX$key.webp",
                                mimeType = "image/webp",
                                bytes = bytes,
                                appProperties = mapOf("updatedAt" to updatedAt),
                            )
                            break
                        } catch (auth: DriveAuthExpiredException) {
                            throw auth
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            if (attempt == 1) delay(1_200L)
                            else Log.w(TAG, "Preview upload skipped ($key): ${t.message}")
                        }
                    }
                    if (uploaded != null) {
                        usageDelta.addAndGet(uploaded.sizeBytes - (existing?.sizeBytes ?: 0L))
                        upCount.incrementAndGet()
                    }
                    val done = completed.incrementAndGet()
                    if (done % 5 == 0 || done == totalOps) {
                        refreshUi {
                            it.copy(
                                statusText = "Ảnh xem trước ($done/$totalOps)…",
                                progressFraction = 0.45f + 0.35f * (done.toFloat() / totalOps),
                            )
                        }
                    }
                }
            }
        }
        for (remote in toDownload) {
            jobs += async {
                sem.withPermit {
                    var bytes: ByteArray? = null
                    for (attempt in 1..2) {
                        try {
                            bytes = driveClient.downloadBytes(accessToken, remote.id)
                            break
                        } catch (auth: DriveAuthExpiredException) {
                            throw auth
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            if (attempt == 1) delay(1_200L)
                            else Log.w(TAG, "Preview download skipped (${remote.name}): ${t.message}")
                        }
                    }
                    val key = remote.name.removePrefix(PREVIEW_PREFIX).removeSuffix(".webp")
                    if (bytes != null && previewStore.importSavedPreviewBytes("$key.webp", bytes)) {
                        downCount.incrementAndGet()
                    }
                    val done = completed.incrementAndGet()
                    if (done % 5 == 0 || done == totalOps) {
                        refreshUi {
                            it.copy(
                                statusText = "Ảnh xem trước ($done/$totalOps)…",
                                progressFraction = 0.45f + 0.35f * (done.toFloat() / totalOps),
                            )
                        }
                    }
                }
            }
        }
        jobs.awaitAll()

        // Clean orphaned remote previews no longer referenced by any surviving tab
        val orphaned = remotePreviews.filterKeys { it !in activeKeys }
        for ((_, remote) in orphaned.entries.take(30)) {
            runCatching {
                driveClient.deleteFile(accessToken, remote.id)
                usageDelta.addAndGet(-remote.sizeBytes)
            }
        }

        Triple(upCount.get(), downCount.get(), usageDelta.get())
    }

    private suspend fun syncMangaChaptersDelta(
        accessToken: String,
        allRemote: List<DriveFileMeta>,
        mergedDoc: SyncStateDocument,
        autoUpload: Boolean,
        autoDownload: Boolean,
    ): Triple<Int, Int, Long> {
        val remoteChapters = allRemote.filter { it.name.startsWith(CHAPTER_PREFIX) && it.name.endsWith(".zip") }
            .associateBy { it.name.removePrefix(CHAPTER_PREFIX).removeSuffix(".zip") }
            .toMutableMap()
        val activeChapterIds = mergedDoc.savedTabs.mapNotNull { TranslatedChapterStore.extractChapterId(it.url) }.toSet()
        val localIds = chapterStore.listChapterIds().filter { it in activeChapterIds && chapterStore.hasLocalData(it) }.toSet()
        val locallyEvicted = tokenStore.getLocallyEvictedChapterIds()

        var up = 0
        var down = 0
        var usageDelta = 0L

        if (autoUpload) {
            for (chId in localIds) {
                if (chId in mergedDoc.tombstones.deletedChapters) continue
                if (chId in remoteChapters) continue
                refreshUi { it.copy(statusText = "Đang tải lên truyện đã dịch ($chId)…", progressFraction = 0.85f) }
                val zipBytes = chapterStore.exportChapterZipBytes(chId) ?: continue
                val meta = driveClient.uploadMultipart(
                    accessToken = accessToken,
                    existingFileId = null,
                    name = "$CHAPTER_PREFIX$chId.zip",
                    mimeType = "application/zip",
                    bytes = zipBytes,
                )
                remoteChapters[chId] = meta
                usageDelta += meta.sizeBytes
                up++
            }
        }

        val remoteIterator = remoteChapters.entries.iterator()
        while (remoteIterator.hasNext()) {
            val (chId, remote) = remoteIterator.next()
            if (chId in mergedDoc.tombstones.deletedChapters || chId !in activeChapterIds) {
                runCatching {
                    driveClient.deleteFile(accessToken, remote.id)
                    usageDelta -= remote.sizeBytes
                    remoteIterator.remove()
                }
                continue
            }
            if (!autoDownload) continue
            if (chId in localIds) continue
            if (chId in locallyEvicted) continue
            refreshUi { it.copy(statusText = "Đang tải xuống truyện đã dịch ($chId)…", progressFraction = 0.92f) }
            val zipBytes = driveClient.downloadBytes(accessToken, remote.id)
            if (chapterStore.importChapterZipBytes(chId, zipBytes)) {
                down++
            }
        }

        val updatedRemoteIds = remoteChapters.keys.toSet()
        tokenStore.setRemoteChapterIds(updatedRemoteIds)
        _remoteChapterIds.value = updatedRemoteIds

        return Triple(up, down, usageDelta)
    }

    /** Downloads a single translated chapter on-demand from Google Drive `appDataFolder`. */
    suspend fun downloadChapterOnDemand(chapterId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!tokenStore.isConfigured() || !tokenStore.isSignedIn()) {
            return@withContext Result.failure(IllegalStateException("Chưa đăng nhập Google Drive trong Cài đặt"))
        }
        if (chapterId in _downloadingChapterIds.value) {
            return@withContext Result.success(false)
        }
        _downloadingChapterIds.value = _downloadingChapterIds.value + chapterId
        try {
            suspend fun attempt(forceRefresh: Boolean): Result<Boolean> {
                val accessToken = getValidAccessToken(forceRefresh = forceRefresh)
                val targetName = "$CHAPTER_PREFIX$chapterId.zip"
                val allRemote = driveClient.listFiles(accessToken)
                val known = allRemote
                    .filter { it.name.startsWith(CHAPTER_PREFIX) && it.name.endsWith(".zip") }
                    .map { it.name.removePrefix(CHAPTER_PREFIX).removeSuffix(".zip") }
                    .toSet()
                tokenStore.setRemoteChapterIds(known)
                _remoteChapterIds.value = known

                val target = allRemote.firstOrNull { it.name == targetName }
                    ?: return Result.failure(IllegalStateException("Chưa có bản sao lưu truyện này trên Google Drive"))
                val zipBytes = driveClient.downloadBytes(accessToken, target.id)
                val ok = chapterStore.importChapterZipBytes(chapterId, zipBytes)
                if (!ok) {
                    return Result.failure(IllegalStateException("Không thể giải nén dữ liệu truyện đã tải"))
                }
                tokenStore.removeLocallyEvictedChapterId(chapterId)
                return Result.success(true)
            }
            try {
                attempt(forceRefresh = false)
            } catch (_: DriveAuthExpiredException) {
                attempt(forceRefresh = true)
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(t.message?.takeIf { it.isNotBlank() } ?: "Tải truyện thất bại", t))
        } finally {
            _downloadingChapterIds.value = _downloadingChapterIds.value - chapterId
        }
    }

    /**
     * Deletes local files for [chapterId] to free device storage WITHOUT deleting the tab,
     * WITHOUT removing it from Tab Groups, and WITHOUT recording a Drive tombstone.
     */
    fun freeLocalChapterStorage(chapterId: String): Long {
        val bytes = chapterStore.getChapterDiskSizeBytes(chapterId)
        val deleted = chapterStore.deleteChapter(chapterId)
        if (deleted) {
            tokenStore.addLocallyEvictedChapterId(chapterId)
        }
        return if (deleted) bytes else 0L
    }

    fun freeLocalChaptersStorage(chapterIds: Collection<String>): Pair<Int, Long> {
        var count = 0
        var totalBytes = 0L
        for (id in chapterIds.distinct()) {
            val bytes = chapterStore.getChapterDiskSizeBytes(id)
            if (chapterStore.deleteChapter(id)) {
                tokenStore.addLocallyEvictedChapterId(id)
                count++
                totalBytes += bytes
            }
        }
        return count to totalBytes
    }

    companion object {
        private const val TAG = "PrismDriveSync"
        private const val STATE_FILE_NAME = "sync_state.json"
        private const val PREVIEW_PREFIX = "pv_"
        private const val CHAPTER_PREFIX = "ch_"
        private const val PERIODIC_WORK_NAME = "prism_gdrive_periodic_sync"
        private const val DEBOUNCED_WORK_NAME = "prism_gdrive_debounced_sync"
        private const val FOREGROUND_PULL_MIN_AGE_MS = 5 * 60 * 1000L
    }
}
