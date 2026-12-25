package com.kai.netsentinel.root;

import android.net.TrafficStats;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Runs under root via app_process. Streams per-UID TrafficStats totals and socket counts
 * so the UI can compute real-time speeds for every UID, not just its own.
 */
public final class StatsDaemon {
    private static final long TICK_MS = 1000L; // NetworkStatsService caches per-UID stats for 1s
    private static final int REFRESH_TICKS = 5;

    public static void main(String[] args) {
        try {
            Thread watcher = new Thread(() -> {
                try {
                    while (System.in.read() != -1) {
                        // keep reading until the parent closes the pipe
                    }
                } catch (Throwable ignored) {
                }
                System.exit(0);
            }, "ng-stdin-watch");
            watcher.setDaemon(true);
            watcher.start();

            try {
                initTrafficStats();
            } catch (Throwable initError) {
                System.out.println("NGW|" + sanitize(String.valueOf(initError)));
                System.out.flush();
            }
            try {
                // NetworkStatsService only serves per-UID stats to SYSTEM_UID or the UID itself.
                android.system.Os.setgid(1000);
                android.system.Os.setuid(1000);
                System.out.println("NGW|privilege dropped to uid=" + android.os.Process.myUid());
                System.out.flush();
            } catch (Throwable dropError) {
                System.out.println("NGW|drop failed: " + sanitize(String.valueOf(dropError)));
                System.out.flush();
            }

            Set<Integer> pkgUids = Collections.emptySet();
            Map<Integer, String> procNames = Collections.emptyMap();
            int tick = 0;
            while (true) {
                long now = System.currentTimeMillis();
                if (tick % REFRESH_TICKS == 0) {
                    pkgUids = readPackageUids();
                    procNames = readProcessNames();
                }
                Map<Integer, int[]> sockets = readSockets();
                TreeSet<Integer> uids = new TreeSet<>();
                uids.addAll(pkgUids);
                uids.addAll(sockets.keySet());
                uids.addAll(procNames.keySet());

                // Interface counters are emitted before the UID line so the app can
                // attribute tethering (hotspot) traffic in the same tick.
                StringBuilder ifaces = new StringBuilder("NGI|").append(now);
                for (Map.Entry<String, long[]> entry : readInterfaceStats().entrySet()) {
                    ifaces.append('|').append(entry.getKey())
                            .append(',').append(entry.getValue()[0])
                            .append(',').append(entry.getValue()[1]);
                }
                System.out.println(ifaces);
                System.out.flush();

                StringBuilder line = new StringBuilder("NGD|").append(now);
                for (int uid : uids) {
                    long rx = TrafficStats.getUidRxBytes(uid);
                    long tx = TrafficStats.getUidTxBytes(uid);
                    int[] s = sockets.get(uid);
                    int tcp = s == null ? 0 : s[0];
                    int udp = s == null ? 0 : s[1];
                    if (rx <= 0 && tx <= 0 && tcp == 0 && udp == 0) continue;
                    line.append('|').append(uid).append(',').append(rx).append(',').append(tx)
                            .append(',').append(tcp).append(',').append(udp);
                }
                System.out.println(line);
                System.out.flush();

                if (tick % REFRESH_TICKS == 0) {
                    StringBuilder names = new StringBuilder("NGX");
                    for (Map.Entry<Integer, String> entry : procNames.entrySet()) {
                        if (pkgUids.contains(entry.getKey())) continue;
                        names.append('|').append(entry.getKey()).append(',').append(sanitize(entry.getValue()));
                    }
                    System.out.println(names);
                    System.out.flush();
                }
                tick++;
                Thread.sleep(TICK_MS);
            }
        } catch (Throwable t) {
            java.io.StringWriter sw = new java.io.StringWriter();
            t.printStackTrace(new java.io.PrintWriter(sw));
            String trace = sw.toString().replace('\n', ' ').replace('\r', ' ').replace('|', ' ');
            System.out.println("NGE|" + (trace.length() > 600 ? trace.substring(0, 600) : trace));
            System.out.flush();
        }
    }

