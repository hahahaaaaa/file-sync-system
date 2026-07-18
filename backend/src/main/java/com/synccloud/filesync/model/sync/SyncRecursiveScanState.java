package com.synccloud.filesync.model.sync;

import java.util.ArrayList;
import java.util.List;

/**
 * 递归同步扫描状态。
 * 保存未扫描目录游标，以及双向同步已见到的云端相对路径。
 */
public class SyncRecursiveScanState {
    public List<SyncScanDirectoryCursor> pendingDirectories;
    public List<String> remoteRelativePaths;
    public boolean bidirectional;

    public SyncRecursiveScanState() {
        this.pendingDirectories = new ArrayList<>();
        this.remoteRelativePaths = new ArrayList<>();
    }

    public SyncRecursiveScanState(boolean bidirectional) {
        this();
        this.bidirectional = bidirectional;
    }
}
