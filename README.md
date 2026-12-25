# 流量哨兵 · NetSentinel

一个基于 **KernelSU / Root** 的 Android 实时网络监控与管控应用：按 UID 展示当前联网的应用和系统进程，支持断网、网络类型限制（Wi‑Fi / 移动数据 / VPN 代理）、后台联网管控、上下行限速，以及可拖动、可锁定位置、可快速开关联网的悬浮窗。

> 测试设备：Xiaomi 13P（nuwa / HyperOS / Android 16 / API 36），KernelSU 3.3.1（ksud 3.3.1），已检测到 LSPosed 但本应用**不依赖** LSPosed。

| 主界面 | 应用管控面板 | 悬浮窗 |
| --- | --- | --- |
| ![主界面](docs/screenshots/main.png) | ![应用管控](docs/screenshots/detail.png) | ![悬浮窗](docs/screenshots/floating.png) |

---

## 1. 功能清单

- **实时联网列表**
  - 以 1 秒节奏刷新每个 UID 的下行/上行速率、TCP/UDP 活跃连接数。
  - 默认只显示“联网中”的应用/进程（活跃连接、近期有流量或明确处于连接状态），可一键切换为“全部应用”。
  - 系统原生进程（`init`、`dnsmasq`、硬件服务等）会作为“系统进程 · UID xxxx”展示并同样可管控。
  - 应用信息来自 `PackageManager`：名称、包名、图标、安装/更新时间、版本；共享 UID 会合并展示。
- **热点 / 网络共享流量监测**
  - 守护进程每秒读取 `/sys/class/net/*/statistics` 网卡计数；凡是不属于 `ConnectivityManager` 已知网络（Wi‑Fi / 移动 / 以太 / VPN）的物理网卡（热点 AP、USB/蓝牙共享等）视为共享接口。
  - 共享接口的发送速率即热点客户端下载速率（↓），接收速率即客户端上传速率（↑）；主界面总速率、历史曲线、常驻通知与悬浮窗均包含热点流量，汇总卡额外显示“热点共享 ↓/↑”。
- **排序**
  - 按网络速率（总速率降序）、包名、更新时间、安装时间。
- **筛选**
  - 系统 / 用户 / 全部；仅联网 / 全部应用；应用名、包名、UID 搜索。
- **联网权限**
  - 一行电源按钮或详情页总开关即可断网/恢复；使用 iptables/ip6tables `owner` 匹配在 OUTPUT 链拦截，本机回环 `lo` 不受影响。
- **网络类型**
  - 分别允许/禁止 **Wi‑Fi**（`wlan+`）、**移动数据**（`rmnet+`、`ccmni+`、`seth+`、`pdp+`）、**VPN/代理**（`tun+`、`ppp+`、`wg+`、`ipsec+`、`utun+`）。
  - 预设：不限、仅 Wi‑Fi、仅移动、仅 VPN、禁 VPN、禁 Wi‑Fi、禁移动。
  - “仅 VPN”只会放行进入 VPN 隧道的流量；如果应用没有走 VPN，就等同断网。
- **后台联网**
  - 关闭后：应用退到后台（进程状态 > 6）立即被阻断，回到前台自动恢复；轮询周期约 0.9 秒。
  - 同时写入系统 `cmd netpolicy add restrict-background-blacklist <uid>`（系统 Data Saver 策略），规则解除时移除。
  - 带前台服务（Foreground Service）的应用按 Android 语义视为前台，不会被误杀。
- **限速（KB/s，1 KB/s = 8 kbit/s）**
  - 预设 64 / 128 / 256 / 512 / 1024 / 2048 / 4096 KB/s，也支持 1–100000 KB/s 自定义。
  - 上行：iptables mangle 打 `fwmark` → tc `clsact egress` + `police` 令牌桶整形（实测精确限速）。
  - 下行：mangle 给该 UID 新建连接写 `CONNMARK` 槽位（高 12 位，不干扰 Android 低 20 位 connmark）→ INPUT 链 `connmark + hashlimit`（字节模式，按连接对端 IP）限流。
