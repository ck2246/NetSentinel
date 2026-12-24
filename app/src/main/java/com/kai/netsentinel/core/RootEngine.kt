package com.kai.netsentinel.core

import java.util.Locale

object RootEngine {
    private const val CHAIN_OUT = "NETGUARD_OUT"
    private const val CHAIN_BG = "NETGUARD_BG"
    private const val CHAIN_IN = "NETGUARD_IN"
    private const val CHAIN_MARK = "NETGUARD_MARK"
    private const val TC_PREF = 49152
    private const val TC_TAG_BASE = 0x4E000001L
    private const val SLOT_MASK_HEX = "0xfff00000"

    private val WIFI_IFACES = listOf("wlan+")
    private val MOBILE_IFACES = listOf("rmnet+", "ccmni+", "seth+", "pdp+")
    private val VPN_IFACES = listOf("tun+", "ppp+", "wg+", "ipsec+", "utun+")

    private val FATAL = Regex(
        "(Bad argument|Unknown arg|No chain/target/match|Invalid argument|can't initialize|RTNETLINK answers: (?!File exists)|modprobe:)"
    )

    data class ApplyResult(val ok: Boolean, val message: String, val raw: String)

    private fun Long.hex8(): String = String.format(Locale.US, "0x%08x", this)
    private fun Int.hex8(): String = String.format(Locale.US, "0x%08x", this.toLong() and 0xffffffffL)

    fun tcTagForUid(uid: Int): Long = TC_TAG_BASE + uid.toLong()

    private fun Appendable.rule(line: String) {
        append(line).append('\n')
    }

    private fun StringBuilder.appendCommonChains(backgroundBlocked: Set<Int>, active: List<AppRule>, limited: List<AppRule>) {
        rule("for BIN in iptables ip6tables; do")
        rule("  \$BIN -w 3 -N $CHAIN_OUT 2>/dev/null")
        rule("  \$BIN -w 3 -F $CHAIN_OUT 2>/dev/null")
        rule("  \$BIN -w 3 -C OUTPUT -j $CHAIN_OUT 2>/dev/null || \$BIN -w 3 -I OUTPUT 1 -j $CHAIN_OUT")
        for (r in active) {
            val u = r.uid
            if (!r.networkEnabled) {
                rule("  \$BIN -w 3 -A $CHAIN_OUT -m owner --uid-owner $u ! -o lo -j REJECT")
            } else {
                if (!r.allowWifi) WIFI_IFACES.forEach { iface ->
                    rule("  \$BIN -w 3 -A $CHAIN_OUT -m owner --uid-owner $u -o $iface -j REJECT")
                }
                if (!r.allowMobile) MOBILE_IFACES.forEach { iface ->
                    rule("  \$BIN -w 3 -A $CHAIN_OUT -m owner --uid-owner $u -o $iface -j REJECT")
                }
                if (!r.allowVpn) VPN_IFACES.forEach { iface ->
                    rule("  \$BIN -w 3 -A $CHAIN_OUT -m owner --uid-owner $u -o $iface -j REJECT")
                }
            }
        }

        rule("  \$BIN -w 3 -N $CHAIN_BG 2>/dev/null")
        rule("  \$BIN -w 3 -F $CHAIN_BG 2>/dev/null")
        rule("  \$BIN -w 3 -C OUTPUT -j $CHAIN_BG 2>/dev/null || \$BIN -w 3 -I OUTPUT 2 -j $CHAIN_BG")
        for (u in backgroundBlocked.sorted()) {
            rule("  \$BIN -w 3 -A $CHAIN_BG -m owner --uid-owner $u ! -o lo -j REJECT")
        }

        rule("  \$BIN -w 3 -N $CHAIN_IN 2>/dev/null")
        rule("  \$BIN -w 3 -F $CHAIN_IN 2>/dev/null")
        rule("  \$BIN -w 3 -C INPUT -j $CHAIN_IN 2>/dev/null || \$BIN -w 3 -I INPUT 1 -j $CHAIN_IN")
        for (r in limited) {
            val slot = r.rateSlot
            val tag = (slot.toLong() shl 20).hex8()
            val rate = r.rateLimitKBps
            // xt_hashlimit rounds the average internally; a 1s burst can be a few bytes short and
            // get rejected (noticeable above ~1 MB/s), so add a small margin.
            val burst = rate + maxOf(1, rate / 32)
            rule("  \$BIN -w 3 -A $CHAIN_IN -m connmark --mark $tag/$SLOT_MASK_HEX -p tcp -m hashlimit --hashlimit-above ${rate}kb/s --hashlimit-mode srcip --hashlimit-name ngt$slot --hashlimit-burst ${burst}kb -j DROP")
            rule("  \$BIN -w 3 -A $CHAIN_IN -m connmark --mark $tag/$SLOT_MASK_HEX -p udp -m hashlimit --hashlimit-above ${rate}kb/s --hashlimit-mode srcip --hashlimit-name ngu$slot --hashlimit-burst ${burst}kb -j DROP")
        }

        rule("  \$BIN -w 3 -t mangle -N $CHAIN_MARK 2>/dev/null")
        rule("  \$BIN -w 3 -t mangle -F $CHAIN_MARK 2>/dev/null")
        rule("  \$BIN -w 3 -t mangle -C POSTROUTING -j $CHAIN_MARK 2>/dev/null || \$BIN -w 3 -t mangle -A POSTROUTING -j $CHAIN_MARK")
        for (r in limited) {
            val slot = r.rateSlot
            val slotTag = (slot.toLong() shl 20).hex8()
            val tcTag = tcTagForUid(r.uid).hex8()
            rule("  \$BIN -w 3 -t mangle -A $CHAIN_MARK -m owner --uid-owner ${r.uid} -j CONNMARK --set-mark $slotTag/$SLOT_MASK_HEX")
            rule("  \$BIN -w 3 -t mangle -A $CHAIN_MARK -m owner --uid-owner ${r.uid} -j MARK --set-xmark $tcTag/0xffffffff")
        }
        rule("done")
    }

