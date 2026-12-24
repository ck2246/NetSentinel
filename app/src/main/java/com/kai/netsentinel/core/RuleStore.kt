package com.kai.netsentinel.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

class RuleStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("net_sentinel_rules", Context.MODE_PRIVATE)

    private val _rules = MutableStateFlow<Map<Int, AppRule>>(emptyMap())
    val rules: StateFlow<Map<Int, AppRule>> = _rules.asStateFlow()

    private val lock = Any()

    init {
        _rules.value = load()
    }

    fun get(uid: Int): AppRule = _rules.value[uid] ?: AppRule(uid)

    fun update(uid: Int, transform: (AppRule) -> AppRule): AppRule = synchronized(lock) {
        val old = _rules.value[uid] ?: AppRule(uid)
        var next = transform(old).copy(uid = uid)
        next = next.copy(rateLimitKBps = next.rateLimitKBps.coerceIn(0, MAX_RATE_KBPS))
        if (next.rateLimitKBps > 0 && next.rateSlot == 0) {
            next = next.copy(rateSlot = allocateSlot())
        }
        val map = _rules.value.toMutableMap()
        if (next.isDefault && next.rateSlot == 0) map.remove(uid) else map[uid] = next
        persist(map)
        _rules.value = map
        next
    }

    fun reset(uid: Int) = synchronized(lock) {
        val map = _rules.value.toMutableMap()
        if (map.remove(uid) != null) {
            persist(map)
            _rules.value = map
        }
    }

    fun resetAll() = synchronized(lock) {
        val map = emptyMap<Int, AppRule>()
        prefs.edit().clear().apply()
        _rules.value = map
    }

    private fun allocateSlot(): Int = synchronized(lock) {
        val used = _rules.value.values.map { it.rateSlot }.filter { it in 1..MAX_RATE_SLOT }.toSet()
        var candidate = prefs.getInt(KEY_NEXT_SLOT, 1)
        if (candidate !in 1..MAX_RATE_SLOT) candidate = 1
        var probe = candidate
        var guard = 0
        while (probe in used && guard < MAX_RATE_SLOT) {
            probe = if (probe >= MAX_RATE_SLOT) 1 else probe + 1
            guard++
        }
        val allocated = probe
        prefs.edit().putInt(KEY_NEXT_SLOT, if (allocated >= MAX_RATE_SLOT) 1 else allocated + 1).apply()
        allocated
    }

    private fun load(): Map<Int, AppRule> {
        val raw = prefs.getString(KEY_RULES, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val map = mutableMapOf<Int, AppRule>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val uid = key.toIntOrNull() ?: continue
                val o = root.optJSONObject(key) ?: continue
                map[uid] = AppRule(
                    uid = uid,
                    networkEnabled = o.optBoolean("n", true),
                    allowWifi = o.optBoolean("w", true),
                    allowMobile = o.optBoolean("m", true),
                    allowVpn = o.optBoolean("v", true),
                    backgroundEnabled = o.optBoolean("b", true),
                    rateLimitKBps = o.optInt("r", 0).coerceIn(0, MAX_RATE_KBPS),
                    rateSlot = o.optInt("s", 0).coerceIn(0, MAX_RATE_SLOT),
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun persist(map: Map<Int, AppRule>) {
        val root = JSONObject()
        map.values.sortedBy { it.uid }.forEach { r ->
            val o = JSONObject()
            o.put("n", r.networkEnabled)
            o.put("w", r.allowWifi)
            o.put("m", r.allowMobile)
            o.put("v", r.allowVpn)
            o.put("b", r.backgroundEnabled)
            o.put("r", r.rateLimitKBps)
            o.put("s", r.rateSlot)
            root.put(r.uid.toString(), o)
        }
        prefs.edit().putString(KEY_RULES, root.toString()).apply()
    }

    companion object {
        const val MAX_RATE_KBPS = 100_000
        const val MAX_RATE_SLOT = 4095
        private const val KEY_RULES = "rules_json"
        private const val KEY_NEXT_SLOT = "next_rate_slot"
    }
}
