package app.simplifymy.browser

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import app.simplifymy.browser.core.adblock.AdBlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.DefaultDesktopModeAction
import mozilla.components.browser.state.action.SearchAction
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy
import mozilla.components.concept.engine.webextension.EnableSource
import mozilla.components.feature.addons.update.GlobalAddonDependencyProvider
import mozilla.components.feature.media.MediaSessionFeature
import mozilla.components.support.ktx.android.content.isMainProcess
import mozilla.components.support.webextensions.WebExtensionSupport

const val SPEED_DIAL_URL = "about:blank"

val Context.components: Components get() = (applicationContext as BrowserApp).components

class BrowserApp : Application() {

    val components by lazy { Components(this) }

    override fun onCreate() {
        super.onCreate()
        if (!isMainProcess()) return
        with(components) {
            store.dispatch(SearchAction.RefreshSearchEnginesAction)
            icons.install(engine, store)
            MediaSessionFeature(this@BrowserApp, MediaSessionService::class.java, store).start()
            GlobalAddonDependencyProvider.initialize(addonManager, addonUpdater)
            WebExtensionSupport.initialize(
                runtime = engine,
                store = store,
                onNewTabOverride = { _, engineSession, url ->
                    tabsUseCases.addTab(url, selectTab = true, engineSession = engineSession)
                },
                onCloseTabOverride = { _, tabId -> tabsUseCases.removeTab(tabId) },
                onSelectTabOverride = { _, tabId -> tabsUseCases.selectTab(tabId) },
                onUpdatePermissionRequest = addonUpdater::onUpdatePermissionRequest,
                onExtensionsLoaded = { addonUpdater.registerForFutureUpdates(it) },
            )
            scope.launch {
                settings.settings.map { !it.mobileView }.distinctUntilChanged().collect {
                    store.dispatch(DefaultDesktopModeAction.DesktopModeUpdated(it))
                }
            }
            // Built-in native AdBlock (ETP Strict + built-in WebExtension + RequestInterceptor)
            scope.launch {
                settings.settings.map { it.adBlockEnabled }.distinctUntilChanged().collect { enabled ->
                    AdBlocker.enabled = enabled
                    engine.settings.trackingProtectionPolicy =
                        if (enabled) TrackingProtectionPolicy.strict() else TrackingProtectionPolicy.none()
                }
            }
            runCatching {
                engine.installBuiltInWebExtension(
                    id = PRISM_ADBLOCK_ID,
                    url = "resource://android/assets/extensions/prism-adblock/",
                    onSuccess = { ext ->
                        android.util.Log.i("PrismAdBlock", "Installed/updated ${ext.id} (${ext.url})")
                        var currentExt = ext
                        scope.launch {
                            settings.settings.map { it.adBlockEnabled }.distinctUntilChanged().collect { enabled ->
                                if (enabled) {
                                    engine.enableWebExtension(
                                        currentExt,
                                        EnableSource.USER,
                                        onSuccess = { updated -> currentExt = updated },
                                        onError = { err -> android.util.Log.e("PrismAdBlock", "Enable failed", err) },
                                    )
                                } else {
                                    engine.disableWebExtension(
                                        currentExt,
                                        EnableSource.USER,
                                        onSuccess = { updated -> currentExt = updated },
                                        onError = { err -> android.util.Log.e("PrismAdBlock", "Disable failed", err) },
                                    )
                                }
                            }
                        }
                    },
                    onError = { err -> android.util.Log.e("PrismAdBlock", "Install failed", err) },
                )
            }
            // Always-on built-in persistent webpage scroll restore across restarts & tab evictions
            runCatching {
                engine.installBuiltInWebExtension(
                    id = PRISM_SCROLL_RESTORE_ID,
                    url = "resource://android/assets/extensions/prism-scroll-restore/",
                    onSuccess = { ext ->
                        engine.enableWebExtension(ext, EnableSource.USER, onSuccess = {})
                    },
                    onError = { _ -> },
                )
            }
            // Built-in Native Instant Japanese Manga Translator (ML Kit OCR + PC GPU / On-Device / Gemini / Romaji)
            runCatching {
                engine.installBuiltInWebExtension(
                    id = PRISM_MANGA_TRANSLATE_ID,
                    url = "resource://android/assets/extensions/prism-manga-translate/",
                    onSuccess = { ext ->
                        mangaTranslator.attachExtension(ext)
                        engine.enableWebExtension(ext, EnableSource.USER, onSuccess = {})
                    },
                    onError = { _ -> },
                )
            }
            // Built-in iOS Safari style long-press image pop-up menu (works on hitomi.la)
            runCatching {
                engine.installBuiltInWebExtension(
                    id = PRISM_IMAGE_MENU_ID,
                    url = "resource://android/assets/extensions/prism-image-menu/",
                    onSuccess = { ext ->
                        imageContextMenu.attachExtension(ext)
                        engine.enableWebExtension(ext, EnableSource.USER, onSuccess = {})
                    },
                    onError = { _ -> },
                )
            }
            // Built-in native per-site Cloudflare WARP 1.1.1.1 (MASQUE) & DoH 1.1.1.1 router (no VpnService!)
            runCatching {
                engine.installBuiltInWebExtension(
                    id = PRISM_WARP_ROUTER_ID,
                    url = "resource://android/assets/extensions/prism-warp-router/",
                    onSuccess = { ext ->
                        perSiteNetworkRouter.attachExtension(ext)
                        engine.enableWebExtension(ext, EnableSource.USER, onSuccess = {})
                        scope.launch {
                            settings.settings.map { it.siteNetworkRulesJson }.distinctUntilChanged().collect { rulesJson ->
                                perSiteNetworkRouter.syncRules(rulesJson)
                            }
                        }
                    },
                    onError = { _ -> },
                )
            }
            pcAiDiscovery.start()
            scope.launch {
                settings.settings
                    .map { Triple(it.driveSyncEnabled, it.driveSyncIntervalMinutes, it.driveSyncWifiOnly) }
                    .distinctUntilChanged()
                    .collect { (enabled, intervalMin, wifiOnly) ->
                        driveSyncManager.schedulePeriodicSync(enabled, intervalMin, wifiOnly)
                    }
            }
            scope.launch { settings.ensureV13LayoutDefaults() }
            scope.launch(Dispatchers.IO) { runCatching { feedbackEngine } }
            scope.launch { appIcons.request(settings.settings.first().appIcon) }
            scope.launch {
                if (settings.settings.first().restoreTabs) runCatching { tabsUseCases.restore(sessionStorage) }
                // ONLY prune dead group bindings AFTER SessionStorage restore has actually populated store.state.tabs!
                val aliveIds = store.state.tabs.map { it.id }.toSet()
                if (aliveIds.isNotEmpty()) {
                    groupSessionTracker.pruneDeadTabs(aliveIds)
                }
                tabsRestored.complete(Unit)
                sessionStorage.autoSave(store).periodicallyInForeground().whenGoingToBackground().whenSessionsChange()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!isMainProcess()) return
        // Keep tabs alive as long as possible; only trim oldest background group tabs under real memory pressure.
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            components.scope.launch {
                runCatching {
                    components.persistGroupTabStates()
                    val aliveIds = components.store.state.tabs.map { it.id }.toSet()
                    val protected = components.store.state.selectedTabId
                    val evicted = components.groupSessionTracker.evictLruBeyond(
                        maxWarmTabs = 5,
                        aliveTabIds = aliveIds,
                        protectedTabId = protected,
                    )
                    evicted.forEach { components.tabsUseCases.removeTab(it) }
                    components.mangaTranslator.releaseOnLowMemory(level)
                }
            }
        }
    }

    private companion object {
        const val PRISM_ADBLOCK_ID = "prism-adblock@btr.com"
        const val PRISM_SCROLL_RESTORE_ID = "prism-scroll-restore@btr.com"
        const val PRISM_MANGA_TRANSLATE_ID = "prism-manga-translate@btr.com"
        const val PRISM_IMAGE_MENU_ID = "prism-image-menu@btr.com"
        const val PRISM_WARP_ROUTER_ID = "prism-warp-router@btr.com"
    }
}
