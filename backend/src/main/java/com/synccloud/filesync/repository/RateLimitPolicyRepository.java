package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.RateLimitPolicy;
import com.synccloud.filesync.storage.StorageProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RateLimitPolicyRepository extends JpaRepository<RateLimitPolicy, Long> {
    Optional<RateLimitPolicy> findFirstByProviderAndCloudAccountId(StorageProvider provider, Long cloudAccountId);

    Optional<RateLimitPolicy> findFirstByProviderAndAccountId(StorageProvider provider, String accountId);

    List<RateLimitPolicy> findByProvider(StorageProvider provider);
}
