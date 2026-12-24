package com.synccloud.filesync.backup;

import com.synccloud.filesync.storage.StorageAccount;
import com.synccloud.filesync.storage.StorageProvider;

/**
 * oauth_token 账号的存储账户适配：dbId 用于百度链路（按 id 取 token），
 * accountKey（accountId）用于 115 链路（按业务账号取 token）。
 */
public class OAuthStorageAccount implements StorageAccount {

    private final Long dbId;
    private final String accountKey;
    private final StorageProvider provider;

    public OAuthStorageAccount(Long dbId, String accountKey, StorageProvider provider) {
        this.dbId = dbId;
        this.accountKey = accountKey;
        this.provider = provider;
    }

    @Override
    public Long getId() {
        return dbId;
    }

    @Override
    public StorageProvider getProvider() {
        return provider;
    }

    public String getAccountKey() {
        return accountKey;
    }
}
