package com.kai.netsentinel.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.kai.netsentinel.MainActivity
import com.kai.netsentinel.R
import com.kai.netsentinel.core.AppRule
import com.kai.netsentinel.core.SentinelRuntime
import com.kai.netsentinel.core.UidAppInfo
import com.kai.netsentinel.core.UidStat
import com.kai.netsentinel.core.isCriticalUid
import com.kai.netsentinel.ui.formatRateShort
import kotlin.math.hypot

class FloatingOverlay(
    private val context: Context,
    private val runtime: SentinelRuntime,
) {
    private val wm: WindowManager = context.getSystemService(WindowManager::class.java)
    private val prefs = context.getSharedPreferences("net_sentinel_overlay", Context.MODE_PRIVATE)
    private val density = context.resources.displayMetrics.density

    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var header: LinearLayout? = null
    private var rowsContainer: LinearLayout? = null
    private var footer: TextView? = null
    private var tvSpeed: TextView? = null
    private var btnLock: ImageView? = null
    private var btnExpand: ImageView? = null

    private var shown = false
    private var locked = prefs.getBoolean(KEY_LOCKED, false)
    private var expanded = prefs.getBoolean(KEY_EXPANDED, true)
    private var rowSignature: List<RowKey>? = null
    private var rowHolders: List<RowHolder> = emptyList()

    private data class RowKey(val uid: Int, val enabled: Boolean, val label: String)

    private class RowHolder(
        val view: View,
        val speedView: TextView,
        val power: ImageView,
        val icon: ImageView?,
        val iconLetter: TextView?,
    )

    fun show() {
        if (shown) return
        if (!Settings.canDrawOverlays(context)) return
        val view = buildView()
        val width = dp(WIDTH_DP)
        val screenW = screenWidth()
        val screenH = screenHeight()
        val defaultX = (screenW - width - dp(8)).coerceAtLeast(0)
        val lp = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt(KEY_X, defaultX).coerceIn(0, (screenW - width).coerceAtLeast(0))
            y = prefs.getInt(KEY_Y, dp(140)).coerceIn(0, (screenH - dp(96)).coerceAtLeast(0))
        }
        try {
            wm.addView(view, lp)
            root = view
            params = lp
            shown = true
            rowSignature = null
            updateLockUi()
            applyExpandedState(false)
            view.post { onTick() }
        } catch (t: Throwable) {
            runCatching { wm.removeView(view) }
            root = null
            params = null
            shown = false
            runtime.setFloatingEnabled(false)
            runtime.emitEvent("悬浮窗添加失败：${t.message ?: "未知错误"}", isError = true)
        }
    }

    fun hide() {
        if (!shown) return
        runCatching { wm.removeView(root) }
        root = null
        params = null
        header = null
        rowsContainer = null
        footer = null
        tvSpeed = null
        btnLock = null
        btnExpand = null
        rowHolders = emptyList()
        rowSignature = null
        shown = false
    }

    fun onTick() {
        if (!shown) return
        val snap = runtime.statsEngine.snapshot.value
        val apps = runtime.appRepository.apps.value
        val rules = runtime.ruleStore.rules.value
        val now = snap.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()

        tvSpeed?.text = "↓${formatRateShort(snap.deviceRxRate)}/s  ↑${formatRateShort(snap.deviceTxRate)}/s"
        footer?.text = if (snap.hasHotspotRate) {
            "热点共享 ↓${formatRateShort(snap.hotspotRxRate)}/s ↑${formatRateShort(snap.hotspotTxRate)}/s"
        } else {
            "点右侧电源快速开关联网 · 拖动标题栏移动"
        }

        val items = apps.values.mapNotNull { info ->
            val stat = snap.byUid[info.uid] ?: return@mapNotNull null
            if (!stat.isOnline(now) && stat.totalRate <= 0.0) null else Pair(info, stat)
        }.sortedWith(
            compareByDescending<Pair<UidAppInfo, UidStat>> { it.second.totalRate }
                .thenBy { it.first.label.lowercase() }
        ).take(MAX_ROWS)

        val keys = items.map {
            val rule = rules[it.first.uid] ?: AppRule(it.first.uid)
            RowKey(it.first.uid, rule.networkEnabled, it.first.label)
        }
        if (keys != rowSignature) {
            rebuildRows(items, rules)
            rowSignature = keys
        } else {
            items.forEachIndexed { index, pair ->
                rowHolders.getOrNull(index)?.speedView?.text =
                    "↓${formatRateShort(pair.second.rxRate)} ↑${formatRateShort(pair.second.txRate)}"
            }
        }
    }

    private fun rebuildRows(items: List<Pair<UidAppInfo, UidStat>>, rules: Map<Int, AppRule>) {
        val container = rowsContainer ?: return
        container.removeAllViews()
        rowHolders = emptyList()
        if (items.isEmpty()) {
            val empty = TextView(context).apply {
                text = "当前没有活跃的联网应用"
                setTextColor(Color.parseColor("#8297B5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
            }
            container.addView(empty)
            return
        }
        val holders = ArrayList<RowHolder>(items.size)
        for ((info, stat) in items) {
            val rule = rules[info.uid] ?: AppRule(info.uid)
            val holder = createRow(info, stat, rule)
            container.addView(holder.view)
            holders.add(holder)
        }
        rowHolders = holders
    }

    private fun createRow(info: UidAppInfo, stat: UidStat, rule: AppRule): RowHolder {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(2), 0)
            background = rounded(0x14FFFFFF.toInt(), dp(12).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40)
            ).apply { topMargin = dp(4) }
        }

        val iconView: ImageView?
        val letterView: TextView?
        if (info.icon != null) {
            iconView = ImageView(context).apply {
                setImageBitmap(info.icon)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
            }
            letterView = null
            row.addView(iconView)
        } else {
            iconView = null
            val fallback = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#243B5A"))
                }
            }
            letterView = TextView(context).apply {
                text = (info.label.firstOrNull()?.toString() ?: "?").uppercase()
                setTextColor(Color.parseColor("#2DE2C4"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
            }
            fallback.addView(letterView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            row.addView(fallback)
        }

        val name = TextView(context).apply {
            text = info.label
            setTextColor(Color.parseColor("#EEF5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(7)
            }
        }
        row.addView(name)

        val speed = TextView(context).apply {
            text = "↓${formatRateShort(stat.rxRate)} ↑${formatRateShort(stat.txRate)}"
            setTextColor(Color.parseColor("#9DB4D4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 1
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            }
        }
        row.addView(speed)

        val power = iconButton(
            res = R.drawable.ic_power,
            desc = if (rule.networkEnabled) "关闭 ${info.label} 联网" else "恢复 ${info.label} 联网",
            tint = if (rule.networkEnabled) MINT else RED,
            sizeDp = 28,
        ) {
            if (rule.networkEnabled && isCriticalUid(info.uid)) {
                Toast.makeText(context, "系统关键进程，请在主界面确认后操作", Toast.LENGTH_SHORT).show()
            } else {
                runtime.updateRule(info.uid) { it.copy(networkEnabled = !it.networkEnabled) }
            }
        }
        row.addView(power)

        return RowHolder(row, speed, power, iconView, letterView)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildView(): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(9))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(0xF50B1424.toInt())
                setStroke(dp(1), 0x662DE2C4.toInt())
            }
            elevation = dp(10).toFloat()
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(36)
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(MINT)
            }
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8))
        }
        headerRow.addView(dot)

        val title = TextView(context).apply {
            text = "流量哨兵"
            setTextColor(Color.parseColor("#F4F8FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(Typeface.DEFAULT_BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        headerRow.addView(title)

        tvSpeed = TextView(context).apply {
            text = "↓0/s  ↑0/s"
            setTextColor(Color.parseColor("#8FF5E4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        }
        headerRow.addView(tvSpeed)

        headerRow.addView(iconButton(R.drawable.ic_open_app, "打开应用", WHITE) { openApp() })
        btnLock = iconButton(
            if (locked) R.drawable.ic_lock else R.drawable.ic_lock_open,
            "锁定位置",
            if (locked) MINT else WHITE,
        ) {
            locked = !locked
            prefs.edit().putBoolean(KEY_LOCKED, locked).apply()
            updateLockUi()
            Toast.makeText(context, if (locked) "浮窗位置已锁定" else "浮窗位置已解锁", Toast.LENGTH_SHORT).show()
        }.also { headerRow.addView(it) }
        btnExpand = iconButton(
            if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
            "展开或收起",
            WHITE,
        ) {
            expanded = !expanded
            prefs.edit().putBoolean(KEY_EXPANDED, expanded).apply()
            applyExpandedState(true)
        }.also { headerRow.addView(it) }
        iconButton(R.drawable.ic_close, "关闭浮窗", Color.parseColor("#B7C7DD")) {
            runtime.setFloatingEnabled(false)
        }.also { headerRow.addView(it) }

        container.addView(headerRow)

        rowsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        container.addView(rowsContainer)

        footer = TextView(context).apply {
            text = "点右侧电源快速开关联网 · 拖动标题栏移动"
            setTextColor(Color.parseColor("#788FAE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                marginStart = dp(2)
            }
        }
        container.addView(footer)

        header = headerRow
        setupHeaderTouch(headerRow)
        return container
    }

    private fun updateLockUi() {
        btnLock?.setImageResource(if (locked) R.drawable.ic_lock else R.drawable.ic_lock_open)
        btnLock?.setColorFilter(if (locked) MINT else WHITE)
        root?.background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(0xF50B1424.toInt())
            setStroke(dp(1), if (locked) 0xCC2DE2C4.toInt() else 0x662DE2C4.toInt())
        }
    }

    private fun applyExpandedState(update: Boolean) {
        rowsContainer?.visibility = if (expanded) View.VISIBLE else View.GONE
        footer?.visibility = if (expanded) View.VISIBLE else View.GONE
        btnExpand?.setImageResource(if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down)
        if (update) {
            val r = root ?: return
            val lp = params ?: return
            runCatching { wm.updateViewLayout(r, lp) }
            if (expanded) onTick()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupHeaderTouch(view: View) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params?.x ?: 0
                    startY = params?.y ?: 0
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!moved && hypot(dx.toDouble(), dy.toDouble()) > slop) moved = true
                    if (moved && !locked) {
                        val lp = params ?: return@setOnTouchListener true
                        val r = root ?: return@setOnTouchListener true
                        val maxX = (screenWidth() - (r.width.takeIf { it > 0 } ?: dp(WIDTH_DP))).coerceAtLeast(0)
                        val maxY = (screenHeight() - (r.height.takeIf { it > 0 } ?: dp(72)) - dp(12)).coerceAtLeast(0)
                        lp.x = (startX + dx).toInt().coerceIn(0, maxX)
                        lp.y = (startY + dy).toInt().coerceIn(0, maxY)
                        runCatching { wm.updateViewLayout(r, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        savePosition()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        expanded = !expanded
                        prefs.edit().putBoolean(KEY_EXPANDED, expanded).apply()
                        applyExpandedState(true)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun savePosition() {
        val lp = params ?: return
        prefs.edit().putInt(KEY_X, lp.x).putInt(KEY_Y, lp.y).apply()
    }

    private fun iconButton(res: Int, desc: String, tint: Int, sizeDp: Int = 28, onClick: () -> Unit): ImageView {
        val outValue = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
        val size = dp(sizeDp)
        return ImageView(context).apply {
            setImageResource(res)
            setColorFilter(tint)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = desc
            setBackgroundResource(outValue.resourceId)
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginStart = dp(1) }
            setOnClickListener { onClick() }
        }
    }

    private fun openApp() {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        cornerRadius = radius
        setColor(color)
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    private fun screenWidth(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm.currentWindowMetrics.bounds.width()
        else context.resources.displayMetrics.widthPixels

    private fun screenHeight(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm.currentWindowMetrics.bounds.height()
        else context.resources.displayMetrics.heightPixels

    companion object {
        private const val WIDTH_DP = 296
        private const val MAX_ROWS = 4
        private const val KEY_LOCKED = "locked"
        private const val KEY_EXPANDED = "expanded"
        private const val KEY_X = "x"
        private const val KEY_Y = "y"
        private val MINT = Color.parseColor("#2DE2C4")
        private val WHITE = Color.parseColor("#E8F1FF")
        private val RED = Color.parseColor("#FF6B7A")
    }
}
