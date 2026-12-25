package com.kai.netsentinel.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kai.netsentinel.core.AppRule
import com.kai.netsentinel.core.EngineStatus
import com.kai.netsentinel.core.NetworkStatus
import com.kai.netsentinel.core.OverlayPermissionResult
import com.kai.netsentinel.core.RootState
import com.kai.netsentinel.core.SentinelRuntime
import com.kai.netsentinel.core.SortMode
import com.kai.netsentinel.core.StatsSnapshot
import com.kai.netsentinel.core.SystemFilter
import com.kai.netsentinel.core.UiAppItem
import com.kai.netsentinel.core.UidAppInfo
import com.kai.netsentinel.core.UidStat
import com.kai.netsentinel.core.isCriticalUid
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(runtime: SentinelRuntime) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val apps by runtime.appRepository.apps.collectAsStateWithLifecycle()
    val stats by runtime.statsEngine.snapshot.collectAsStateWithLifecycle()
    val rules by runtime.ruleStore.rules.collectAsStateWithLifecycle()
    val rootState by runtime.rootState.collectAsStateWithLifecycle()
    val network by runtime.networkStatus.collectAsStateWithLifecycle()
    val engine by runtime.engineStatus.collectAsStateWithLifecycle()
    val floating by runtime.floatingEnabled.collectAsStateWithLifecycle()
    val history by runtime.speedHistory.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var systemFilter by rememberSaveable { mutableStateOf(SystemFilter.ALL) }
    var onlineOnly by rememberSaveable { mutableStateOf(true) }
    var sortMode by rememberSaveable { mutableStateOf(SortMode.SPEED) }
    var selectedUid by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingOverlay by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        runtime.events.collect { event ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(event.message)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                runtime.refreshAppsNow()
                runtime.refreshOverlayPermission()
                if (pendingOverlay && Settings.canDrawOverlays(context)) {
                    pendingOverlay = false
                    runtime.setFloatingEnabled(true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val now = stats.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()

    val combined: List<UiAppItem> = remember(apps, stats.byUid, stats.processNames, rules) {
        val map = HashMap<Int, UidAppInfo>(apps)
        for ((uid, name) in stats.processNames) {
            if (!map.containsKey(uid)) {
                map[uid] = UidAppInfo(
                    uid = uid,
                    packageName = "",
                    label = name,
                    isSystem = true,
                    installTime = 0L,
                    updateTime = 0L,
                    nativeProcess = name,
                )
            }
        }
        map.values.map { info ->
            UiAppItem(
                info = info,
                rule = rules[info.uid] ?: AppRule(info.uid),
                stat = stats.byUid[info.uid] ?: UidStat(),
            )
        }
    }

    val onlineCountAll = remember(combined, now) { combined.count { it.stat.isOnline(now) } }
    val controlledCount = remember(rules) { rules.values.count { !it.isDefault } }

    val filtered = remember(combined, query, systemFilter, onlineOnly, sortMode, now) {
        val q = query.trim().lowercase()
        combined.filter { item ->
            val sysOk = when (systemFilter) {
                SystemFilter.ALL -> true
                SystemFilter.SYSTEM -> item.info.isSystem
                SystemFilter.USER -> !item.info.isSystem
            }
            val onlineOk = !onlineOnly || item.stat.isOnline(now)
            val queryOk = q.isEmpty() ||
                item.info.label.lowercase().contains(q) ||
                item.info.packageName.lowercase().contains(q) ||
                item.info.uid.toString() == q
            sysOk && onlineOk && queryOk
        }.sortedWith(
            when (sortMode) {
                SortMode.SPEED -> compareByDescending<UiAppItem> { it.stat.totalRate }
                    .thenByDescending { it.stat.socketCount }
                    .thenBy { it.info.label.lowercase() }
                SortMode.PACKAGE -> compareBy<UiAppItem> { it.info.sortKey.lowercase() }
                SortMode.UPDATED -> compareByDescending<UiAppItem> { it.info.updateTime }
                    .thenBy { it.info.sortKey.lowercase() }
                SortMode.INSTALLED -> compareByDescending<UiAppItem> { it.info.installTime }
                    .thenBy { it.info.sortKey.lowercase() }
            }
        )
    }

    val toggleFloating: () -> Unit = {
        if (floating) {
            runtime.setFloatingEnabled(false)
        } else {
            scope.launch {
                when (val result = runtime.ensureOverlayPermission()) {
                    is OverlayPermissionResult.Granted -> runtime.setFloatingEnabled(true)
                    is OverlayPermissionResult.NeedSettings -> {
                        pendingOverlay = true
                        runtime.emitEvent("请在系统设置中允许“显示在其他应用上层”")
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                    is OverlayPermissionResult.Error -> runtime.emitEvent(result.message, isError = true)
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Palette.BgTop, Palette.BgBottom)))
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data -> SentinelSnackbar(data) }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                TopHeader(
                    rootState = rootState,
                    floating = floating,
                    onRootClick = { if (!rootState.granted && !rootState.checking) runtime.recheckRoot() },
                    onToggleFloating = toggleFloating,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "summary") {
                        SummaryCard(
                            stats = stats,
                            network = network,
                            history = history,
                            onlineCount = onlineCountAll,
                            controlledCount = controlledCount,
                            engine = engine,
                        )
                    }
                    if (rootState.checking || !rootState.granted) {
                        item(key = "root") {
                            RootBanner(rootState = rootState, onRetry = { runtime.recheckRoot() })
                        }
                    }
                    item(key = "filters") {
                        FilterBar(
                            query = query,
                            onQueryChange = { query = it },
                            systemFilter = systemFilter,
                            onSystemFilter = { systemFilter = it },
                            onlineOnly = onlineOnly,
                            onOnlineToggle = { onlineOnly = !onlineOnly },
                            sortMode = sortMode,
                            onSortMode = { sortMode = it },
                        )
                    }
                    item(key = "caption") {
                        ListCaption(
                            shown = filtered.size,
                            total = combined.size,
                            onlineOnly = onlineOnly,
                            controlledCount = controlledCount,
                            source = stats.source,
                            onResetAll = { confirmReset = true },
                        )
                    }
                    if (filtered.isEmpty()) {
                        item(key = "empty") {
                            EmptyState(
                                onlineOnly = onlineOnly,
                                hasQuery = query.isNotBlank(),
                                onShowAll = {
                                    onlineOnly = false
                                    query = ""
                                },
                            )
                        }
                    }
                    items(filtered, key = { it.info.uid }) { item ->
                        AppRow(
                            item = item,
                            now = now,
                            onClick = { selectedUid = item.info.uid },
                            onToggleNetwork = {
                                runtime.updateRule(item.info.uid) { it.copy(networkEnabled = !it.networkEnabled) }
                            },
                        )
                    }
                }
            }
        }

        val uid = selectedUid
        if (uid != null) {
            AppDetailSheet(
                uid = uid,
                runtime = runtime,
                fallback = combined.firstOrNull { it.info.uid == uid }?.info,
                onDismiss = { selectedUid = null },
            )
        }

        if (confirmReset) {
            AlertDialog(
                onDismissRequest = { confirmReset = false },
                containerColor = Palette.SurfaceRaised,
                titleContentColor = Palette.TextPrimary,
                textContentColor = Palette.TextSecondary,
                shape = RoundedCornerShape(24.dp),
                title = { Text("解除全部管控？", fontWeight = FontWeight.Bold) },
                text = { Text("将清空所有应用的断网、后台联网、网络类型与限速规则，并清理系统防火墙链、tc 队列和后台限制。") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmReset = false
                        runtime.resetAllRules()
                    }) { Text("全部解除", color = Palette.Amber, fontWeight = FontWeight.SemiBold) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmReset = false }) { Text("取消", color = Palette.TextSecondary) }
                },
            )
        }
    }
}

