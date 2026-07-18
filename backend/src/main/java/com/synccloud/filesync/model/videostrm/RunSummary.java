package com.synccloud.filesync.model.videostrm;

public class RunSummary {
    public long durationMs;
    public int scannedCount;
    public int generatedCount;
    public int refreshedCount;
    public int movedCount;
    public int deletedStrmCount;
    public int deletedCloudCount;
    public int failedCount;
    public int skippedCount;

    public boolean hasStrmChanges() {
        return generatedCount > 0 || refreshedCount > 0 || movedCount > 0 || deletedStrmCount > 0;
    }
}
