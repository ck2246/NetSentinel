package com.kai.netsentinel.core

import android.graphics.Bitmap

/** UIDs whose network access is tied to ADB, core system services or DNS. */
val CRITICAL_UIDS: Set<Int> = setOf(0, 1000, 1001, 1002, 2000, 1052)

fun isCriticalUid(uid: Int): Boolean = uid in CRITICAL_UIDS

enum class SortMode(val label: String, val shortLabel: String) {
    SPEED("按网络速率", "速率"),
    PACKAGE("按包名", "包名"),
    UPDATED("按更新时间", "更新"),
    INSTALLED("按安装时间", "安装"),
}

enum class SystemFilter(val label: String) {
    ALL("全部"),
    SYSTEM("系统"),
    USER("用户"),
}

data class AppRule(
    val uid: Int,
    val networkEnabled: Boolean = true,
    val allowWifi: Boolean = true,
    val allowMobile: Boolean = true,
    val allowVpn: Boolean = true,
    val backgroundEnabled: Boolean = true,
    val rateLimitKBps: Int = 0,
    val rateSlot: Int = 0,
) {
    val hasRateLimit: Boolean get() = networkEnabled && rateLimitKBps > 0
    val hasBackgroundRestriction: Boolean get() = !backgroundEnabled
    val isDefault: Boolean
        get() = networkEnabled && allowWifi && allowMobile && allowVpn && backgroundEnabled && rateLimitKBps == 0

    val networkTypeSummary: String
        get() = when {
            !networkEnabled -> "已断网"
            allowWifi && allowMobile && allowVpn -> "不限网络"
            !allowWifi && !allowMobile && !allowVpn -> "全部禁止"
            !allowWifi && !allowMobile && allowVpn -> "仅 VPN/代理"
            !allowWifi && allowMobile && !allowVpn -> "仅移动数据（禁 VPN）"
            allowWifi && !allowMobile && !allowVpn -> "仅 Wi-Fi（禁 VPN）"
            allowWifi && allowMobile && !allowVpn -> "Wi-Fi + 移动（禁 VPN）"
            allowWifi && !allowMobile && allowVpn -> "Wi-Fi + VPN（禁移动）"
            else -> "移动 + VPN（禁 Wi-Fi）"
        }
}

data class UidAppInfo(
    val uid: Int,
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val installTime: Long,
    val updateTime: Long,
    val versionName: String? = null,
    val icon: Bitmap? = null,
    val nativeProcess: String? = null,
    val packages: List<String> = emptyList(),
) {
    val isNativeProcess: Boolean get() = packageName.isEmpty()
    val sortKey: String get() = packageName.ifEmpty { "~uid:$uid" }
}

data class UidStat(
    val rxRate: Double = 0.0,
    val txRate: Double = 0.0,
    val rxTotal: Long = 0L,
    val txTotal: Long = 0L,
    val tcpSockets: Int = 0,
    val udpSockets: Int = 0,
    val lastActiveAt: Long = 0L,
) {
    val totalRate: Double get() = rxRate + txRate
    val socketCount: Int get() = tcpSockets + udpSockets

    fun isOnline(now: Long, recentWindowMs: Long = 5000L): Boolean =
        socketCount > 0 || totalRate > 128.0 || (lastActiveAt > 0L && now - lastActiveAt <= recentWindowMs)
}

data class StatsSnapshot(
    val timestamp: Long = 0L,
    val byUid: Map<Int, UidStat> = emptyMap(),
    val processNames: Map<Int, String> = emptyMap(),
    val source: String = "初始化中",
    val totalRxRate: Double = 0.0,
    val totalTxRate: Double = 0.0,
    /** 热点/网络共享下行（热点客户端下载方向，即手机转发给客户端的流量） */
    val hotspotRxRate: Double = 0.0,
    /** 热点/网络共享上行（热点客户端上传方向） */
    val hotspotTxRate: Double = 0.0,
) {
    val totalRate: Double get() = totalRxRate + totalTxRate
    val hotspotRate: Double get() = hotspotRxRate + hotspotTxRate
    val hasHotspotRate: Boolean get() = hotspotRate >= HOTSPOT_MIN_RATE
    /** 含热点共享的设备级总速率 */
    val deviceRxRate: Double get() = totalRxRate + hotspotRxRate
    val deviceTxRate: Double get() = totalTxRate + hotspotTxRate
    val deviceRate: Double get() = deviceRxRate + deviceTxRate

    companion object {
        const val HOTSPOT_MIN_RATE = 1024.0
    }
}

data class RootState(
    val checking: Boolean = true,
    val granted: Boolean = false,
    val manager: String = "",
    val androidVersion: String = "",
    val lsposedDetected: Boolean = false,
    val detail: String = "",
)

data class NetworkStatus(
    val connected: Boolean = false,
    val wifi: Boolean = false,
    val mobile: Boolean = false,
    val vpn: Boolean = false,
    val ethernet: Boolean = false,
    val interfaces: List<String> = emptyList(),
) {
    val label: String
        get() {
            if (!connected) return "未连接"
            val parts = buildList {
                if (vpn) add("VPN")
                if (wifi) add("Wi-Fi")
                if (mobile) add("移动数据")
                if (ethernet) add("以太网")
            }
            return parts.joinToString(" + ").ifEmpty { "未知网络" }
        }
}

data class EngineStatus(
    val applying: Boolean = false,
    val lastAppliedAt: Long = 0L,
    val lastError: String? = null,
    val tcApplied: Boolean = false,
    val backgroundBlockedCount: Int = 0,
)

data class UiEvent(val message: String, val isError: Boolean = false)

data class UiAppItem(
    val info: UidAppInfo,
    val rule: AppRule,
    val stat: UidStat,
)

sealed interface OverlayPermissionResult {
    data object Granted : OverlayPermissionResult
    data object NeedSettings : OverlayPermissionResult
    data class Error(val message: String) : OverlayPermissionResult
}