@Composable
private fun TopHeader(
    rootState: RootState,
    floating: Boolean,
    onRootClick: () -> Unit,
    onToggleFloating: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(60.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1A4553), Color(0xFF10263F)))),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(GlyphKind.SHIELD, Modifier.size(24.dp), Palette.Mint)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp)
        ) {
            Text(
                text = "流量哨兵",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = Palette.TextPrimary,
                letterSpacing = 0.4.sp,
            )
            Text(
                text = "实时网络管控 · NETSENTINEL",
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                color = Palette.TextMuted,
                letterSpacing = 0.7.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        RootChip(rootState, onRootClick)
        Spacer(Modifier.width(7.dp))
        FloatPill(floating, onToggleFloating)
    }
}

@Composable
private fun RootChip(rootState: RootState, onClick: () -> Unit) {
    val label: String
    val color: Color
    when {
        rootState.checking -> {
            label = "ROOT…"
            color = Palette.Amber
        }
        rootState.granted -> {
            label = when (rootState.manager) {
                "KernelSU" -> "KSU"
                "APatch" -> "APATCH"
                else -> "ROOT"
            }
            color = Palette.Mint
        }
        else -> {
            label = "未授权"
            color = Palette.Red
        }
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(5.dp))
            Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
        }
    }
}

@Composable
private fun FloatPill(floating: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (floating) Palette.Mint.copy(alpha = 0.16f) else Palette.SurfaceRaised,
        border = BorderStroke(1.dp, if (floating) Palette.Mint.copy(alpha = 0.5f) else Palette.CardBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(GlyphKind.FILTER, Modifier.size(12.dp), if (floating) Palette.Mint else Palette.TextSecondary)
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (floating) "浮窗中" else "浮窗",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (floating) Palette.Mint else Palette.TextSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SummaryCard(
    stats: StatsSnapshot,
    network: NetworkStatus,
    history: List<Float>,
    onlineCount: Int,
    controlledCount: Int,
    engine: EngineStatus,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF11283D), Color(0xFF0C1A2C), Color(0xFF0A1524))
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(Palette.Mint.copy(alpha = 0.35f), Palette.Blue.copy(alpha = 0.12f), Color.Transparent)
                ),
                shape = RoundedCornerShape(24.dp),
            )
            .padding(16.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PulsingDot()
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "实时总速率",
                            fontSize = 11.sp,
                            color = Palette.TextSecondary,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.6.sp,
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("↓", fontSize = 15.sp, color = Palette.Mint, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = formatRate(stats.deviceRxRate),
                            fontSize = 27.sp,
                            color = Palette.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            style = TextStyle(fontFeatureSettings = "tnum", fontSize = 27.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("↑", fontSize = 13.sp, color = Palette.Blue, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = formatRate(stats.deviceTxRate),
                            fontSize = 14.sp,
                            color = Palette.BlueSoft,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum", fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                    if (stats.hasHotspotRate) {
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "热点共享",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Palette.Amber,
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "↓${formatRate(stats.hotspotRxRate)}  ↑${formatRate(stats.hotspotTxRate)}",
                                fontSize = 10.5.sp,
                                color = Palette.Amber.copy(alpha = 0.92f),
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                style = TextStyle(fontFeatureSettings = "tnum", fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                            )
                        }
                    }
                }
                Sparkline(
                    values = history,
                    modifier = Modifier
                        .width(98.dp)
                        .height(60.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                NetworkPill(network)
                Spacer(Modifier.width(6.dp))
                InfoPill("$onlineCount 个联网中", Palette.Mint)
                Spacer(Modifier.width(6.dp))
                InfoPill("$controlledCount 项管控", if (controlledCount > 0) Palette.Amber else Palette.TextMuted)
            }
            Spacer(Modifier.height(9.dp))
            val engineText = when {
                engine.applying -> "规则同步中…"
                engine.lastError != null -> "规则异常：${engine.lastError}"
                engine.lastAppliedAt > 0L -> buildString {
                    append("规则已生效 ").append(formatClock(engine.lastAppliedAt))
                    if (engine.tcApplied) append(" · tc 整形启用")
                    if (engine.backgroundBlockedCount > 0) append(" · 后台阻断 ${engine.backgroundBlockedCount}")
                    append(" · 数据源 ").append(stats.source)
                }
                else -> "数据源 ${stats.source}"
            }
            Text(
                text = engineText,
                fontSize = 10.sp,
                color = if (engine.lastError != null) Palette.RedSoft else Palette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PulsingDot() {
    val transition = rememberInfiniteTransition(label = "live-pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1150, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "live-alpha",
    )
    Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(Palette.Mint.copy(alpha = 0.18f + 0.22f * pulse))
        )
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(Palette.Mint)
        )
    }
}

