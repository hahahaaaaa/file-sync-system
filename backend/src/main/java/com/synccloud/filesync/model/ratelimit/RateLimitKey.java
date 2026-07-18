package com.synccloud.filesync.model.ratelimit;

import com.synccloud.filesync.storage.StorageProvider;

import java.util.Objects;

/**
 * 限流键
 */
public final class RateLimitKey {
    private final StorageProvider provider;
    private final String accountId;
    private final Long cloudAccountId;

    public RateLimitKey(StorageProvider provider, String accountId, Long cloudAccountId) {
        this.provider = provider;
        this.accountId = accountId;
        this.cloudAccountId = cloudAccountId;
    }

    public StorageProvider provider() { return provider; }
    public String accountId() { return accountId; }
    public Long cloudAccountId() { return cloudAccountId; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        RateLimitKey that = (RateLimitKey) o;
        return provider == that.provider
                && Objects.equals(accountId, that.accountId)
                && Objects.equals(cloudAccountId, that.cloudAccountId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(provider, accountId, cloudAccountId);
    }
}
