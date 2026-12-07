package com.opsassistant.domain.server;

import java.time.Instant;
import java.util.Locale;

/**
 * Immutable point-in-time snapshot of a connected Linux server's system health & network bandwidth metrics.
 */
public record ServerMetricsSnapshot(
        String hostname,
        String kernel,
        double cpuUsagePercent,
        int cpuCores,
        double load1,
        double load5,
        double load15,
        long memTotalBytes,
        long memUsedBytes,
        long memAvailableBytes,
        double memUsagePercent,
        long swapTotalBytes,
        long swapUsedBytes,
        String diskMount,
        long diskTotalBytes,
        long diskUsedBytes,
        long diskAvailBytes,
        double diskUsagePercent,
        String netInterface,
        int netLinkSpeedMbps,
        double netRxBytesPerSec,
        double netTxBytesPerSec,
        long netSessionRxBytes,
        long netSessionTxBytes,
        double netPeakRxBytesPerSec,
        double netPeakTxBytesPerSec,
        long uptimeSeconds,
        Instant collectedAt
) {
    public boolean hasCpuPercent() {
        return cpuUsagePercent >= 0.0;
    }

    public boolean hasLoad() {
        return load1 >= 0.0;
    }

    public boolean hasMemory() {
        return memTotalBytes > 0 && memUsagePercent >= 0.0;
    }

    public boolean hasSwap() {
        return swapTotalBytes > 0;
    }

    public boolean hasDisk() {
        return diskTotalBytes > 0 && diskUsagePercent >= 0.0;
    }

    public boolean hasNetworkRate() {
        return netRxBytesPerSec >= 0.0 && netTxBytesPerSec >= 0.0;
    }

    public boolean hasNetLinkSpeed() {
        return netLinkSpeedMbps > 0;
    }

    public double totalBandwidthBytesPerSec() {
        return hasNetworkRate() ? (netRxBytesPerSec + netTxBytesPerSec) : -1.0;
    }

    /**
     * Full-duplex peak directional bandwidth utilization percentage when NIC link speed is known.
     */
    public double bandwidthUtilizationPercent() {
        if (!hasNetworkRate() || !hasNetLinkSpeed()) {
            return -1.0;
        }
        double peakDirectionMbps = Math.max(netRxBytesPerSec, netTxBytesPerSec) * 8.0 / 1_000_000.0;
        return Math.max(0.0, Math.min(100.0, peakDirectionMbps / netLinkSpeedMbps * 100.0));
    }

    public boolean hasUptime() {
        return uptimeSeconds >= 0;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) return "--";
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mb);
        double gb = mb / 1024.0;
        if (gb < 1024.0) return String.format(Locale.ROOT, "%.2f GB", gb);
        double tb = gb / 1024.0;
        return String.format(Locale.ROOT, "%.2f TB", tb);
    }

    public static String formatRate(double bytesPerSec) {
        if (bytesPerSec < 0.0) return "--";
        if (bytesPerSec < 1024.0) return String.format(Locale.ROOT, "%.0f B/s", bytesPerSec);
        double kb = bytesPerSec / 1024.0;
        if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB/s", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.ROOT, "%.2f MB/s", mb);
        double gb = mb / 1024.0;
        return String.format(Locale.ROOT, "%.2f GB/s", gb);
    }

    /**
     * Formats network bandwidth in standard bit-rate units (bps / Kbps / Mbps / Gbps).
     */
    public static String formatBandwidth(double bytesPerSec) {
        if (bytesPerSec < 0.0) return "--";
        double bitsPerSec = bytesPerSec * 8.0;
        if (bitsPerSec < 1000.0) return String.format(Locale.ROOT, "%.0f bps", bitsPerSec);
        double kbps = bitsPerSec / 1000.0;
        if (kbps < 1000.0) return String.format(Locale.ROOT, "%.1f Kbps", kbps);
        double mbps = kbps / 1000.0;
        if (mbps < 1000.0) return String.format(Locale.ROOT, "%.2f Mbps", mbps);
        double gbps = mbps / 1000.0;
        return String.format(Locale.ROOT, "%.2f Gbps", gbps);
    }

    public static String formatLinkSpeed(int linkSpeedMbps) {
        if (linkSpeedMbps <= 0) return "云/虚拟网卡";
        if (linkSpeedMbps >= 1000 && linkSpeedMbps % 1000 == 0) {
            return (linkSpeedMbps / 1000) + " Gbps";
        }
        return linkSpeedMbps + " Mbps";
    }

    public static String formatUptime(long uptimeSeconds) {
        if (uptimeSeconds < 0) return "--";
        long days = uptimeSeconds / 86400;
        long hours = (uptimeSeconds % 86400) / 3600;
        long minutes = (uptimeSeconds % 3600) / 60;
        if (days > 0) {
            return days + "天 " + hours + "小时 " + minutes + "分";
        }
        if (hours > 0) {
            return hours + "小时 " + minutes + "分";
        }
        return Math.max(1, minutes) + "分钟";
    }
}