@Composable
private fun Sparkline(values: List<Float>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        for (i in 0..2) {
            val y = h * i / 2f
            drawLine(Color.White.copy(alpha = 0.055f), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }
        val data = if (values.size < 2) listOf(0f, 0f) else values.takeLast(40)
        val maxValue = (data.maxOrNull() ?: 0f).coerceAtLeast(2048f) * 1.18f
        val stepX = w / (data.size - 1)
        val points = data.mapIndexed { index, value ->
            val ratio = (value / maxValue).coerceIn(0f, 1f)
            Offset(index * stepX, h - 3f - ratio * (h - 10f))
        }
        val line = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val cur = points[i]
                val midX = (prev.x + cur.x) / 2f
                cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
            }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(
            path = fill,
            brush = Brush.verticalGradient(
                colors = listOf(Palette.Mint.copy(alpha = 0.28f), Palette.Mint.copy(alpha = 0f)),
                startY = 0f,
                endY = h,
            ),
        )
        drawPath(
            path = line,
            color = Palette.Mint,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        val last = points.last()
        drawCircle(Palette.Mint.copy(alpha = 0.25f), radius = 5.dp.toPx(), center = last)
        drawCircle(Color(0xFF0A1524), radius = 3.dp.toPx(), center = last)
        drawCircle(Palette.Mint, radius = 1.8.dp.toPx(), center = last)
    }
}

