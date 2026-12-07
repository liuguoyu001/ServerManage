package com.opsassistant.infrastructure.sftp;

import com.opsassistant.domain.server.ServerMetricsSnapshot;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure read-only Linux telemetry probe builder and output parser.
 * Reads standard /proc virtual files, sysfs NIC speed, and root filesystem df output in a single fast round-trip
 * without requiring top, free, mpstat, ifstat, or floating-point sleep on the target host.
 */
public final class LinuxServerMetricsParser {

    public static final String PROBE_COMMAND =
            "sh -c 'printf \"===HOST===\\n\"; "
            + "printf \"HOST:%s\\n\" \"$(hostname 2>/dev/null || uname -n 2>/dev/null)\"; "
            + "printf \"KERNEL:%s\\n\" \"$(uname -sr 2>/dev/null)\"; "
            + "printf \"===CPU===\\n\"; "
            + "head -n 1 /proc/stat 2>/dev/null; "
            + "printf \"CORES:%s\\n\" \"$(nproc 2>/dev/null || grep -c \"^processor\" /proc/cpuinfo 2>/dev/null || echo 0)\"; "
            + "printf \"===LOAD===\\n\"; "
            + "cat /proc/loadavg 2>/dev/null; "
            + "printf \"===UPTIME===\\n\"; "
            + "cat /proc/uptime 2>/dev/null; "
            + "printf \"===MEM===\\n\"; "
            + "grep -E \"^(MemTotal|MemFree|MemAvailable|Buffers|Cached|SReclaimable|SwapTotal|SwapFree):\" /proc/meminfo 2>/dev/null; "
            + "printf \"===DISK===\\n\"; "
            + "df -Pk / 2>/dev/null | tail -n 1; "
            + "printf \"===NET===\\n\"; "
            + "IFACE=$(awk \"NR>1 && \\$2 ~ /^0+$/ {print \\$1; exit}\" /proc/net/route 2>/dev/null); "
            + "printf \"IFACE:%s\\n\" \"$IFACE\"; "
            + "if [ -n \"$IFACE\" ] && [ -r \"/sys/class/net/$IFACE/speed\" ]; then "
            + "printf \"SPEED:%s\\n\" \"$(cat \"/sys/class/net/$IFACE/speed\" 2>/dev/null)\"; fi; "
            + "cat /proc/net/dev 2>/dev/null'";

    private LinuxServerMetricsParser() {}

    /**
     * Raw cumulative counters from the previous sample used to compute exact delta CPU %,
     * network bandwidth rates, session peak rates, and session cumulative traffic.
     */
    public record SampleState(
            long cpuTotalTicks,
            long cpuIdleTicks,
            boolean hasCpuCounter,
            long netRxBytes,
            long netTxBytes,
            long initialNetRxBytes,
            long initialNetTxBytes,
            double peakRxBytesPerSec,
            double peakTxBytesPerSec,
            boolean hasNetCounter,
            long sampledAtNanos
    ) {}

    public record ParseResult(ServerMetricsSnapshot snapshot, SampleState nextState) {}

    private record NetIfaceStat(String name, long rxBytes, long txBytes) {}