- **悬浮窗**
  - `TYPE_APPLICATION_OVERLAY` 原生视图，始终置顶显示总速率和速率最高的最多 4 个联网应用。
  - 标题栏拖动移动位置，位置持久化；**锁定**按钮锁住位置（仍可展开/收起）；支持折叠成胶囊、展开、关闭。
  - 每行右侧电源按钮可直接断网/恢复联网（系统关键进程会拒绝并提示去主界面确认）。
  - 右上角按钮可打开主界面。
  - 悬浮窗权限优先通过 Root 自动 `appops set SYSTEM_ALERT_WINDOW allow`，失败则跳转系统设置授权。
- **守护与自恢复**
  - 前台服务（`specialUse` 类型，常驻低优先级通知）负责监控、规则应用和悬浮窗。
  - 网络切换、每 25 秒定时重同步（补充新出现的网卡上的 tc 过滤器）。
  - `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` 广播尝试恢复服务与规则（部分 OEM 需要额外允许自启动）。
  - 全部解除会清理 iptables 链、mangle 链、tc 过滤器、netpolicy 黑名单与本地规则。
- **安全保护（踩坑后加上的）**
  - 对 `UID 0 / 1000 / 1001 / 1002 / 2000 / 1052`（root、system、radio、bluetooth、shell/adb、dnsmasq）断网前弹确认框，避免误触切断无线 ADB 或系统服务。
  - 详情页对关键进程显示警示条；悬浮窗不提供关键进程一键断网。
  - 规则为空时直接调用 cleanup，不在系统中留下空链/空钩子。

---

## 2. 目录结构

```
E:\NetSentinel
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/kai/netsentinel/
│     │  ├─ MainActivity.kt              # 入口 Activity（Edge-to-Edge，启动守护服务）
│     │  ├─ SentinelApp.kt               # Application，持有 SentinelRuntime 单例
│     │  ├─ core/
│     │  │  ├─ Models.kt                 # 规则、统计、UI 模型，关键 UID 定义
│     │  │  ├─ RuleStore.kt              # SharedPreferences + JSON 规则存储，限速槽位分配
│     │  │  ├─ RootShell.kt              # su -c 执行封装
│     │  │  ├─ RootEngine.kt             # iptables/ip6tables/tc/netpolicy 脚本生成与清理
│     │  │  ├─ StatsEngine.kt            # Root 统计守护进程管理、速度差分、降级采集
│     │  │  ├─ AppRepository.kt          # 包信息与图标并发加载
│     │  │  └─ SentinelRuntime.kt        # 编排器：规则应用、后台门控、网络回调、悬浮窗权限
│     │  ├─ root/StatsDaemon.java        # 以 root app_process 启动，降权到 system(1000) 读全 UID 统计
│     │  ├─ service/
│     │  │  ├─ SentinelService.kt        # 前台守护服务 + 常驻通知
│     │  │  └─ BootReceiver.kt           # 开机/更新后拉起服务
│     │  ├─ overlay/FloatingOverlay.kt   # WindowManager 悬浮窗（拖动/锁定/折叠/快捷开关）
│     │  └─ ui/
│     │     ├─ Theme.kt / Glyphs.kt      # 深色主题、自绘矢量图标（无图标库依赖）
│     │     ├─ HomeScreen.kt             # 主界面、汇总卡、筛选/排序、应用行
│     │     ├─ AppDetailSheet.kt         # 应用详情管控 BottomSheet
│     │     └─ Format.kt                 # 速率/字节/时间格式化
│     └─ res/                            # 主题、图标、字符串
├─ docs/screenshots/                     # 真机截图
├─ dist/                                 # 编译产物（debug/release APK）
├─ gradle/                               # Gradle Wrapper 与版本目录
├─ README.md
└─ settings.gradle.kts / build.gradle.kts / gradle.properties
```

---

## 3. 工作原理

### 3.1 实时速率采集

Android 16 起 `TrafficStats` 改为由 `INetworkStatsService` 提供，并且 `NetworkStatsService.getUidStats(uid)` 只对 **`SYSTEM_UID (1000)` 或 UID 本身**返回数据。普通应用内调用只能拿到自己的统计，root（UID 0）调用也会得到 `-1`。