@Composable
private fun NetworkPill(network: NetworkStatus) {
    val glyph = when {
        network.vpn -> GlyphKind.VPN
        network.wifi -> GlyphKind.WIFI
        network.mobile -> GlyphKind.MOBILE
        else -> GlyphKind.INFO
    }
    val iface = network.interfaces.firstOrNull { name ->
        if (network.vpn) {
            name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("wg")
        } else {
            name.startsWith("wlan") || name.startsWith("rmnet_data") || name.startsWith("eth")
        }
    }
    val text = if (iface != null) "${network.label} · $iface" else network.label
    Surface(
        shape = RoundedCornerShape(50),
        color = Color.White.copy(alpha = 0.055f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(glyph, Modifier.size(12.dp), if (network.connected) Palette.Mint else Palette.TextMuted)
            Spacer(Modifier.width(4.dp))
            Text(
                text = text,
                fontSize = 10.sp,
                color = Palette.TextSecondary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 128.dp),
            )
        }
    }
}

@Composable
private fun InfoPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.10f),
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            color = color,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun RootBanner(rootState: RootState, onRetry: () -> Unit) {
    val color = if (rootState.checking) Palette.Amber else Palette.Red
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = color.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.34f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(if (rootState.checking) GlyphKind.REFRESH else GlyphKind.SHIELD, Modifier.size(18.dp), color)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp)
            ) {
                Text(
                    text = if (rootState.checking) "正在获取 Root 权限" else "需要 Root 权限（KernelSU / Magisk / APatch）",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (rootState.checking) Palette.Amber else Palette.RedSoft,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (rootState.checking) {
                        "请在弹出的超级用户授权窗口中点击“允许”，授权后会自动开始实时监控。"
                    } else if (rootState.detail.contains("Permission denied", true) || rootState.detail.contains("error=13")) {
                        "KernelSU 未放行本次请求：请打开 KernelSU 管理器 → 超级用户 → 流量哨兵，开启「超级用户」开关，再点「重新检测」。"
                    } else {
                        "请授予 Root 权限后点「重新检测」。若未弹出授权框，请在 KernelSU / Magisk 管理器中手动开启本应用的超级用户开关。"
                    },
                    fontSize = 11.sp,
                    color = Palette.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!rootState.checking) {
                Spacer(Modifier.width(6.dp))
                Surface(
                    onClick = onRetry,
                    shape = RoundedCornerShape(50),
                    color = color.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
                ) {
                    Text(
                        text = "重新检测",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Palette.RedSoft,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    systemFilter: SystemFilter,
    onSystemFilter: (SystemFilter) -> Unit,
    onlineOnly: Boolean,
    onOnlineToggle: () -> Unit,
    sortMode: SortMode,
    onSortMode: (SortMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SystemSegmented(
                selected = systemFilter,
                onSelect = onSystemFilter,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            OnlineToggle(onlineOnly, onOnlineToggle)
            Spacer(Modifier.width(6.dp))
            SortButton(sortMode, onSortMode)
        }
        SearchField(query, onQueryChange)
    }
}

@Composable
private fun SystemSegmented(
    selected: SystemFilter,
    onSelect: (SystemFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0C1627),
        border = BorderStroke(1.dp, Palette.CardBorder),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SystemFilter.entries.forEach { filter ->
                val active = filter == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (active) Palette.Mint.copy(alpha = 0.16f) else Color.Transparent)
                        .then(
                            if (active) Modifier.border(1.dp, Palette.Mint.copy(alpha = 0.32f), RoundedCornerShape(11.dp))
                            else Modifier
                        )
                        .clickable { onSelect(filter) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = filter.label,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) Palette.Mint else Palette.TextSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun OnlineToggle(onlineOnly: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (onlineOnly) Palette.Mint.copy(alpha = 0.13f) else Color(0xFF0C1627),
        border = BorderStroke(1.dp, if (onlineOnly) Palette.Mint.copy(alpha = 0.38f) else Palette.CardBorder),
    ) {
        Row(
            modifier = Modifier
                .height(38.dp)
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (onlineOnly) Palette.Mint else Palette.TextMuted)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (onlineOnly) "仅联网" else "全部",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (onlineOnly) Palette.Mint else Palette.TextSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SortButton(sortMode: SortMode, onSelect: (SortMode) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0C1627),
            border = BorderStroke(1.dp, Palette.CardBorder),
        ) {
            Row(
                modifier = Modifier
                    .height(38.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(GlyphKind.SORT, Modifier.size(13.dp), Palette.TextSecondary)
                Spacer(Modifier.width(4.dp))
                Text(sortMode.shortLabel, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextSecondary, maxLines = 1)
                Spacer(Modifier.width(1.dp))
                Glyph(GlyphKind.CHEVRON_DOWN, Modifier.size(12.dp), Palette.TextMuted)
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = Palette.SurfaceRaised,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Palette.CardBorder),
        ) {
            SortMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = mode.label,
                            fontSize = 13.sp,
                            color = if (mode == sortMode) Palette.Mint else Palette.TextPrimary,
                            fontWeight = if (mode == sortMode) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    trailingIcon = {
                        if (mode == sortMode) Glyph(GlyphKind.CHECK, Modifier.size(16.dp), Palette.Mint)
                    },
                    onClick = {
                        onSelect(mode)
                        expanded = false
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = TextStyle(color = Palette.TextPrimary, fontSize = 13.sp),
        cursorBrush = SolidColor(Palette.Mint),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0C1627))
                    .border(1.dp, Palette.CardBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(GlyphKind.SEARCH, Modifier.size(16.dp), Palette.TextMuted)
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text("搜索应用名 / 包名 / UID", fontSize = 12.5.sp, color = Palette.TextMuted)
                    }
                    innerTextField()
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable { onQueryChange("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(GlyphKind.CLOSE, Modifier.size(13.dp), Palette.TextSecondary)
                    }
                }
            }
        },
    )
}

@Composable
private fun ListCaption(
    shown: Int,
    total: Int,
    onlineOnly: Boolean,
    controlledCount: Int,
    source: String,
    onResetAll: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (total == 0) {
                "正在读取应用列表…"
            } else {
                "显示 $shown / 共 $total 个${if (onlineOnly) " · 仅联网" else " · 全部应用"}"
            },
            fontSize = 11.sp,
            color = Palette.TextMuted,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (controlledCount > 0) {
            Surface(
                onClick = onResetAll,
                shape = RoundedCornerShape(50),
                color = Palette.Amber.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, Palette.Amber.copy(alpha = 0.28f)),
            ) {
                Text(
                    text = "全部解除",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.Amber,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        } else {
            Text(
                text = "数据源：$source",
                fontSize = 10.5.sp,
                color = Palette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 170.dp),
            )
        }
    }
}

