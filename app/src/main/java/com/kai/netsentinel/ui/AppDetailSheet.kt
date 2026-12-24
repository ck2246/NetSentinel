package com.kai.netsentinel.ui

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kai.netsentinel.core.AppRule
import com.kai.netsentinel.core.RuleStore
import com.kai.netsentinel.core.SentinelRuntime
import com.kai.netsentinel.core.UidAppInfo
import com.kai.netsentinel.core.UidStat
import com.kai.netsentinel.core.isCriticalUid
import kotlinx.coroutines.delay

private data class NetworkPreset(val label: String, val wifi: Boolean, val mobile: Boolean, val vpn: Boolean)

private val NETWORK_PRESETS = listOf(
    NetworkPreset("不限", true, true, true),
    NetworkPreset("仅 Wi-Fi", true, false, false),
    NetworkPreset("仅移动", false, true, false),
    NetworkPreset("仅 VPN", false, false, true),
    NetworkPreset("禁 VPN", true, true, false),
    NetworkPreset("禁 Wi-Fi", false, true, true),
    NetworkPreset("禁移动", true, false, true),
)

private val RATE_PRESETS = listOf(0, 64, 128, 256, 512, 1024, 2048, 4096)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun AppDetailSheet(
    uid: Int,
    runtime: SentinelRuntime,
    fallback: UidAppInfo?,
    onDismiss: () -> Unit,
) {
    val apps by runtime.appRepository.apps.collectAsStateWithLifecycle()
    val stats by runtime.statsEngine.snapshot.collectAsStateWithLifecycle()
    val rules by runtime.ruleStore.rules.collectAsStateWithLifecycle()

    val info = apps[uid] ?: fallback
    if (info == null) {
        LaunchedEffect(uid) { onDismiss() }
        return
    }
    val rule = rules[uid] ?: AppRule(uid)
    val stat = stats.byUid[uid] ?: UidStat()
    val now = stats.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()

    var customLimit by remember(uid) { mutableStateOf(if (rule.rateLimitKBps > 0) rule.rateLimitKBps.toString() else "") }
    var confirmDisable by remember(uid) { mutableStateOf(false) }
    var hideImeTick by remember(uid) { mutableStateOf(0) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val view = LocalView.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val critical = isCriticalUid(uid)

    fun hideIme() {
        focus.clearFocus(force = true)
        keyboard?.hide()
        ViewCompat.getWindowInsetsController(view)?.hide(WindowInsetsCompat.Type.ime())
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
        hideImeTick++
    }

    LaunchedEffect(hideImeTick) {
        if (hideImeTick > 0) {
            delay(140L)
            focus.clearFocus(force = true)
            keyboard?.hide()
            ViewCompat.getWindowInsetsController(view)?.hide(WindowInsetsCompat.Type.ime())
            val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }

    fun applyCustomLimit() {
        val value = customLimit.toIntOrNull() ?: return
        if (value in 1..RuleStore.MAX_RATE_KBPS) {
            runtime.updateRule(uid) { it.copy(rateLimitKBps = value) }
            hideIme()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Palette.Surface,
        contentColor = Palette.TextPrimary,
        scrimColor = Color(0xCC02060D),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Palette.TextMuted.copy(alpha = 0.5f)) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            DetailHeader(info, rule, stat, now)
            LiveStatsRow(stat)

            if (critical) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Palette.Amber.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, Palette.Amber.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Glyph(GlyphKind.SHIELD, Modifier.size(16.dp), Palette.Amber)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "系统关键进程（UID $uid）：限制联网可能导致无线 ADB 断开、系统服务异常或无法解析域名，请谨慎操作。",
                            fontSize = 11.sp,
                            color = Palette.Amber,
                            lineHeight = 15.5.sp,
                        )
                    }
                }
            }

            ControlRowCard(
                title = "联网权限",
                subtitle = if (rule.networkEnabled) {
                    "允许该应用访问网络，但仍受下方“网络类型”约束。"
                } else {
                    "已阻断该应用的全部对外流量（本机回环 127.0.0.1 不受影响）。"
                },
                accent = if (rule.networkEnabled) Palette.Mint else Palette.Red,
                subtitleColor = if (rule.networkEnabled) Palette.TextSecondary else Palette.RedSoft,
                trailing = {
                    SentinelSwitch(rule.networkEnabled) { checked ->
                        if (!checked && critical) {
                            confirmDisable = true
                        } else {
                            runtime.updateRule(uid) { it.copy(networkEnabled = checked) }
                        }
                    }
                },
            )

            SectionCard(
                title = "网络类型",
                accent = Palette.Blue,
                trailing = {
                    Text(
                        text = rule.networkTypeSummary,
                        fontSize = 11.sp,
                        color = when {
                            !rule.networkEnabled -> Palette.RedSoft
                            !(rule.allowWifi && rule.allowMobile && rule.allowVpn) -> Palette.Amber
                            else -> Palette.TextSecondary
                        },
                        maxLines = 1,
                    )
                },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (rule.networkEnabled) 1f else 0.45f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TypeTile(
                        label = "Wi-Fi",
                        glyph = GlyphKind.WIFI,
                        color = Palette.Blue,
                        selected = rule.allowWifi,
                        enabled = rule.networkEnabled,
                        modifier = Modifier.weight(1f),
                        onClick = { runtime.updateRule(uid) { it.copy(allowWifi = !it.allowWifi) } },
                    )
                    TypeTile(
                        label = "移动数据",
                        glyph = GlyphKind.MOBILE,
                        color = Palette.Amber,
                        selected = rule.allowMobile,
                        enabled = rule.networkEnabled,
                        modifier = Modifier.weight(1f),
                        onClick = { runtime.updateRule(uid) { it.copy(allowMobile = !it.allowMobile) } },
                    )
                    TypeTile(
                        label = "VPN/代理",
                        glyph = GlyphKind.VPN,
                        color = Palette.Violet,
                        selected = rule.allowVpn,
                        enabled = rule.networkEnabled,
                        modifier = Modifier.weight(1f),
                        onClick = { runtime.updateRule(uid) { it.copy(allowVpn = !it.allowVpn) } },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (rule.networkEnabled) 1f else 0.45f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NETWORK_PRESETS.forEach { preset ->
                        val selected = rule.allowWifi == preset.wifi && rule.allowMobile == preset.mobile && rule.allowVpn == preset.vpn
                        PresetChip(
                            label = preset.label,
                            selected = selected,
                            enabled = rule.networkEnabled,
                            onClick = {
                                runtime.updateRule(uid) {
                                    it.copy(allowWifi = preset.wifi, allowMobile = preset.mobile, allowVpn = preset.vpn)
                                }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(9.dp))
                Text(
                    text = "仅 VPN/代理：只放行经 tun / ppp / wg 等 VPN 接口的流量，未走 VPN 时等同断网；禁 VPN 则阻断进入 VPN 隧道的流量。",
                    fontSize = 10.5.sp,
                    color = Palette.TextMuted,
                    lineHeight = 15.5.sp,
                )
            }

            ControlRowCard(
                title = "后台联网",
                subtitle = if (rule.backgroundEnabled) {
                    "允许应用在后台使用网络；切到后台不会被额外阻断。"
                } else {
                    "应用退到后台后立即阻断联网，回到前台自动放行；同时写入系统后台限制。"
                },
                accent = if (rule.backgroundEnabled) Palette.Mint else Palette.Amber,
                subtitleColor = if (rule.backgroundEnabled) Palette.TextSecondary else Palette.Amber,
                trailing = {
                    SentinelSwitch(rule.backgroundEnabled) { checked ->
                        runtime.updateRule(uid) { it.copy(backgroundEnabled = checked) }
                    }
                },
            )

            SectionCard(
                title = "网速限制",
                accent = Palette.Amber,
                trailing = {
                    Text(
                        text = formatLimit(rule.rateLimitKBps),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (rule.rateLimitKBps > 0) Palette.Amber else Palette.TextMuted,
                    )
                },
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RATE_PRESETS.forEach { kbps ->
                        PresetChip(
                            label = if (kbps == 0) "不限速" else "$kbps KB/s",
                            selected = rule.rateLimitKBps == kbps,
                            enabled = true,
                            onClick = {
                                customLimit = ""
                                runtime.updateRule(uid) { it.copy(rateLimitKBps = kbps) }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                val parsed = customLimit.toIntOrNull()
                val validCustom = parsed != null && parsed in 1..RuleStore.MAX_RATE_KBPS
                val showError = customLimit.isNotEmpty() && !validCustom
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = customLimit,
                        onValueChange = { value ->
                            if (value.length <= 6 && value.all { it.isDigit() }) customLimit = value
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("自定义 KB/s", fontSize = 11.sp) },
                        placeholder = { Text("如 300", fontSize = 12.sp, color = Palette.TextMuted) },
                        isError = showError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { applyCustomLimit() }),
                        textStyle = TextStyle(color = Palette.TextPrimary, fontSize = 13.sp, fontFeatureSettings = "tnum"),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Palette.Mint,
                            unfocusedBorderColor = Palette.CardBorder,
                            errorBorderColor = Palette.Red,
                            focusedLabelColor = Palette.Mint,
                            unfocusedLabelColor = Palette.TextMuted,
                            cursorColor = Palette.Mint,
                            focusedContainerColor = Color(0xFF0C1627),
                            unfocusedContainerColor = Color(0xFF0C1627),
                            focusedTextColor = Palette.TextPrimary,
                            unfocusedTextColor = Palette.TextPrimary,
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { applyCustomLimit() },
                        enabled = validCustom,
                        modifier = Modifier.height(54.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.Mint,
                            contentColor = Color(0xFF04231F),
                            disabledContainerColor = Palette.SurfaceHigh,
                            disabledContentColor = Palette.TextMuted,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        Text("应用", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
                if (showError) {
                    Spacer(Modifier.height(4.dp))
                    Text("请输入 1–${RuleStore.MAX_RATE_KBPS} 之间的整数；0 表示不限速", fontSize = 10.5.sp, color = Palette.RedSoft)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "单位 KB/s（1 KB/s = 8 kbit/s）。上传由 tc 令牌桶整形，下载通过连接标记 + hashlimit 限流。对已建立的连接，新限速约 1–2 秒后生效。",
                    fontSize = 10.5.sp,
                    color = Palette.TextMuted,
                    lineHeight = 15.5.sp,
                )
                if (!rule.networkEnabled) {
                    Spacer(Modifier.height(4.dp))
                    Text("当前“联网权限”已关闭，限速配置会保存，但恢复联网后才生效。", fontSize = 10.5.sp, color = Palette.Amber)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        runtime.resetRule(uid)
                        customLimit = ""
                        hideIme()
                    },
                    enabled = !rule.isDefault,
                ) {
                    Text(
                        text = "恢复默认",
                        color = if (rule.isDefault) Palette.TextMuted else Palette.Amber,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Mint, contentColor = Color(0xFF04231F)),
                    contentPadding = PaddingValues(horizontal = 26.dp, vertical = 11.dp),
                ) {
                    Text("完成", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (confirmDisable) {
        AlertDialog(
            onDismissRequest = { confirmDisable = false },
            containerColor = Palette.SurfaceRaised,
            titleContentColor = Palette.TextPrimary,
            textContentColor = Palette.TextSecondary,
            shape = RoundedCornerShape(24.dp),
            title = { Text("限制系统关键进程？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "「${info.label}」(UID $uid) 属于系统关键组件（ADB / 核心服务 / DNS）。" +
                        "断网可能导致无线 ADB 断开、系统异常或无法解析域名，确定要继续吗？"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDisable = false
                    runtime.updateRule(uid) { it.copy(networkEnabled = false) }
                }) { Text("仍然断网", color = Palette.Red, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisable = false }) { Text("取消", color = Palette.TextSecondary) }
            },
        )
    }
}

@Composable
private fun DetailHeader(info: UidAppInfo, rule: AppRule, stat: UidStat, now: Long) {
    val statusText: String
    val statusColor: Color
    when {
        !rule.networkEnabled -> {
            statusText = "已断网"
            statusColor = Palette.Red
        }
        !(rule.allowWifi && rule.allowMobile && rule.allowVpn) -> {
            statusText = "受限联网"
            statusColor = Palette.Amber
        }
        stat.isOnline(now) -> {
            statusText = "联网中"
            statusColor = Palette.Mint
        }
        else -> {
            statusText = "空闲"
            statusColor = Palette.TextMuted
        }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(info, 56.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = info.label,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = Palette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (info.isSystem) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF1B2E48))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text("系统", fontSize = 9.5.sp, color = Palette.TextSecondary, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                Spacer(Modifier.height(1.dp))
                Text(
                    text = if (info.isNativeProcess) "系统进程 · ${info.nativeProcess ?: info.label}" else info.packageName,
                    fontSize = 11.5.sp,
                    color = Palette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("UID ${info.uid}", fontSize = 10.5.sp, color = Palette.TextMuted)
                    val version = info.versionName
                    if (!version.isNullOrBlank()) {
                        Text("  ·  v$version", fontSize = 10.5.sp, color = Palette.TextMuted, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = statusColor.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(statusText, fontSize = 10.5.sp, color = statusColor, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = "安装 ${formatDate(info.installTime)}  ·  更新 ${formatDate(info.updateTime)}" +
                if (info.packages.size > 1) "  ·  共享 UID ${info.packages.size} 个包" else "",
            fontSize = 10.5.sp,
            color = Palette.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LiveStatsRow(stat: UidStat) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Palette.SurfaceRaised.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, Palette.CardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiveCell("实时下行", formatRate(stat.rxRate), Palette.Mint, Modifier.weight(1.15f))
            LiveCell("实时上行", formatRate(stat.txRate), Palette.Blue, Modifier.weight(1.15f))
            LiveCell("活跃连接", "${stat.socketCount}", Palette.TextPrimary, Modifier.weight(0.8f))
        }
    }
}

@Composable
private fun LiveCell(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 10.sp, color = Palette.TextMuted)
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            color = color,
            maxLines = 1,
            style = TextStyle(fontFeatureSettings = "tnum", fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun ControlRowCard(
    title: String,
    subtitle: String,
    accent: Color,
    subtitleColor: Color,
    trailing: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Palette.Surface.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, Palette.CardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(42.dp)
                    .clip(RoundedCornerShape(50))
                    .background(accent)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, fontSize = 11.sp, color = subtitleColor, lineHeight = 15.5.sp)
            }
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    accent: Color,
    trailing: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Palette.Surface.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, Palette.CardBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(50))
                        .background(accent)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                trailing()
            }
            Spacer(Modifier.height(11.dp))
            content()
        }
    }
}

@Composable
private fun TypeTile(
    label: String,
    glyph: GlyphKind,
    color: Color,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (selected) color.copy(alpha = 0.15f) else Color(0xFF0E1A2C))
            .border(1.dp, if (selected) color.copy(alpha = 0.55f) else Palette.CardBorder, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(glyph, Modifier.size(16.dp), if (selected) color else Palette.TextMuted)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (selected) color else Palette.TextPrimary, maxLines = 1)
        Spacer(Modifier.height(1.dp))
        Text(
            text = if (selected) "允许" else "禁止",
            fontSize = 9.5.sp,
            color = if (selected) color.copy(alpha = 0.9f) else Palette.TextMuted,
            maxLines = 1,
        )
    }
}

@Composable
private fun PresetChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Palette.Mint.copy(alpha = 0.15f) else Color(0xFF0E1A2C))
            .border(1.dp, if (selected) Palette.Mint.copy(alpha = 0.48f) else Palette.CardBorder, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Palette.Mint else Palette.TextSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun SentinelSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color(0xFF04231F),
            checkedTrackColor = Palette.Mint,
            checkedBorderColor = Palette.Mint,
            uncheckedThumbColor = Palette.TextSecondary,
            uncheckedTrackColor = Palette.SurfaceHigh,
            uncheckedBorderColor = Palette.CardBorder,
        ),
    )
}