    public static ParseResult parse(String rawOutput, SampleState previous, long nowNanos, Instant nowInstant) {
        String hostname = "";
        String kernel = "";
        int cpuCores = 0;

        long cpuTotal = 0;
        long cpuIdle = 0;
        boolean hasCpuCounter = false;

        double load1 = -1.0;
        double load5 = -1.0;
        double load15 = -1.0;

        long uptimeSec = -1L;

        Map<String, Long> memKb = new HashMap<>();

        String diskMount = "/";
        long diskTotalBytes = 0L;
        long diskUsedBytes = 0L;
        long diskAvailBytes = 0L;
        double diskUsagePercent = -1.0;

        String routeIface = "";
        int linkSpeedMbps = -1;
        List<NetIfaceStat> parsedIfaces = new ArrayList<>();

        if (rawOutput != null && !rawOutput.isBlank()) {
            String section = "";
            String[] lines = rawOutput.split("\\R");
            for (String rawLine : lines) {
                String line = rawLine.trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("===") && line.endsWith("===")) {
                    section = line;
                    continue;
                }
                switch (section) {
                    case "===HOST===" -> {
                        if (line.startsWith("HOST:")) {
                            hostname = line.substring(5).trim();
                        } else if (line.startsWith("KERNEL:")) {
                            kernel = line.substring(7).trim();
                        }
                    }
                    case "===CPU===" -> {
                        if (line.startsWith("cpu ")) {
                            long[] ticks = parseProcStatCpuLine(line);
                            if (ticks != null) {
                                cpuTotal = ticks[0];
                                cpuIdle = ticks[1];
                                hasCpuCounter = true;
                            }
                        } else if (line.startsWith("CORES:")) {
                            cpuCores = (int) parseLongSafe(line.substring(6).trim(), 0L);
                        }
                    }
                    case "===LOAD===" -> {
                        String[] parts = line.split("\\s+");
                        if (parts.length >= 3) {
                            load1 = parseDoubleSafe(parts[0], -1.0);
                            load5 = parseDoubleSafe(parts[1], -1.0);
                            load15 = parseDoubleSafe(parts[2], -1.0);
                        }
                    }
                    case "===UPTIME===" -> {
                        String[] parts = line.split("\\s+");
                        if (parts.length >= 1) {
                            double secs = parseDoubleSafe(parts[0], -1.0);
                            if (secs >= 0.0) {
                                uptimeSec = (long) secs;
                            }
                        }
                    }
                    case "===MEM===" -> {
                        int colon = line.indexOf(':');
                        if (colon > 0) {
                            String key = line.substring(0, colon).trim();
                            String rest = line.substring(colon + 1).trim();
                            String[] parts = rest.split("\\s+");
                            if (parts.length >= 1) {
                                long val = parseLongSafe(parts[0], -1L);
                                if (val >= 0L) {
                                    memKb.put(key, val);
                                }
                            }
                        }
                    }
                    case "===DISK===" -> {
                        String[] parts = line.split("\\s+");
                        int pctIdx = -1;
                        for (int i = parts.length - 1; i >= 0; i--) {
                            if (parts[i].endsWith("%")) {
                                pctIdx = i;
                                break;
                            }
                        }
                        if (pctIdx >= 4) {
                            long totalKb = parseLongSafe(parts[pctIdx - 3], -1L);
                            long usedKb = parseLongSafe(parts[pctIdx - 2], -1L);
                            long availKb = parseLongSafe(parts[pctIdx - 1], -1L);
                            if (totalKb > 0 && usedKb >= 0 && availKb >= 0) {
                                diskTotalBytes = totalKb * 1024L;
                                diskUsedBytes = usedKb * 1024L;
                                diskAvailBytes = availKb * 1024L;
                                long effectiveTotal = usedKb + availKb;
                                if (effectiveTotal > 0) {
                                    diskUsagePercent = clampPercent(usedKb * 100.0 / effectiveTotal);
                                } else {
                                    diskUsagePercent = clampPercent(usedKb * 100.0 / totalKb);
                                }
                                if (pctIdx + 1 < parts.length) {
                                    diskMount = parts[pctIdx + 1];
                                }
                            }
                        }
                    }
                    case "===NET===" -> {
                        if (line.startsWith("IFACE:")) {
                            routeIface = line.substring(6).trim();
                        } else if (line.startsWith("SPEED:")) {
                            int sp = (int) parseLongSafe(line.substring(6).trim(), -1L);
                            if (sp > 0 && sp <= 400_000) {
                                linkSpeedMbps = sp;
                            }
                        } else {
                            int colon = line.indexOf(':');
                            if (colon > 0) {
                                String iface = line.substring(0, colon).trim();
                                if (!"lo".equals(iface) && !iface.isEmpty()) {
                                    String rest = line.substring(colon + 1).trim();
                                    String[] parts = rest.split("\\s+");
                                    if (parts.length >= 9) {
                                        long rx = parseLongSafe(parts[0], -1L);
                                        long tx = parseLongSafe(parts[8], -1L);
                                        if (rx >= 0 && tx >= 0) {
                                            parsedIfaces.add(new NetIfaceStat(iface, rx, tx));
                                        }
                                    }
                                }
                            }
                        }
                    }
                    default -> {}
                }
            }
        }

        // Aggregate external NICs (excluding container/virtual bridges like veth/docker/br-* when external NICs exist)
        List<NetIfaceStat> externalIfaces = parsedIfaces.stream()
                .filter(s -> !isVirtualBridgeIface(s.name()))
                .toList();
        List<NetIfaceStat> activeIfaces = externalIfaces.isEmpty() ? parsedIfaces : externalIfaces;

        long netRxBytes = 0L;
        long netTxBytes = 0L;
        boolean hasNetCounter = !activeIfaces.isEmpty();
        String primaryIface = routeIface;
        long maxTraffic = -1L;
        for (NetIfaceStat s : activeIfaces) {
            netRxBytes += s.rxBytes();
            netTxBytes += s.txBytes();
            long total = s.rxBytes() + s.txBytes();
            if (primaryIface.isBlank() && total > maxTraffic) {
                maxTraffic = total;
                primaryIface = s.name();
            }
        }

        // Compute CPU % from counter delta against previous sample
        double cpuUsagePercent = -1.0;
        if (hasCpuCounter && previous != null && previous.hasCpuCounter()) {
            long deltaTotal = cpuTotal - previous.cpuTotalTicks();
            long deltaIdle = cpuIdle - previous.cpuIdleTicks();
            if (deltaTotal > 0 && deltaIdle >= 0) {
                cpuUsagePercent = clampPercent((deltaTotal - deltaIdle) * 100.0 / deltaTotal);
            }
        }