    /**
     * Starting with Android 16, TrafficStats is backed by INetworkStatsService and must be
     * initialized with a Context. app_process has no Context, so bind the service directly.
     */
    private static void initTrafficStats() throws Exception {
        try {
            Class<?> vmClass = Class.forName("dalvik.system.VMRuntime");
            Object vm = vmClass.getMethod("getRuntime").invoke(null);
            Method exempt = vmClass.getMethod("setHiddenApiExemptions", String[].class);
            exempt.invoke(vm, (Object) new String[]{"L"});
        } catch (Throwable ignored) {
        }
        Class<?> serviceManager = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) serviceManager.getMethod("getService", String.class).invoke(null, "netstats");
        if (binder == null) throw new IllegalStateException("netstats service not found");
        Class<?> iface = Class.forName("android.net.INetworkStatsService");
        Class<?> stub = Class.forName("android.net.INetworkStatsService$Stub");
        Object service = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        TrafficStats.class.getMethod("setServiceForTest", iface).invoke(null, service);
    }

    private static Set<Integer> readPackageUids() {
        TreeSet<Integer> uids = new TreeSet<>();
        File file = new File("/data/system/packages.list");
        if (!file.canRead()) return uids;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file)))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length < 2) continue;
                try {
                    uids.add(Integer.parseInt(parts[1]));
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return uids;
    }

    private static Map<Integer, String> readProcessNames() {
        TreeMap<Integer, String> names = new TreeMap<>();
        File proc = new File("/proc");
        File[] entries = proc.listFiles();
        if (entries == null) return names;
        for (File entry : entries) {
            String pid = entry.getName();
            if (pid.isEmpty() || !Character.isDigit(pid.charAt(0))) continue;
            try {
                String status = readText(new File(entry, "status"), 8192);
                int uid = -1;
                for (String line : status.split("\n")) {
                    if (line.startsWith("Uid:")) {
                        String[] parts = line.substring(4).trim().split("\\s+");
                        if (parts.length > 0) uid = Integer.parseInt(parts[0]);
                        break;
                    }
                }
                if (uid < 0) continue;
                String cmdline = readText(new File(entry, "cmdline"), 1024);
                if (cmdline.isEmpty()) continue;
                String first = cmdline.split("\u0000")[0].trim();
                if (first.isEmpty()) continue;
                int slash = first.lastIndexOf('/');
                String name = slash >= 0 ? first.substring(slash + 1) : first;
                if (name.isEmpty() || name.startsWith("[")) continue;
                names.putIfAbsent(uid, name);
            } catch (Throwable ignored) {
            }
        }
        return names;
    }

    private static Map<Integer, int[]> readSockets() {
        Map<Integer, int[]> result = new HashMap<>();
        readSocketFile("/proc/net/tcp", result, true, true);
        readSocketFile("/proc/net/tcp6", result, true, true);
        readSocketFile("/proc/net/udp", result, false, true);
        readSocketFile("/proc/net/udp6", result, false, true);
        return result;
    }

    private static Map<String, long[]> readInterfaceStats() {
        Map<String, long[]> result = new TreeMap<>();
        File[] entries = new File("/sys/class/net").listFiles();
        if (entries == null) return result;
        for (File entry : entries) {
            String name = entry.getName();
            if (name == null || name.equals("lo")) continue;
            // Bridge masters duplicate slave counters, skip them to avoid double counting.
            if (new File(entry, "bridge").exists()) continue;
            long rx = readLongFile(new File(entry, "statistics/rx_bytes"));
            long tx = readLongFile(new File(entry, "statistics/tx_bytes"));
            if (rx < 0 || tx < 0) continue;
            result.put(name, new long[]{rx, tx});
        }
        return result;
    }

    private static long readLongFile(File file) {
        if (!file.canRead()) return -1L;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[32];
            int n = in.read(buf);
            if (n <= 0) return -1L;
            String s = new String(buf, 0, n, "US-ASCII").trim();
            return Long.parseLong(s);
        } catch (Throwable t) {
            return -1L;
        }
    }

    private static void readSocketFile(String path, Map<Integer, int[]> result, boolean tcp, boolean unused) {
        File file = new File(path);
        if (!file.canRead()) return;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file)))) {
            String line = reader.readLine();
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                String[] f = trimmed.split("\\s+");
                if (f.length < 8) continue;
                int uid;
                try {
                    uid = Integer.parseInt(f[7]);
                } catch (NumberFormatException e) {
                    continue;
                }
                int[] counts = result.computeIfAbsent(uid, k -> new int[2]);
                if (tcp) {
                    String state = f[3];
                    if (state.equals("01") || state.equals("02") || state.equals("03") || state.equals("08")) {
                        counts[0]++;
                    }
                } else {
                    String remote = f[2];
                    int colon = remote.indexOf(':');
                    String addr = colon > 0 ? remote.substring(0, colon) : remote;
                    boolean allZero = true;
                    for (int i = 0; i < addr.length(); i++) {
                        if (addr.charAt(i) != '0') {
                            allZero = false;
                            break;
                        }
                    }
                    if (!allZero) counts[1]++;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String readText(File file, int maxBytes) {
        if (!file.canRead()) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[maxBytes];
            int n = in.read(buf);
            if (n <= 0) return "";
            return new String(buf, 0, n, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        String out = s.replace('|', ' ').replace(',', ' ').replace(';', ' ').replace('\n', ' ').replace('\r', ' ').trim();
        return out.length() > 48 ? out.substring(0, 48) : out;
    }
}