实现方式：

1. 前台服务通过 `su` 启动 `app_process` 运行 `com.kai.netsentinel.root.StatsDaemon`（DEX 来自当前 APK）。
2. 守护进程反射绑定 `netstats` Binder（`TrafficStats.setServiceForTest`），随后 `Os.setgid(1000)` / `Os.setuid(1000)` 降权为 system UID，从而合法读取任意 UID 的 `getUidRxBytes/getUidTxBytes`。
3. 每秒读取一次（`NetworkStatsService` 对 UID 统计有 1 秒缓存，低于 1 秒采样会出现 0 与突发交替的抖动），同时解析 `/proc/net/tcp*` 与 UDP 已连接套接字计数。
4. 应用侧用相邻两次累计值差分得到 B/s；`AppsRepository` + ps 进程名补充无包名的系统进程。
5. 守护进程异常或 Root 未授权时，`StatsEngine` 降级为应用内 `TrafficStats`（仅能看到自身等被系统允许的 UID），并在界面标注“降级/等待 Root 数据源”。

### 3.2 防火墙与网络类型

所有规则写入独立链，均带 `-w 3` 等待 xtables 锁：

- `NETGUARD_OUT`（iptables + ip6tables，挂在 `OUTPUT` 第 1 位）
  - 断网：`-m owner --uid-owner UID ! -o lo -j REJECT`
  - 禁 Wi‑Fi：`-o wlan+ -j REJECT`；禁移动：`rmnet+ / ccmni+ / seth+ / pdp+`；禁 VPN：`tun+ / ppp+ / wg+ / ipsec+ / utun+`
- `NETGUARD_BG`（挂在 `OUTPUT` 第 2 位）：只包含“关闭后台联网且当前不在前台”的 UID，由后台轮询线程动态重建。
- `NETGUARD_MARK`（mangle `POSTROUTING` 末尾）：对限速 UID 写 `CONNMARK` 槽位与 `fwmark`。
- `NETGUARD_IN`（`INPUT` 第 1 位）：对带槽位 connmark 的 TCP/UDP 包做 `hashlimit` 字节限流。

选择 `POSTROUTING` 打 `fwmark` 是因为此时路由已确定，不会改变 Android 的策略路由结果；清空 `/proc/net/ipt_hashlimit` 由删规则自动完成。

### 3.3 后台联网门控

- 系统层：`cmd netpolicy add/remove restrict-background-blacklist <uid>`。实测 `dumpsys netpolicy` 中该 UID 出现 `policy=1 (REJECT_METERED_BACKGROUND)`。
- 自建层：每 ~0.9 秒执行 `cmd activity get-uid-state <uid>`，进程状态 `0..6`（PERSISTENT … IMPORTANT_FOREGROUND，含前台服务/绑定前台服务）视为前台，其余视为后台并写入 `NETGUARD_BG`。
- 实测 QQ（UID 10408）：后台 `state=10 (SERVICE)` 时 `NETGUARD_BG` 出现 REJECT 规则；打开 QQ 后 `state=2 (TOP)` 规则在 1 秒内移除；切回后台后自动恢复。

### 3.4 限速

- 单位 **KB/s**（KiB/s），`1 KB/s = 8 kbit/s`。
- **上行**：`mangle POSTROUTING` 给 UID 打 `fwmark = 0x4E000001 + uid` → 每个物理网卡 `tc qdisc add clsact` → `tc filter egress pref 49152 handle <mark>/0xffffffff fw action police rate <kbps*8>kbit burst <burst>k drop`。每 25 秒重同步一次，覆盖新出现的网卡；跳过 `lo/dummy/ifb/gre/tun 等` 虚拟网卡。
- **下行**：为每个限速应用分配持久槽位 `1..4095`。`CONNMARK --set-mark (slot << 20)/0xfff00000`（仅使用高 12 位，安卓 netd 只使用低 20 位）；INPUT 链用 `connmark` 匹配槽位后，`hashlimit --hashlimit-above <rate>kb/s --hashlimit-mode srcip --hashlimit-burst <burst>kb -j DROP` 分别限制 TCP/UDP。`burst = rate + max(1, rate/32)`，规避 `xt_hashlimit` 内部取整导致高码率下“burst 比 1 秒速率小几十字节”而被内核拒绝的问题（已在 3350 KB/s 与 100000 KB/s 上验证）。
- 槽位在规则删除后不立即复用，避免残留 conntrack 误伤新应用；全部解除会重置槽位。

