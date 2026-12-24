package com.kai.netsentinel.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class AppRepository(private val context: Context) {
    private val _apps = MutableStateFlow<Map<Int, UidAppInfo>>(emptyMap())
    val apps: StateFlow<Map<Int, UidAppInfo>> = _apps

    private val iconCache = HashMap<String, Bitmap?>()

    @Suppress("DEPRECATION")
    suspend fun refresh() = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val packages: List<PackageInfo> = runCatching { pm.getInstalledPackages(0) }.getOrDefault(emptyList())
        if (packages.isEmpty()) return@withContext

        val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val pool = Executors.newFixedThreadPool(workers)
        val entries: List<PackageEntry> = try {
            pool.invokeAll(packages.map { pkg -> Callable { buildEntry(pm, pkg) } })
                .mapNotNull { future -> runCatching { future.get() }.getOrNull() }
        } finally {
            pool.shutdown()
        }

        val byUid = HashMap<Int, MutableList<PackageEntry>>()
        for (entry in entries) {
            byUid.getOrPut(entry.uid) { mutableListOf() }.add(entry)
        }

        val result = HashMap<Int, UidAppInfo>(byUid.size)
        for ((uid, list) in byUid) {
            val sorted = list.sortedWith(
                compareBy<PackageEntry>(
                    { if (it.packageName == "android") 0 else 1 },
                    { if (it.isSystem) 0 else 1 },
                    { it.packageName },
                )
            )
            val primary = sorted.first()
            result[uid] = UidAppInfo(
                uid = uid,
                packageName = primary.packageName,
                label = primary.label,
                isSystem = primary.isSystem,
                installTime = primary.installTime,
                updateTime = list.maxOf { it.updateTime },
                versionName = primary.versionName,
                icon = primary.icon,
                packages = list.map { it.packageName }.sorted(),
            )
        }

        synchronized(iconCache) {
            val validKeys = entries.map { it.iconKey }.toSet()
            iconCache.keys.retainAll(validKeys)
        }
        _apps.value = result
    }

    private fun buildEntry(pm: PackageManager, pkg: PackageInfo): PackageEntry? {
        val ai = pkg.applicationInfo ?: return null
        val isSystem = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
        val versionStamp = "${pkg.packageName}@${pkg.lastUpdateTime}"
        var cached = false
        var cachedIcon: Bitmap? = null
        synchronized(iconCache) {
            if (iconCache.containsKey(versionStamp)) {
                cached = true
                cachedIcon = iconCache[versionStamp]
            }
        }
        val icon: Bitmap? = if (cached) {
            cachedIcon
        } else {
            val loaded = runCatching { drawableToBitmap(ai.loadIcon(pm)) }.getOrNull()
            synchronized(iconCache) { iconCache[versionStamp] = loaded }
            loaded
        }
        return PackageEntry(
            uid = ai.uid,
            packageName = pkg.packageName,
            label = runCatching { ai.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg.packageName,
            isSystem = isSystem,
            installTime = pkg.firstInstallTime,
            updateTime = pkg.lastUpdateTime,
            versionName = pkg.versionName,
            icon = icon,
            iconKey = versionStamp,
        )
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        val size = 84
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }

    private data class PackageEntry(
        val uid: Int,
        val packageName: String,
        val label: String,
        val isSystem: Boolean,
        val installTime: Long,
        val updateTime: Long,
        val versionName: String?,
        val icon: Bitmap?,
        val iconKey: String,
    )
}
