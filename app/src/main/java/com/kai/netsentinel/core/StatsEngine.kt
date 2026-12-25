package com.kai.netsentinel.core

import android.content.Context
import android.net.TrafficStats
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader

class StatsEngine(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val _snapshot = kotlinx.coroutines.flow.MutableStateFlow(StatsSnapshot())
    val snapshot: kotlinx.coroutines.flow.StateFlow<StatsSnapshot> = _snapshot

    private var job: Job? = null
    private var helper: Process? = null
    private var uidProvider: () -> Set<Int> = { emptySet() }

    private val prevRx = HashMap<Int, Long>()
    private val prevTx = HashMap<Int, Long>()
    private val lastActive = HashMap<Int, Long>()
    private var prevTime = 0L
    private var processNames: Map<Int, String> = emptyMap()

    private val prevIfRx = HashMap<String, Long>()
    private val prevIfTx = HashMap<String, Long>()
    private var prevIfTime = 0L
    private var ifaceRates: Map<String, IfaceRate> = emptyMap()

    @Volatile
    private var knownNetworkIfaces: Set<String> = emptySet()

    private data class IfaceRate(val rxRate: Double, val txRate: Double)

    fun start(provider: () -> Set<Int>) {
        uidProvider = provider
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) { supervisorLoop() }
        scope.launch(Dispatchers.IO) { processNamesLoop() }
    }

    private suspend fun processNamesLoop() {
        while (currentCoroutineContext().isActive) {
            runCatching {
                val res = RootShell.run("ps -A -o UID,NAME 2>/dev/null", 6_000L)
                val map = HashMap<Int, String>()
                for (line in res.stdout.lineSequence().drop(1)) {
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    val parts = trimmed.split(Regex("\\s+"), limit = 2)
                    if (parts.size < 2) continue
                    val uid = parts[0].toIntOrNull() ?: continue
                    val name = parts[1].trim()
                    if (name.isEmpty() || name.startsWith("[")) continue
                    if (!map.containsKey(uid)) map[uid] = name.take(48)
                }
                if (map.isNotEmpty()) {
                    processNames = map
                    _snapshot.value = _snapshot.value.copy(processNames = map)
                }
            }
            delay(6_000L)
        }
    }

    private suspend fun supervisorLoop() {
        while (currentCoroutineIsActive()) {
            prevRx.clear()
            prevTx.clear()
            prevTime = 0L
            prevIfRx.clear()
            prevIfTx.clear()
            prevIfTime = 0L
            ifaceRates = emptyMap()
            try {
                val process = startHelper()
                helper = process
                BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                    while (currentCoroutineIsActive()) {
                        val line = reader.readLine() ?: break
                        when {
                            line.startsWith("NGI|") -> handleInterfaceLine(line)
                            line.startsWith("NGD|") -> handleStatsLine(line)
                            line.startsWith("NGX|") -> handleNamesLine(line)
                            line.startsWith("NGE|") -> Log.w(TAG, "daemon error: $line")
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "stats helper unavailable: ${t.message}")
            } finally {
                runCatching { helper?.destroy() }
                helper = null
                prevRx.clear()
                prevTx.clear()
                prevTime = 0L
                prevIfRx.clear()
                prevIfTx.clear()
                prevIfTime = 0L
                ifaceRates = emptyMap()
            }
            if (!currentCoroutineIsActive()) break
            runDirectFallback(ticks = 3, intervalMs = 1000L)
            delay(1000L)
        }
    }

    private fun currentCoroutineIsActive(): Boolean = job?.isActive == true

    private fun startHelper(): Process {
        val apk = context.packageManager.getApplicationInfo(context.packageName, 0).sourceDir
        val cmd = "CLASSPATH=${RootShell.quote(apk)} app_process /system/bin ${StatsDaemonClass}"
        val process = ProcessBuilder("su", "-c", cmd).start()
        // Keep stdin open: the daemon exits when this pipe closes.
        Thread {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isNotBlank()) Log.d(TAG, "helper stderr: $line")
                    }
                }
            }
        }.apply { isDaemon = true; name = "ng-stats-stderr"; start() }
        return process
    }

    private fun handleStatsLine(line: String) {
        val parts = line.split('|')
        if (parts.size < 2) return
        val ts = parts[1].toLongOrNull() ?: return
        val dtMs = if (prevTime > 0L) (ts - prevTime).coerceIn(100L, 5000L) else 0L
        val dt = dtMs / 1000.0
        val map = HashMap<Int, UidStat>(parts.size)
        var totalRx = 0.0
        var totalTx = 0.0
        for (i in 2 until parts.size) {
            val f = parts[i].split(',')
            if (f.size < 5) continue
            val uid = f[0].toIntOrNull() ?: continue
            val rx = f[1].toLongOrNull() ?: continue
            val tx = f[2].toLongOrNull() ?: continue
            if (rx < 0L || tx < 0L) continue
            val tcp = f[3].toIntOrNull() ?: 0
            val udp = f[4].toIntOrNull() ?: 0
            val oldRx = prevRx[uid]
            val oldTx = prevTx[uid]
            val dRx = if (oldRx != null && rx >= oldRx) rx - oldRx else 0L
            val dTx = if (oldTx != null && tx >= oldTx) tx - oldTx else 0L
            val rxRate = if (dt > 0.0) dRx / dt else 0.0
            val txRate = if (dt > 0.0) dTx / dt else 0.0
            val active = tcp + udp > 0 || rxRate + txRate > 256.0
            val last = if (active) ts else (lastActive[uid] ?: 0L)
            lastActive[uid] = last
            prevRx[uid] = rx
            prevTx[uid] = tx
            totalRx += rxRate
            totalTx += txRate
            map[uid] = UidStat(
                rxRate = rxRate,
                txRate = txRate,
                rxTotal = rx,
                txTotal = tx,
                tcpSockets = tcp,
                udpSockets = udp,
                lastActiveAt = last,
            )
        }
        prevTime = ts
        val (hotspotDown, hotspotUp) = computeHotspotRates()
        _snapshot.value = StatsSnapshot(
            timestamp = ts,
            byUid = map,
            processNames = processNames,
            source = "KSU Root 桥接",
            totalRxRate = totalRx,
            totalTxRate = totalTx,
            hotspotRxRate = hotspotDown,
            hotspotTxRate = hotspotUp,
        )
    }

    private fun handleNamesLine(line: String) {
        val parts = line.split('|')
        val map = HashMap<Int, String>()
        for (i in 1 until parts.size) {
            val idx = parts[i].indexOf(',')
            if (idx <= 0) continue
            val uid = parts[i].substring(0, idx).toIntOrNull() ?: continue
            val name = parts[i].substring(idx + 1).trim()
            if (name.isNotEmpty()) map[uid] = name
        }
        if (map.isEmpty()) return
        processNames = map
        _snapshot.value = _snapshot.value.copy(processNames = map)
    }

    fun updateNetworkInterfaces(ifaces: Collection<String>) {
        knownNetworkIfaces = ifaces.toSet()
    }

    /**
     * NGI|ts|iface,rxBytes,txBytes|...
     */
    private fun handleInterfaceLine(line: String) {
        val parts = line.split('|')
        if (parts.size < 2) return
        val ts = parts[1].toLongOrNull() ?: return
        val dtMs = if (prevIfTime > 0L) (ts - prevIfTime).coerceIn(100L, 5000L) else 0L
        val dt = dtMs / 1000.0
        val rates = HashMap<String, IfaceRate>(parts.size)
        for (i in 2 until parts.size) {
            val f = parts[i].split(',')
            if (f.size < 3) continue
            val name = f[0].trim()
            if (name.isEmpty()) continue
            val rx = f[1].toLongOrNull() ?: continue
            val tx = f[2].toLongOrNull() ?: continue
            if (rx < 0L || tx < 0L) continue
            val oldRx = prevIfRx[name]
            val oldTx = prevIfTx[name]
            val dRx = if (oldRx != null && rx >= oldRx) rx - oldRx else 0L
            val dTx = if (oldTx != null && tx >= oldTx) tx - oldTx else 0L
            val rxRate = if (dt > 0.0) dRx / dt else 0.0
            val txRate = if (dt > 0.0) dTx / dt else 0.0
            prevIfRx[name] = rx
            prevIfTx[name] = tx
            rates[name] = IfaceRate(rxRate, txRate)
        }
        prevIfTime = ts
        ifaceRates = rates
    }

    /**
     * Tethering interfaces (softap / rndis / usb / bt-pan ...) are not part of any
     * ConnectivityManager network, so traffic over them is forwarded traffic that per-UID
     * TrafficStats cannot see. The tether interface tx rate is what hotspot clients
     * download, and its rx rate is what they upload.
     */
    private fun computeHotspotRates(): Pair<Double, Double> {
        val known = knownNetworkIfaces
        if (known.isEmpty() || ifaceRates.isEmpty()) return 0.0 to 0.0
        var down = 0.0
        var up = 0.0
        for ((name, rate) in ifaceRates) {
            if (name in known) continue
            if (isVirtualInterface(name)) continue
            down += rate.txRate
            up += rate.rxRate
        }
        if (down + up < StatsSnapshot.HOTSPOT_MIN_RATE) return 0.0 to 0.0
        return down to up
    }

    private fun isVirtualInterface(name: String): Boolean =
        VIRTUAL_IFACE_PREFIXES.any { name.startsWith(it, ignoreCase = true) }

    private suspend fun runDirectFallback(ticks: Int, intervalMs: Long) {
        val uids = uidProvider()
        var prevNow = 0L
        val localPrevRx = HashMap<Int, Long>()
        val localPrevTx = HashMap<Int, Long>()
        repeat(ticks) {
            if (!currentCoroutineIsActive()) return
            val now = System.currentTimeMillis()
            val dt = if (prevNow > 0L) (now - prevNow).coerceAtLeast(1L) / 1000.0 else 0.0
            if (prevNow == 0L) {
                localPrevRx.clear()
                localPrevTx.clear()
            }
            val map = HashMap<Int, UidStat>()
            var totalRx = 0.0
            var totalTx = 0.0
            for (uid in uids) {
                val rx = runCatching { TrafficStats.getUidRxBytes(uid) }.getOrDefault(-1L)
                val tx = runCatching { TrafficStats.getUidTxBytes(uid) }.getOrDefault(-1L)
                if (rx < 0L || tx < 0L) continue
                val oldRx = localPrevRx[uid] ?: 0L
                val oldTx = localPrevTx[uid] ?: 0L
                val rxRate = if (dt > 0.0 && rx >= oldRx) (rx - oldRx) / dt else 0.0
                val txRate = if (dt > 0.0 && tx >= oldTx) (tx - oldTx) / dt else 0.0
                localPrevRx[uid] = rx
                localPrevTx[uid] = tx
                if (rxRate + txRate > 200.0) lastActive[uid] = now
                totalRx += rxRate
                totalTx += txRate
                map[uid] = UidStat(
                    rxRate = rxRate,
                    txRate = txRate,
                    rxTotal = rx,
                    txTotal = tx,
                    lastActiveAt = lastActive[uid] ?: 0L,
                )
            }
            _snapshot.value = StatsSnapshot(
                timestamp = now,
                byUid = map,
                processNames = processNames,
                source = if (map.isEmpty()) "等待 Root 数据源…" else "应用内 TrafficStats（降级）",
                totalRxRate = totalRx,
                totalTxRate = totalTx,
            )
            prevNow = now
            delay(intervalMs)
        }
    }

    companion object {
        private const val TAG = "NetSentinelStats"
        private const val StatsDaemonClass = "com.kai.netsentinel.root.StatsDaemon"
        private val VIRTUAL_IFACE_PREFIXES = listOf(
            "lo", "tun", "ppp", "wg", "ipsec", "utun", "dummy", "ifb", "tunl",
            "gre", "gretap", "erspan", "sit", "ip6", "ip_vti", "ip6_vti", "ip6tnl",
            "ip6gre", "miw_oem", "p2p", "wifi-aware", "rmnet_ipa", "r_rmnet",
            "hwsim", "bond", "v4-", "v6-", "ap_br", "br",
        )
    }
}