### 3.5 OEM 适配：HyperOS / MIUI 应用列表权限

在 HyperOS 上即使声明并授予 `QUERY_ALL_PACKAGES`，`getInstalledPackages()` 仍可能只返回本应用（logcat：`MIUILOG- Permission Denied getInstalledPackages`），对应系统“其他权限 → 获取应用列表”，在 AppOps 中体现为自定义 op `10022`。

应用在拿到 Root 后会自动执行 `appops set com.kai.netsentinel 10022 allow` 并重新加载应用列表；在非 MIUI 设备上该命令无副作用（失败被忽略）。降级情况下用户也可在系统设置中手动开启“获取应用列表”。

### 3.6 为什么没有使用 LSPosed 模块

- 断网、网络类型、后台门控和限速都在内核网络层（iptables / tc / netpolicy）完成，**对 Java 应用、Flutter/Unity 应用、WebView、Native 进程一视同仁**；Xposed Hook 只能覆盖 Java 层网络 API，无法可靠管控 native socket。
- 本应用在启动时会检测 KernelSU 与 LSPosed（`/data/adb/ksu`、`/data/adb/lspd`、模块列表），LSPosed 存在时不影响任何功能，但不需要启用任何作用域，也不需要安装额外模块。
- 这样减少了 LSPosed 版本差异、作用域配置与被目标应用检测的风险；KSU Root 足以支撑全部能力。

---

## 4. 构建

环境要求：

- Android SDK Platform **37**（工程 `compileSdk` 为 `release(37)`，`targetSdk = 36`，`minSdk = 29`）
- JDK 17+（实测使用 Android Studio 自带 JBR 25）
- Gradle Wrapper 9.8.0（随仓库提供），AGP 9.3.0，Kotlin 2.2.10，Compose BOM 2026.02.01

```bash
cd E:\NetSentinel
set JAVA_HOME=E:\Android Studio Quail 3\jbr
gradlew.bat :app:assembleDebug
gradlew.bat :app:assembleRelease
```

