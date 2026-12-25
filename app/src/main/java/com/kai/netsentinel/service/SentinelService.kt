package com.kai.netsentinel.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.kai.netsentinel.MainActivity
import com.kai.netsentinel.R
import com.kai.netsentinel.SentinelApp
import com.kai.netsentinel.core.OverlayPermissionResult
import com.kai.netsentinel.core.SentinelRuntime
import com.kai.netsentinel.core.StatsSnapshot
import com.kai.netsentinel.overlay.FloatingOverlay
import com.kai.netsentinel.ui.formatRate
import com.kai.netsentinel.ui.formatRateShort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SentinelService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var runtime: SentinelRuntime
    private var overlay: FloatingOverlay? = null
    private var lastNotificationAt = 0L
    private var overlayGrantJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        runtime = (application as SentinelApp).runtime
        createChannel()
        startInForeground(runtime.statsEngine.snapshot.value)
        runtime.start()
        overlay = FloatingOverlay(this, runtime)
        observeFloatingState()
        scope.launch {
            runtime.statsEngine.snapshot.collect { snap ->
                overlay?.onTick()
                maybeUpdateNotification(snap)
            }
        }
        scope.launch { runtime.appRepository.apps.collect { overlay?.onTick() } }
        scope.launch { runtime.ruleStore.rules.collect { overlay?.onTick() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runtime.start()
        runtime.refreshAppsNow()
        return START_STICKY
    }

    override fun onDestroy() {
        overlayGrantJob?.cancel()
        overlay?.hide()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeFloatingState() {
        scope.launch {
            runtime.floatingEnabled.collectLatest { enabled ->
                overlayGrantJob?.cancel()
                if (!enabled) {
                    overlay?.hide()
                    return@collectLatest
                }
                if (Settings.canDrawOverlays(this@SentinelService)) {
                    runtime.refreshOverlayPermission()
                    overlay?.show()
                } else {
                    overlayGrantJob = scope.launch(Dispatchers.IO) {
                        val result = runtime.ensureOverlayPermission()
                        withContext(Dispatchers.Main.immediate) {
                            if (result is OverlayPermissionResult.Granted) {
                                overlay?.show()
                            } else {
                                runtime.setFloatingEnabled(false)
                                runtime.emitEvent("未授予悬浮窗权限，已关闭悬浮窗", isError = true)
                            }
                        }
                    }
                }
            }
        }
        scope.launch {
            runtime.overlayPermissionOk.collect { ok ->
                if (ok && runtime.floatingEnabled.value) {
                    overlay?.show()
                } else if (!ok) {
                    overlay?.hide()
                }
            }
        }
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    private fun startInForeground(snapshot: StatsSnapshot) {
        val notification = buildNotification(snapshot)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun maybeUpdateNotification(snapshot: StatsSnapshot) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotificationAt < 2000L) return
        lastNotificationAt = now
        runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(snapshot))
        }
    }

    private fun buildNotification(snapshot: StatsSnapshot): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val activeCount = snapshot.byUid.count { it.value.socketCount > 0 || it.value.totalRate > 128.0 }
        val text = buildString {
            append("↓ ").append(formatRate(snapshot.deviceRxRate))
            append("   ↑ ").append(formatRate(snapshot.deviceTxRate))
            append(" · ").append(activeCount).append(" 个联网中")
            if (snapshot.hasHotspotRate) {
                append(" · 热点 ↓").append(formatRateShort(snapshot.hotspotRxRate))
                    .append("/s ↑").append(formatRateShort(snapshot.hotspotTxRate)).append("/s")
            }
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("流量哨兵正在守护网络")
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "sentinel_monitor"
        private const val NOTIFICATION_ID = 4201

        fun start(context: Context) {
            val intent = Intent(context, SentinelService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
