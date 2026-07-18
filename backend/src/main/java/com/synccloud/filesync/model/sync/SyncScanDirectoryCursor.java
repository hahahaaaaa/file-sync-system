package com.synccloud.filesync.model.sync;

/**
 * 递归扫描目录游标，用于暂停后从下一页继续扫描。
 */
public class SyncScanDirectoryCursor {
    public String directoryId;
    public String relativePath;
    public int offset;

    public SyncScanDirectoryCursor() {
    }

    public SyncScanDirectoryCursor(String directoryId, String relativePath, int offset) {
        this.directoryId = directoryId;
        this.relativePath = relativePath;
        this.offset = offset;
    }
}