private data class BadgeSpec(val text: String, val color: Color)

private fun badgesFor(rule: AppRule): List<BadgeSpec> {
    val list = ArrayList<BadgeSpec>()
    if (!rule.networkEnabled) {
        list.add(BadgeSpec("已断网", Palette.Red))
    } else {
        when {
            !rule.allowWifi && !rule.allowMobile && !rule.allowVpn -> list.add(BadgeSpec("全部禁止", Palette.Red))
            !rule.allowWifi && !rule.allowMobile && rule.allowVpn -> list.add(BadgeSpec("仅 VPN", Palette.Violet))
            !rule.allowWifi && rule.allowMobile && !rule.allowVpn -> list.add(BadgeSpec("仅移动", Palette.Amber))
            rule.allowWifi && !rule.allowMobile && !rule.allowVpn -> list.add(BadgeSpec("仅 Wi-Fi", Palette.Blue))
            else -> {
                if (!rule.allowWifi) list.add(BadgeSpec("禁 Wi-Fi", Palette.Blue))
                if (!rule.allowMobile) list.add(BadgeSpec("禁移动", Palette.Amber))
                if (!rule.allowVpn) list.add(BadgeSpec("禁 VPN", Palette.Violet))
            }
        }
        if (rule.rateLimitKBps > 0) list.add(BadgeSpec("限速 ${formatLimit(rule.rateLimitKBps)}", Palette.Amber))
    }
    if (!rule.backgroundEnabled) list.add(BadgeSpec("后台禁网", Palette.Amber))
    return list
}

