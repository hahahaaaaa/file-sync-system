package com.synccloud.filesync.model.sync;

/**
 * 传输统计（速度、预估时间）
 */
public class SyncTransferStats {
    private long startTime;
    private long totalBytes;
    public long transferredBytes;
    private long lastUpdateTime;
    private long lastTransferredBytes;
    private double currentSpeed;

    public SyncTransferStats() {
        this.startTime = System.currentTimeMillis();
        this.lastUpdateTime = startTime;
    }

    public void updateProgress(long transferred, long total) {
        this.transferredBytes = transferred;
        this.totalBytes = total;

        long now = System.currentTimeMillis();
        long elapsed = now - lastUpdateTime;

        if (elapsed > 1000) { // 每秒更新一次速度
            long bytesInPeriod = transferred - lastTransferredBytes;
            this.currentSpeed = (bytesInPeriod * 1000.0) / elapsed;
            this.lastUpdateTime = now;
            this.lastTransferredBytes = transferred;
        }
    }

    public double getSpeed() {
        return currentSpeed;
    }

    public String getEstimatedTime() {
        if (currentSpeed <= 0 || transferredBytes >= totalBytes) {
            return "--";
        }
        long remainingBytes = totalBytes - transferredBytes;
        long remainingSeconds = (long) (remainingBytes / currentSpeed);

        if (remainingSeconds < 60) {
            return remainingSeconds + "秒";
        } else if (remainingSeconds < 3600) {
            return (remainingSeconds / 60) + "分" + (remainingSeconds % 60) + "秒";
        } else {
            return (remainingSeconds / 3600) + "小时" + ((remainingSeconds % 3600) / 60) + "分";
        }
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public void setTotalBytes(long totalBytes) {
        this.totalBytes = totalBytes;
    }
}
