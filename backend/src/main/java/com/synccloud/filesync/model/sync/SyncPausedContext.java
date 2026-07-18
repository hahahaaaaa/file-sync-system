package com.synccloud.filesync.model.sync;

import java.util.ArrayList;
import java.util.List;

/**
 * 同步任务暂停上下文
 */
public class SyncPausedContext {
    public List<SyncFileOperation> uploadOps;
    public List<SyncFileOperation> downloadOps;
    public long totalBytes;
    public int processedCount;
    public long transferredBytes;
    public SyncRecursiveScanState scanState;

    // 用于文件夹打包下载模式
    public boolean isFolderPackMode;

    public SyncPausedContext() {
        this.uploadOps = new ArrayList<>();
        this.downloadOps = new ArrayList<>();
    }
}
