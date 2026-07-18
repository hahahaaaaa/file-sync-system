package com.synccloud.filesync.model.sync;

import com.synccloud.filesync.entity.SyncHistory;

/**
 * 下载结果封装
 */
public class SyncDownloadResult {
    public SyncFileOperation op;
    public SyncHistory.OperationStatus status;
    public String errorMessage;
    public long duration;

    public SyncDownloadResult(SyncFileOperation op, SyncHistory.OperationStatus status, String errorMessage, long duration) {
        this.op = op;
        this.status = status;
        this.errorMessage = errorMessage;
        this.duration = duration;
    }
}