        // Compute Memory & Swap
        long memTotalKb = memKb.getOrDefault("MemTotal", 0L);
        long memTotalBytes = memTotalKb * 1024L;
        long memAvailBytes = 0L;
        long memUsedBytes = 0L;
        double memUsagePercent = -1.0;
        if (memTotalKb > 0) {
            long availKb;
            if (memKb.containsKey("MemAvailable")) {
                availKb = memKb.get("MemAvailable");
            } else {
                availKb = memKb.getOrDefault("MemFree", 0L)
                        + memKb.getOrDefault("Buffers", 0L)
                        + memKb.getOrDefault("Cached", 0L)
                        + memKb.getOrDefault("SReclaimable", 0L);
            }
            availKb = Math.min(availKb, memTotalKb);
            long usedKb = Math.max(0L, memTotalKb - availKb);
            memAvailBytes = availKb * 1024L;
            memUsedBytes = usedKb * 1024L;
            memUsagePercent = clampPercent(usedKb * 100.0 / memTotalKb);
        }

        long swapTotalKb = memKb.getOrDefault("SwapTotal", 0L);
        long swapFreeKb = memKb.getOrDefault("SwapFree", 0L);
        long swapTotalBytes = swapTotalKb * 1024L;
        long swapUsedBytes = Math.max(0L, swapTotalKb - swapFreeKb) * 1024L;

        // Compute Network bandwidth rate (bytes/sec), session cumulative bytes, and session peaks
        double netRxRate = -1.0;
        double netTxRate = -1.0;
        long initialRx = hasNetCounter
                ? (previous != null && previous.hasNetCounter() ? previous.initialNetRxBytes() : netRxBytes)
                : 0L;
        long initialTx = hasNetCounter
                ? (previous != null && previous.hasNetCounter() ? previous.initialNetTxBytes() : netTxBytes)
                : 0L;
        double peakRx = previous != null ? previous.peakRxBytesPerSec() : 0.0;
        double peakTx = previous != null ? previous.peakTxBytesPerSec() : 0.0;

        if (hasNetCounter && previous != null && previous.hasNetCounter()) {
            double dtSeconds = (nowNanos - previous.sampledAtNanos()) / 1_000_000_000.0;
            if (dtSeconds >= 0.1 && netRxBytes >= previous.netRxBytes() && netTxBytes >= previous.netTxBytes()) {
                netRxRate = (netRxBytes - previous.netRxBytes()) / dtSeconds;
                netTxRate = (netTxBytes - previous.netTxBytes()) / dtSeconds;
                peakRx = Math.max(peakRx, netRxRate);
                peakTx = Math.max(peakTx, netTxRate);
            }
        }
        long sessionRxBytes = hasNetCounter ? Math.max(0L, netRxBytes - initialRx) : 0L;
        long sessionTxBytes = hasNetCounter ? Math.max(0L, netTxBytes - initialTx) : 0L;

        ServerMetricsSnapshot snapshot = new ServerMetricsSnapshot(
                hostname,
                kernel,
                cpuUsagePercent,
                cpuCores,
                load1,
                load5,
                load15,
                memTotalBytes,
                memUsedBytes,
                memAvailBytes,
                memUsagePercent,
                swapTotalBytes,
                swapUsedBytes,
                diskMount,
                diskTotalBytes,
                diskUsedBytes,
                diskAvailBytes,
                diskUsagePercent,
                primaryIface,
                linkSpeedMbps,
                netRxRate,
                netTxRate,
                sessionRxBytes,
                sessionTxBytes,
                peakRx,
                peakTx,
                uptimeSec,
                nowInstant != null ? nowInstant : Instant.now()
        );

        SampleState nextState = new SampleState(
                cpuTotal,
                cpuIdle,
                hasCpuCounter,
                netRxBytes,
                netTxBytes,
                initialRx,
                initialTx,
                peakRx,
                peakTx,
                hasNetCounter,
                nowNanos
        );

        return new ParseResult(snapshot, nextState);
    }

    private static boolean isVirtualBridgeIface(String iface) {
        String s = iface.toLowerCase(Locale.ROOT);
        return s.startsWith("veth")
                || s.startsWith("docker")
                || s.startsWith("br-")
                || s.startsWith("virbr")
                || s.startsWith("cni")
                || s.startsWith("flannel")
                || s.startsWith("cali");
    }

    /**
     * Parses Linux /proc/stat aggregate cpu line:
     * cpu user nice system idle iowait irq softirq steal [guest guest_nice]
     * Note: guest/guest_nice are already included in user/nice by the kernel, so sum only columns 0..7.
     */
    private static long[] parseProcStatCpuLine(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 5 || !"cpu".equals(parts[0])) {
            return null;
        }
        int limit = Math.min(parts.length, 9); // parts[1..8] = 8 fields (user..steal)
        long total = 0L;
        long idle = 0L;
        for (int i = 1; i < limit; i++) {
            long v = parseLongSafe(parts[i], -1L);
            if (v < 0L) return null;
            total += v;
            if (i == 4 || i == 5) { // idle + iowait
                idle += v;
            }
        }
        return new long[]{total, idle};
    }

    private static double clampPercent(double val) {
        if (Double.isNaN(val) || Double.isInfinite(val)) return -1.0;
        return Math.max(0.0, Math.min(100.0, val));
    }

    private static long parseLongSafe(String s, long fallback) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static double parseDoubleSafe(String s, double fallback) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