产物：

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`（release 未开启混淆，使用 debug 签名以便直接安装；正式分发请替换自己的签名）
- 已复制到 `dist/`：`NetSentinel-1.0.0-debug.apk`、`NetSentinel-1.0.0-release.apk`

安装：

```bash
adb install -r dist\NetSentinel-1.0.0-release.apk
```

---

## 5. 首次使用

1. 启动「流量哨兵」。应用会立即请求 `su`；在 KernelSU 弹窗中点击“允许”。
   - 若提示 `Cannot run program "su": error=13, Permission denied`，说明 KernelSU 未放行本次请求：打开 **KernelSU 管理器 → 超级用户 → 流量哨兵**，打开「超级用户」开关，再回到应用点「重新检测」（或重新打开应用）。
2. HyperOS/MIUI 上应用列表权限由 Root 自动授予；其他系统无需额外操作。
3. 点击右上角「浮窗」开启悬浮窗：有 Root 时自动 `appops allow SYSTEM_ALERT_WINDOW`；失败时会跳转系统设置手动允许“显示在其他应用上层”。
4. 通知权限（Android 13+）建议允许，用于显示常驻监控通知。
5. 开机自启若被 OEM 拦截，请在系统设置中允许本应用自启动/后台运行；或手动打开一次应用。

---

## 6. 真机验证记录（Xiaomi 13 / Android 16 / KSU 3.3.1）

| 项目 | 方法 | 结果 |
| --- | --- | --- |
| Root / 环境识别 | 应用内 `su -c id` + 目录检测 | `KSU` 徽标点亮，`uid=0(root) context=u:r:ksu:s0` |
| 应用列表 | 466 个包（465–466 随安装变化），含图标/安装更新时间 | 正常；重装后 Root 自动重新授予 MIUI op 10022 |
| 实时速率 | 用 `run-as` 执行 curl 下载 | 流量哨兵行显示约 6.9 MB/s 下行、总速率同步变化；Sparkline 实时绘制 |
| 排序 | 切换“按包名” | 结果按 `com.android.mms`、`com.android.shell`、`com.android.vending`、`com.bilibili.app.in`、`com.google.android.gms` 排序 |
| 系统/用户筛选 | 切“系统”“用户” | 仅联网时分别 7 个系统 / 5 个用户（当次采样） |
| 搜索 | 输入 `bilibili`（经输入法候选提交） | `显示 1 / 共 465 个`，仅剩 bilibili |
| 断网 | 规则：`! -o lo -m owner --uid-owner 10449 -j REJECT`；`run-as curl` | 立即失败：`Could not connect ... exit=7` |
| Wi‑Fi 禁止 + 移动允许 | `-o wlan+ ... REJECT`；curl 局域网 10.237.15.112 与 https://www.baidu.com/ | 局域网连接立即失败；百度返回 HTTP 200（走移动数据 IPv6） |
| 预设“仅 VPN” | 详情页点击预设 | 生成 `wlan+`、`rmnet+`、`ccmni+`、`seth+`、`pdp+` 全部 REJECT；不改 `tun+` |
| 限速 100 KB/s（下载） | tc 800Kbit + hashlimit 100kb/s；`run-as curl --max-time 8` 下载 20MB 文件 | 8 秒下载 970,160 字节，平均 121,238 B/s（含首秒 100KB burst），稳态约 100KB/s |
| 限速 100 KB/s（上传） | tc egress police `rate 800Kbit burst 32Kb`；curl 上传 4MB（限时 8 秒） | tc 统计 `Sent 849,696 bytes / dropped 57 / overlimits 57`；mangle 命中 448 包/836KB；curl 报告的 2MB 为写入 socket 缓冲区的字节数 |
| 限速预设/自定义 | UI 选择 128 KB/s、输入 300/3350/3400 KB/s | hashlimit 与 tc 分别更新为对应速率；修复高码率 burst 取整后被内核拒绝的问题 |
| 后台联网 | QQ（10408）：关后台联网 → 切到 QQ → 回桌面/本应用 | 后台 `state=10` 时 `NETGUARD_BG` 含 REJECT 且 netpolicy `policy=1`；QQ 打开后 `state=2`，1 秒内规则移除；返回后自动恢复 |
| 悬浮窗 | 点击「浮窗」；拖动标题栏；点锁；点收起；切到 QQ 上方显示 | 自动授予悬浮窗权限并显示；锁定后拖动无效（边框/锁图标变亮）；解锁后可拖动并持久化位置；折叠为胶囊；跨应用置顶正常 |
| 悬浮窗快捷开关 | 在悬浮窗中点击首行电源 | 对应 UID 立即断网，tc 过滤器同步移除；再次点击恢复联网并恢复限速 |
| 全部解除 | 主界面「全部解除」→ 确认 | 用户链/钩子 0 个、mangle 链 0 个、tc 过滤器 0 个、netpolicy 黑名单移除、规则文件清空 |
| 前台服务 | `dumpsys activity services` / `dumpsys notification` | `isForeground=true foregroundId=4201 types=0x40000000`，通知渠道 `sentinel_monitor` 常驻 |
| 关键进程保护 | 点 `init` 行电源；再在详情页尝试关闭关键进程 | 弹出“限制系统关键进程？”确认框；取消后不生成任何规则 |

未在本次验证中覆盖的项：

- 重启后开机自启（未重启设备，避免打断用户环境）；`BOOT_COMPLETED` 仅做了静态实现。
- 真实 VPN 打开时的“仅 VPN / 禁 VPN”流量行为（仅验证了规则生成；设备上当前没有活动 VPN 隧道）。
- 移动数据作为默认出口时的 tc 上行限速（当前设备默认出口为 `rmnet_data2`，实测走的是 `wlan2` 局域网出口；tc 过滤器会同时下发到 `rmnet_data*`）。
- Android 10–15 的真机兼容性（实现中做了版本兼容，但只在 Android 16 上验证）。

---

## 7. 已知限制与注意事项

1. **下载限速粒度**：`hashlimit --hashlimit-mode srcip` 按“连接对端 IP”分桶。单连接、少量 CDN 源的下载会被限制在目标速率附近；如果应用同时从大量不同源 IP 并发下载，总速率可能随源 IP 数量成倍增加。每个新连接首秒允许约 1 秒的突发（burst），这是令牌桶/哈希桶的正常行为。
2. **上行限速与 VPN**：tc 只作用于物理出口网卡。应用流量进入 VPN 隧道后，物理网卡上运行的是 VPN 应用的 UID；因此对原始应用限速时，隧道内流量只能通过防火墙/连接标记间接影响，不能保证与直连相同的整形效果。
3. **VPN/代理识别**：通过输出接口名 `tun* / ppp* / wg* / ipsec* / utun*` 判断；不创建 VPN 接口的纯本地 HTTP 代理（如部分“代理模式”）不会被识别为 VPN，其流量按 Wi‑Fi/移动数据规则处理。
4. **后台联网**：自建门控采用 ~0.9 秒轮询，存在最多约 1 秒的切换延迟（实测打开 QQ 后 1 秒内解除）。带前台服务的应用视为前台，不会因为切到后台而被阻断。系统 `netpolicy` 在 Wi‑Fi 上是否生效取决于是否开启 Data Saver / OEM 实现；自建门控不依赖该开关。
5. **规则持久化**：规则保存在内核中，应用被强行停止后仍然生效，直到“全部解除”、重启或手动清理；卸载应用前请先在应用内点「全部解除」，否则残留链/过滤器会一直存在到重启（iptables 自定义链本身是空操作，但未解除的 REJECT/限速仍会作用于对应 UID）。
6. **关键进程**：`UID 0/1000/1001/1002/2000/1052` 的断网会切断 ADB、系统服务或 DNS，界面会二次确认；开发/测试时不要把 `Shell (2000)` 的 Wi‑Fi 禁用，否则无线 ADB 会断开（本应用已对此加确认保护）。
7. **开机自启**：HyperOS 等系统可能拦截 `BOOT_COMPLETED` 启动前台服务或限制自启动；如需要开机即恢复管控，请在系统管家中允许自启动，或开机后手动打开一次应用。若 OEM 限制 `specialUse` 前台服务从 BootReceiver 启动，可考虑把本应用做成 KernelSU 模块的 `service.sh` 调用 `am start-foreground-service`（未包含在本次范围）。
8. **LSPosed**：当前版本不需要也不会自动启用 LSPosed 模块；如果设备已安装 LSPosed，它仅作为环境信息被检测，不参与规则执行。
9. **发布签名**：`dist/` 中的 release APK 使用 debug 签名，仅用于个人设备/测试；对外分发前请用自己的 keystore 重新签名。
10. **安全与合规**：本应用需要 Root 并会修改系统防火墙/流量控制/后台策略，属于高级用户工具。请只在自有设备上用于合法的网络管理、测试与隐私保护场景。

---

## 8. 二次开发提示

- 新增网络类型接口：在 `RootEngine.kt` 的 `WIFI_IFACES / MOBILE_IFACES / VPN_IFACES` 增加接口通配符即可。
- 调整关键进程集合：`core/Models.kt` 的 `CRITICAL_UIDS`。
- 修改悬浮窗刷新行数/宽度：`overlay/FloatingOverlay.kt` 的 `MAX_ROWS`、`WIDTH_DP`。
- 调试 Root 脚本：`RootEngine.eval` 会把 stderr 中的首个致命错误作为 `message` 回传到通知与摘要卡的“规则异常：…”。