    private fun StringBuilder.appendTc(limited: List<AppRule>) {
        rule("for d in /sys/class/net/*; do")
        rule("  n=\${d##*/}")
        rule("  case \"\$n\" in lo|dummy*|ifb*|tunl*|gre*|gretap*|erspan*|sit*|ip6*|ip_vti*|ip6_vti*|ip6tnl*|ip6gre*|miw_oem*|p2p*|wifi-aware*|rmnet_ipa*|r_rmnet*|hwsim*|bond*|v4-*|v6-*) continue;; esac")
        rule("  tc qdisc add dev \"\$n\" clsact 2>/dev/null")
        rule("  tc filter del dev \"\$n\" egress pref $TC_PREF 2>/dev/null")
        for (r in limited) {
            val tag = tcTagForUid(r.uid).hex8()
            val kbit = r.rateLimitKBps * 8
            val burstKb = (r.rateLimitKBps / 4).coerceIn(32, 2048)
            rule("  tc filter add dev \"\$n\" egress pref $TC_PREF handle $tag/0xffffffff fw action police rate ${kbit}kbit burst ${burstKb}k drop 2>/dev/null")
        }
        rule("done")
    }

    private fun eval(script: String, timeoutMs: Long = 30_000L): ApplyResult {
        val res = RootShell.run(script, timeoutMs)
        val combined = buildString {
            append(res.stdout)
            if (res.stderr.isNotBlank()) append("\n[stderr]\n").append(res.stderr)
        }.trim()
        val fatal = res.stderr.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && FATAL.containsMatchIn(it) }
        val ok = res.stdout.contains("NG_OK") && fatal == null
        val message = when {
            ok && res.stderr.isNotBlank() -> "已应用（有警告：${res.stderr.trim().lineSequence().first().take(120)}）"
            ok -> "已应用"
            fatal != null -> fatal
            else -> res.stderr.trim().ifEmpty { "规则脚本执行失败（code=${res.code}）" }.lineSequence().first().take(160)
        }
        return ApplyResult(ok, message, combined)
    }

    fun apply(
        rules: Collection<AppRule>,
        backgroundBlocked: Set<Int>,
        netpolicyAdd: Set<Int>,
        netpolicyRemove: Set<Int>,
    ): ApplyResult {
        val active = rules.filter { !it.isDefault }.sortedBy { it.uid }
        val limited = active.filter { it.networkEnabled && it.rateLimitKBps > 0 && it.rateSlot in 1..RuleStore.MAX_RATE_SLOT }
        val sb = StringBuilder("set +e\n")
        sb.appendCommonChains(backgroundBlocked, active, limited)
        sb.appendTc(limited)
        for (uid in netpolicyAdd.sorted()) {
            sb.rule("cmd netpolicy add restrict-background-blacklist $uid >/dev/null 2>&1")
        }
        for (uid in netpolicyRemove.sorted()) {
            sb.rule("cmd netpolicy remove restrict-background-blacklist $uid >/dev/null 2>&1")
        }
        sb.rule("echo NG_OK")
        return eval(sb.toString())
    }

    fun applyBackground(blocked: Set<Int>): ApplyResult {
        val sb = StringBuilder("set +e\n")
        sb.rule("for BIN in iptables ip6tables; do")
        sb.rule("  \$BIN -w 3 -N $CHAIN_BG 2>/dev/null")
        sb.rule("  \$BIN -w 3 -F $CHAIN_BG 2>/dev/null")
        sb.rule("  \$BIN -w 3 -C OUTPUT -j $CHAIN_BG 2>/dev/null || \$BIN -w 3 -I OUTPUT 2 -j $CHAIN_BG")
        for (u in blocked.sorted()) {
            sb.rule("  \$BIN -w 3 -A $CHAIN_BG -m owner --uid-owner $u ! -o lo -j REJECT")
        }
        sb.rule("done")
        sb.rule("echo NG_OK")
        return eval(sb.toString(), 15_000L)
    }

    fun cleanup(netpolicyRemove: Set<Int>): ApplyResult {
        val sb = StringBuilder("set +e\n")
        sb.rule("for BIN in iptables ip6tables; do")
        sb.rule("  for CH in $CHAIN_OUT $CHAIN_BG; do")
        sb.rule("    while \$BIN -w 3 -D OUTPUT -j \$CH 2>/dev/null; do :; done")
        sb.rule("    \$BIN -w 3 -F \$CH 2>/dev/null")
        sb.rule("    \$BIN -w 3 -X \$CH 2>/dev/null")
        sb.rule("  done")
        sb.rule("  while \$BIN -w 3 -D INPUT -j $CHAIN_IN 2>/dev/null; do :; done")
        sb.rule("  \$BIN -w 3 -F $CHAIN_IN 2>/dev/null")
        sb.rule("  \$BIN -w 3 -X $CHAIN_IN 2>/dev/null")
        sb.rule("  while \$BIN -w 3 -t mangle -D POSTROUTING -j $CHAIN_MARK 2>/dev/null; do :; done")
        sb.rule("  \$BIN -w 3 -t mangle -F $CHAIN_MARK 2>/dev/null")
        sb.rule("  \$BIN -w 3 -t mangle -X $CHAIN_MARK 2>/dev/null")
        sb.rule("done")
        sb.rule("for d in /sys/class/net/*; do")
        sb.rule("  n=\${d##*/}")
        sb.rule("  tc filter del dev \"\$n\" egress pref $TC_PREF 2>/dev/null")
        sb.rule("done")
        for (uid in netpolicyRemove.sorted()) {
            sb.rule("cmd netpolicy remove restrict-background-blacklist $uid >/dev/null 2>&1")
        }
        sb.rule("echo NG_OK")
        return eval(sb.toString(), 25_000L)
    }

    fun getUidStates(uids: Collection<Int>): Map<Int, Int> {
        if (uids.isEmpty()) return emptyMap()
        val list = uids.sorted().joinToString(" ")
        val script = "for u in $list; do s=\$(cmd activity get-uid-state \$u 2>/dev/null); echo \"\$u|\$s\"; done"
        val res = RootShell.run(script, 8_000L)
        val out = mutableMapOf<Int, Int>()
        for (line in res.stdout.lineSequence()) {
            val parts = line.trim().split('|', limit = 2)
            if (parts.size != 2) continue
            val uid = parts[0].trim().toIntOrNull() ?: continue
            val state = parts[1].trim().substringBefore(' ').toIntOrNull() ?: continue
            out[uid] = state
        }
        return out
    }

    fun isForegroundState(state: Int?): Boolean = state != null && state in 0..6
}