@Composable
private fun AppRow(
    item: UiAppItem,
    now: Long,
    onClick: () -> Unit,
    onToggleNetwork: () -> Unit,
) {
    val rule = item.rule
    val stat = item.stat
    val online = stat.isOnline(now)
    val accent = when {
        !rule.networkEnabled -> Palette.Red
        rule.hasRateLimit || !rule.backgroundEnabled || !(rule.allowWifi && rule.allowMobile && rule.allowVpn) -> Palette.Amber
        online -> Palette.Mint
        else -> Palette.TextMuted
    }
    var confirmCritical by remember(item.info.uid) { mutableStateOf(false) }
    Box {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFF0D1829).copy(alpha = 0.94f),
        border = BorderStroke(1.dp, accent.copy(alpha = if (online || !rule.isDefault) 0.28f else 0.14f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(50))
                    .background(accent)
            )
            Spacer(Modifier.width(9.dp))
            AppIcon(item.info, 44.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.info.label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Palette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.info.isSystem) {
                        Spacer(Modifier.width(5.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF1B2E48))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text("系统", fontSize = 9.sp, color = Palette.TextSecondary, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.height(1.dp))
                Text(
                    text = if (item.info.isNativeProcess) "系统进程 · UID ${item.info.uid}" else item.info.packageName,
                    fontSize = 11.sp,
                    color = Palette.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val badges = badgesFor(rule)
                if (badges.isNotEmpty()) {
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        badges.take(3).forEach { badge ->
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(badge.color.copy(alpha = 0.14f))
                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = badge.text,
                                    fontSize = 9.5.sp,
                                    color = badge.color,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (badges.size > 3) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                            ) {
                                Text("+${badges.size - 3}", fontSize = 9.5.sp, color = Palette.TextMuted, maxLines = 1)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "↓ ${formatRateShort(stat.rxRate)}/s",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (stat.rxRate > 0.5) Palette.Mint else Palette.TextMuted,
                    maxLines = 1,
                    style = TextStyle(fontFeatureSettings = "tnum", fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                )
                Text(
                    text = "↑ ${formatRateShort(stat.txRate)}/s",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (stat.txRate > 0.5) Palette.Blue else Palette.TextMuted,
                    maxLines = 1,
                    style = TextStyle(fontFeatureSettings = "tnum", fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        stat.socketCount > 0 -> "${stat.socketCount} 个连接"
                        stat.totalRate > 0.5 -> "传输中"
                        else -> "空闲"
                    },
                    fontSize = 9.5.sp,
                    color = if (online) Palette.MintSoft.copy(alpha = 0.75f) else Palette.TextMuted,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(5.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (rule.networkEnabled) Palette.Mint.copy(alpha = 0.13f) else Palette.Red.copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        (if (rule.networkEnabled) Palette.Mint else Palette.Red).copy(alpha = 0.36f),
                        CircleShape,
                    )
                    .clickable {
                        if (rule.networkEnabled && isCriticalUid(item.info.uid)) {
                            confirmCritical = true
                        } else {
                            onToggleNetwork()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    kind = GlyphKind.POWER,
                    modifier = Modifier.size(17.dp),
                    tint = if (rule.networkEnabled) Palette.Mint else Palette.Red,
                )
            }
        }
    }
    if (confirmCritical) {
        AlertDialog(
            onDismissRequest = { confirmCritical = false },
            containerColor = Palette.SurfaceRaised,
            titleContentColor = Palette.TextPrimary,
            textContentColor = Palette.TextSecondary,
            shape = RoundedCornerShape(24.dp),
            title = { Text("限制系统关键进程？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "「${item.info.label}」(UID ${item.info.uid}) 属于系统关键组件（ADB / 核心服务 / DNS）。" +
                        "断网可能导致无线 ADB 断开、系统异常或无法解析域名，确定要继续吗？"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmCritical = false
                    onToggleNetwork()
                }) { Text("仍然断网", color = Palette.Red, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCritical = false }) { Text("取消", color = Palette.TextSecondary) }
            },
        )
    }
    }
}

@Composable
fun AppIcon(info: UidAppInfo, size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(13.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1C3554), Color(0xFF12233B)))),
        contentAlignment = Alignment.Center,
    ) {
        val icon = info.icon
        if (icon != null) {
            Image(
                bitmap = icon.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(13.dp)),
            )
        } else {
            Text(
                text = (info.label.firstOrNull()?.toString() ?: "?").uppercase(),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = if (info.isNativeProcess) Palette.Blue else Palette.Mint,
            )
        }
    }
}

