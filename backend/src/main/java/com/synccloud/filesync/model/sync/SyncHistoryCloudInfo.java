package com.synccloud.filesync.model.sync;

import com.synccloud.filesync.storage.StorageProvider;

/**
 * 云账户信息解析结果
 */
public class SyncHistoryCloudInfo {
    public final StorageProvider provider;
    public final Long cloudAccountId;

    public SyncHistoryCloudInfo(StorageProvider provider, Long cloudAccountId) {
        this.provider = provider;
        this.cloudAccountId = cloudAccountId;
    }
}
