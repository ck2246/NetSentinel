package com.kai.netsentinel.core

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.provider.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class SentinelRuntime(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val ruleStore = RuleStore(app)
    val appRepository = AppRepository(app)
    val statsEngine = StatsEngine(app, scope)

    private val statePrefs = app.getSharedPreferences("net_sentinel_state", Context.MODE_PRIVATE)

    private val _rootState = MutableStateFlow(RootState())
    val rootState: StateFlow<RootState> = _rootState.asStateFlow()

    private val _networkStatus = MutableStateFlow(NetworkStatus())
    val networkStatus: StateFlow<NetworkStatus> = _networkStatus.asStateFlow()

    private val _engineStatus = MutableStateFlow(EngineStatus())
    val engineStatus: StateFlow<EngineStatus> = _engineStatus.asStateFlow()

    private val _speedHistory = MutableStateFlow<List<Float>>(emptyList())
    val speedHistory: StateFlow<List<Float>> = _speedHistory.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val _floatingEnabled = MutableStateFlow(statePrefs.getBoolean(KEY_FLOATING, false))
    val floatingEnabled: StateFlow<Boolean> = _floatingEnabled.asStateFlow()

    private val _overlayPermissionOk = MutableStateFlow(Settings.canDrawOverlays(app))
    val overlayPermissionOk: StateFlow<Boolean> = _overlayPermissionOk.asStateFlow()

    private val _backgroundBlocked = MutableStateFlow<Set<Int>>(emptySet())
    val backgroundBlocked: StateFlow<Set<Int>> = _backgroundBlocked.asStateFlow()

    private val started = AtomicBoolean(false)
    private val applyTrigger = Channel<String>(Channel.CONFLATED)
    private val rootMutex = Mutex()
    private val bgStates = ConcurrentHashMap<Int, Int>()

    @Volatile
    private var currentBgBlocked: Set<Int> = emptySet()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch { refreshAppsLoop() }
        scope.launch { observeNetwork() }
        scope.launch { statsCollector() }
        scope.launch { applyCoordinator() }
        scope.launch { backgroundLoop() }
        scope.launch { periodicResyncLoop() }
        scope.launch { runRootCheck() }
    }

    fun recheckRoot() {
        scope.launch { runRootCheck() }
    }

    fun refreshAppsNow() {
        scope.launch { runCatching { appRepository.refresh() } }
        refreshOverlayPermission()
    }

    fun refreshOverlayPermission() {
        _overlayPermissionOk.value = Settings.canDrawOverlays(app)
    }

    private suspend fun runRootCheck() {
        _rootState.update { it.copy(checking = true) }
        val script = """
            id 2>&1
            echo __KSU__
            [ -d /data/adb/ksu ] && echo yes || echo no
            echo __MOD__
            ls /data/adb/modules 2>/dev/null | tr '\n' ' '
            echo
            echo __LSPD__
            [ -d /data/adb/lspd ] && echo yes || echo no
            echo __REL__
            getprop ro.build.version.release
        """.trimIndent()
        val res = RootShell.run(script, 25_000L)
        val out = res.stdout
        val granted = Regex("(^|\\s)uid=0\\(").containsMatchIn(out) || out.lineSequence().any { it.trim().startsWith("uid=0(") }
        val ksu = section(out, "__KSU__", "__MOD__").contains("yes", ignoreCase = true) || out.contains("/data/adb/ksu")
        val modules = section(out, "__MOD__", "__LSPD__")
        val lspDir = section(out, "__LSPD__", "__REL__").contains("yes", ignoreCase = true)
        val lsposed = lspDir || modules.contains("lsposed", ignoreCase = true)
        val rel = section(out, "__REL__", null).trim().lineSequence().firstOrNull()?.trim().orEmpty()
        val manager = when {
            ksu -> "KernelSU"
            modules.contains("apatch", ignoreCase = true) -> "APatch"
            granted -> "Root"
            else -> ""
        }
        _rootState.value = RootState(
            checking = false,
            granted = granted,
            manager = manager,
            androidVersion = rel,
            lsposedDetected = lsposed,
            detail = if (granted) {
                "uid=0 · $manager" + if (lsposed) " · 已检测到 LSPosed" else ""
            } else {
                res.stderr.trim().ifEmpty { out.trim() }.ifEmpty { "su 不可用或已被拒绝" }.lineSequence().first().take(160)
            },
        )
        if (granted) {
            statsEngine.start { appRepository.apps.value.keys }
            triggerApply("root-granted")
            refreshNetworkStatus()
            scope.launch { grantOemPackageListAccess() }
        } else {
            _events.tryEmit(UiEvent("未获取 Root 权限：${_rootState.value.detail}", isError = true))
        }
    }

    /**
     * HyperOS/MIUI keeps a custom op (10022) behind the "获取应用列表" permission and denies
     * PackageManager queries until it is granted. With root we can allow it for ourselves.
     */
    private suspend fun grantOemPackageListAccess() {
        RootShell.run(
            "appops set ${app.packageName} 10022 allow >/dev/null 2>&1; true",
            8_000L,
        )
        delay(200L)
        runCatching { appRepository.refresh() }
    }

    private fun section(text: String, start: String, end: String?): String {
        val s = text.indexOf(start)
        if (s < 0) return ""
        val from = s + start.length
        val e = if (end == null) -1 else text.indexOf(end, from)
        return (if (e < 0) text.substring(from) else text.substring(from, e)).trim()
    }

    private suspend fun refreshAppsLoop() {
        while (scope.isActive) {
            runCatching { appRepository.refresh() }
            delay(30_000L)
        }
    }

    private suspend fun statsCollector() {
        statsEngine.snapshot.collectLatest { snap ->
            if (snap.timestamp > 0L) {
                val next = (_speedHistory.value + snap.deviceRate.toFloat()).takeLast(HISTORY_SIZE)
                _speedHistory.value = next
            }
        }
    }

    fun triggerApply(reason: String) {
        applyTrigger.trySend(reason)
    }

    private suspend fun applyCoordinator() {
        for (reason in applyTrigger) {
            delay(180L)
            performApply(reason)
        }
    }

    private suspend fun periodicResyncLoop() {
        while (scope.isActive) {
            delay(25_000L)
            if (_rootState.value.granted) {
                refreshNetworkStatus()
                triggerApply("resync")
            }
        }
    }

    private suspend fun performApply(reason: String) {
        if (!_rootState.value.granted) return
        _engineStatus.update { it.copy(applying = true) }
        try {
            val rulesAtStart = activeRules(ruleStore.rules.value.values)
            val bgUids = rulesAtStart.filter { !it.backgroundEnabled }.map { it.uid }
            if (bgUids.isNotEmpty()) {
                val states = RootEngine.getUidStates(bgUids)
                states.forEach { (uid, state) -> bgStates[uid] = state }
            }
            val result = rootMutex.withLock {
                val latest = activeRules(ruleStore.rules.value.values)
                val latestBg = latest.filter { !it.backgroundEnabled }
                val blocked = latestBg.filter { !RootEngine.isForegroundState(bgStates[it.uid]) }.map { it.uid }.toSet()
                val desiredNp = latestBg.map { it.uid }.toSet()
                val tracked = trackedNetpolicyUids()
                val res = if (latest.isEmpty() && tracked.isEmpty()) {
                    RootEngine.cleanup(emptySet())
                } else {
                    RootEngine.apply(latest, blocked, desiredNp - tracked, tracked - desiredNp)
                }
                if (res.ok) {
                    currentBgBlocked = blocked
                    _backgroundBlocked.value = blocked
                    saveNetpolicyUids(desiredNp)
                }
                ApplyOutcome(res, blocked, latest.any { it.hasRateLimit })
            }
            val previousError = _engineStatus.value.lastError
            if (result.result.ok) {
                _engineStatus.value = EngineStatus(
                    applying = false,
                    lastAppliedAt = System.currentTimeMillis(),
                    lastError = null,
                    tcApplied = result.tcApplied,
                    backgroundBlockedCount = result.blocked.size,
                )
            } else {
                _engineStatus.value = EngineStatus(
                    applying = false,
                    lastAppliedAt = _engineStatus.value.lastAppliedAt,
                    lastError = result.result.message,
                    tcApplied = result.tcApplied,
                    backgroundBlockedCount = result.blocked.size,
                )
                if (previousError != result.result.message) {
                    _events.tryEmit(UiEvent("规则应用失败：${result.result.message}", isError = true))
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _engineStatus.update { it.copy(applying = false, lastError = t.message ?: "未知错误") }
            _events.tryEmit(UiEvent("规则应用异常：${t.message}", isError = true))
        }
    }

    private data class ApplyOutcome(val result: RootEngine.ApplyResult, val blocked: Set<Int>, val tcApplied: Boolean)

    private fun activeRules(all: Collection<AppRule>): List<AppRule> =
        all.filter { !it.isDefault }.sortedBy { it.uid }

    private suspend fun backgroundLoop() {
        while (scope.isActive) {
            try {
                if (_rootState.value.granted) {
                    val restricted = activeRules(ruleStore.rules.value.values).filter { !it.backgroundEnabled }
                    if (restricted.isEmpty()) {
                        if (currentBgBlocked.isNotEmpty()) {
                            rootMutex.withLock {
                                if (activeRules(ruleStore.rules.value.values).none { !it.backgroundEnabled }) {
                                    val res = RootEngine.applyBackground(emptySet())
                                    if (res.ok) {
                                        currentBgBlocked = emptySet()
                                        _backgroundBlocked.value = emptySet()
                                        _engineStatus.update { it.copy(backgroundBlockedCount = 0) }
                                    }
                                }
                            }
                        }
                    } else {
                        val states = RootEngine.getUidStates(restricted.map { it.uid })
                        if (states.isNotEmpty()) {
                            states.forEach { (uid, state) -> bgStates[uid] = state }
                            rootMutex.withLock {
                                val latest = activeRules(ruleStore.rules.value.values).filter { !it.backgroundEnabled }
                                val blocked = latest.filter { !RootEngine.isForegroundState(bgStates[it.uid]) }.map { it.uid }.toSet()
                                if (blocked != currentBgBlocked) {
                                    val res = RootEngine.applyBackground(blocked)
                                    if (res.ok) {
                                        currentBgBlocked = blocked
                                        _backgroundBlocked.value = blocked
                                        _engineStatus.update { it.copy(backgroundBlockedCount = blocked.size) }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
            delay(900L)
        }
    }

    fun updateRule(uid: Int, transform: (AppRule) -> AppRule) {
        ruleStore.update(uid, transform)
        triggerApply("rule")
        if (!_rootState.value.granted && !_rootState.value.checking) {
            _events.tryEmit(UiEvent("规则已保存；获取 Root 后才会生效", isError = false))
        }
    }

    fun resetRule(uid: Int) {
        ruleStore.reset(uid)
        triggerApply("rule-reset")
    }

    fun resetAllRules() {
        scope.launch {
            rootMutex.withLock {
                val tracked = trackedNetpolicyUids()
                val res = RootEngine.cleanup(tracked)
                if (res.ok) {
                    ruleStore.resetAll()
                    saveNetpolicyUids(emptySet())
                    currentBgBlocked = emptySet()
                    _backgroundBlocked.value = emptySet()
                    bgStates.clear()
                    _engineStatus.value = EngineStatus(
                        applying = false,
                        lastAppliedAt = System.currentTimeMillis(),
                        lastError = null,
                        tcApplied = false,
                        backgroundBlockedCount = 0,
                    )
                    _events.tryEmit(UiEvent("已解除全部管控并恢复默认"))
                } else {
                    _events.tryEmit(UiEvent("解除管控失败：${res.message}", isError = true))
                }
            }
        }
    }

    fun setFloatingEnabled(enabled: Boolean) {
        statePrefs.edit().putBoolean(KEY_FLOATING, enabled).apply()
        _floatingEnabled.value = enabled
    }

    suspend fun ensureOverlayPermission(): OverlayPermissionResult {
        if (Settings.canDrawOverlays(app)) {
            _overlayPermissionOk.value = true
            return OverlayPermissionResult.Granted
        }
        if (_rootState.value.checking) {
            kotlinx.coroutines.withTimeoutOrNull(4_500L) {
                _rootState.first { !it.checking }
            }
        }
        if (_rootState.value.granted) {
            RootShell.run("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow 2>&1", 8_000L)
            delay(200L)
            if (Settings.canDrawOverlays(app)) {
                _overlayPermissionOk.value = true
                return OverlayPermissionResult.Granted
            }
            RootShell.run("cmd appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow 2>&1", 8_000L)
            delay(200L)
            if (Settings.canDrawOverlays(app)) {
                _overlayPermissionOk.value = true
                return OverlayPermissionResult.Granted
            }
        }
        _overlayPermissionOk.value = false
        return OverlayPermissionResult.NeedSettings
    }

    private fun trackedNetpolicyUids(): Set<Int> =
        statePrefs.getStringSet(KEY_NP_UIDS, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()

    private fun saveNetpolicyUids(uids: Set<Int>) {
        statePrefs.edit().putStringSet(KEY_NP_UIDS, uids.map { it.toString() }.toSet()).apply()
    }

    private suspend fun observeNetwork() {
        try {
            val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
            refreshNetworkStatus()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = onNetworkEvent()
                override fun onLost(network: Network) = onNetworkEvent()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onNetworkEvent()
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = onNetworkEvent()
                private fun onNetworkEvent() {
                    scope.launch {
                        refreshNetworkStatus()
                        delay(260L)
                        refreshNetworkStatus()
                        triggerApply("network")
                    }
                }
            }
            cm.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
            networkCallback = callback
        } catch (_: Throwable) {
        }
    }

    private suspend fun refreshNetworkStatus() {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        val active = runCatching { cm.activeNetwork }.getOrNull()
        val networks = runCatching { cm.allNetworks }.getOrNull().orEmpty()
        val ifaces = LinkedHashSet<String>()
        var wifi = false
        var mobile = false
        var ethernet = false
        var vpn = false
        for (n in networks) {
            val caps = runCatching { cm.getNetworkCapabilities(n) }.getOrNull() ?: continue
            val lp = runCatching { cm.getLinkProperties(n) }.getOrNull()
            val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            if (isVpn) vpn = true
            if (!isVpn) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) mobile = true
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) ethernet = true
            }
            lp?.interfaceName?.takeIf { it.isNotBlank() }?.let { ifaces.add(it) }
        }
        if (ifaces.any { isVpnInterface(it) }) vpn = true
        val connected = active != null && (wifi || mobile || ethernet || vpn)
        _networkStatus.value = NetworkStatus(
            connected = connected,
            wifi = wifi,
            mobile = mobile,
            vpn = vpn,
            ethernet = ethernet,
            interfaces = ifaces.toList(),
        )
        statsEngine.updateNetworkInterfaces(ifaces)
    }

    private fun isVpnInterface(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("tun") || n.startsWith("ppp") || n.startsWith("wg") || n.startsWith("ipsec") || n.startsWith("utun")
    }

    fun emitEvent(message: String, isError: Boolean = false) {
        _events.tryEmit(UiEvent(message, isError))
    }

    companion object {
        private const val KEY_FLOATING = "floating_enabled"
        private const val KEY_NP_UIDS = "netpolicy_restricted_uids"
        private const val HISTORY_SIZE = 48
    }
}