@Composable
private fun EmptyState(onlineOnly: Boolean, hasQuery: Boolean, onShowAll: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 26.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Palette.SurfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(if (hasQuery) GlyphKind.SEARCH else GlyphKind.WIFI, Modifier.size(24.dp), Palette.TextMuted)
        }
        Spacer(Modifier.height(10.dp))
        Text("没有符合条件的应用", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextSecondary)
        Spacer(Modifier.height(4.dp))
        Text(
            text = when {
                hasQuery -> "换个关键词试试，或清空搜索条件"
                onlineOnly -> "当前没有活跃的联网应用，可切换到全部应用查看已安装应用"
                else -> "设备上暂无可显示的应用"
            },
            fontSize = 11.5.sp,
            color = Palette.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        if (onlineOnly || hasQuery) {
            Spacer(Modifier.height(12.dp))
            Surface(
                onClick = onShowAll,
                shape = RoundedCornerShape(50),
                color = Palette.Mint.copy(alpha = 0.13f),
                border = BorderStroke(1.dp, Palette.Mint.copy(alpha = 0.34f)),
            ) {
                Text(
                    text = "查看全部应用",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.Mint,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SentinelSnackbar(data: SnackbarData) {
    val message = data.visuals.message
    val isError = message.contains("失败") || message.contains("异常") || message.contains("未获取") || message.contains("未授予")
    val color = if (isError) Palette.Red else Palette.Mint
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF132238),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(GlyphKind.INFO, Modifier.size(16.dp), color)
            Spacer(Modifier.width(8.dp))
            Text(message, fontSize = 12.5.sp, color = Palette.TextPrimary)
        }
    }
}
