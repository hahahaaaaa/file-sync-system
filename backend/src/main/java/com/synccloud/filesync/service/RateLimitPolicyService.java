package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.RateLimitPolicyDTO;
import com.synccloud.filesync.entity.RateLimitPolicy;
import com.synccloud.filesync.entity.RateLimitStrategy;
import com.synccloud.filesync.repository.RateLimitPolicyRepository;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimitPolicyService {
    private final RateLimitPolicyRepository repository;

    private boolean isOAuthProvider(StorageProvider provider) {
        return provider == StorageProvider.CLOUD115 || provider == StorageProvider.BAIDU_PAN;
    }

    public List<RateLimitPolicyDTO> listAll() {
        return repository.findAll().stream().map(this::toDto).toList();
    }

    public RateLimitPolicyDTO upsert(RateLimitPolicyDTO dto) {
        if (dto == null || dto.getProvider() == null) {
            throw new IllegalArgumentException("provider required");
        }
        StorageProvider provider = dto.getProvider();
        Optional<RateLimitPolicy> existing;
        if (isOAuthProvider(provider)) {
            existing = repository.findFirstByProviderAndAccountId(provider, dto.getAccountId());
        } else {
            existing = repository.findFirstByProviderAndCloudAccountId(provider, dto.getCloudAccountId());
        }
        RateLimitPolicy e = existing.orElseGet(RateLimitPolicy::new);
        e.setProvider(provider);
        e.setAccountId(isOAuthProvider(provider) ? dto.getAccountId() : null);
        e.setCloudAccountId(isOAuthProvider(provider) ? null : dto.getCloudAccountId());
        e.setEnabled(dto.getEnabled());
        e.setStrategy(dto.getStrategy());
        e.setWaitSeconds(dto.getWaitSeconds());
        e.setEmailNotify(dto.getEmailNotify());
        RateLimitPolicy saved = repository.save(e);
        log.info("更新限流策略: provider={}, accountId={}, cloudAccountId={}, strategy={}, waitSeconds={}, enabled={}",
                saved.getProvider(), saved.getAccountId(), saved.getCloudAccountId(),
                saved.getStrategy(), saved.getWaitSeconds(), saved.getEnabled());
        return toDto(saved);
    }

    public RateLimitPolicy getEffectivePolicy(StorageProvider provider, String accountId, Long cloudAccountId) {
        if (provider == null) {
            return defaultPolicy(StorageProvider.CLOUD115, null, null);
        }
        if (isOAuthProvider(provider)) {
            Optional<RateLimitPolicy> exact = repository.findFirstByProviderAndAccountId(provider, accountId);
            if (exact.isPresent()) return exact.get();
        } else {
            Optional<RateLimitPolicy> exact = repository.findFirstByProviderAndCloudAccountId(provider, cloudAccountId);
            if (exact.isPresent()) return exact.get();
        }
        Optional<RateLimitPolicy> providerDefault = repository.findFirstByProviderAndCloudAccountId(provider, null);
        if (providerDefault.isPresent()) return providerDefault.get();
        return defaultPolicy(provider, accountId, cloudAccountId);
    }

    private RateLimitPolicy defaultPolicy(StorageProvider provider, String accountId, Long cloudAccountId) {
        return RateLimitPolicy.builder()
                .provider(provider)
                .accountId(isOAuthProvider(provider) ? accountId : null)
                .cloudAccountId(isOAuthProvider(provider) ? null : cloudAccountId)
                .enabled(true)
                .strategy(RateLimitStrategy.QUEUE)
                .waitSeconds(1800)
                .emailNotify(true)
                .build();
    }

    private RateLimitPolicyDTO toDto(RateLimitPolicy e) {
        if (e == null) return null;
        return RateLimitPolicyDTO.builder()
                .id(e.getId())
                .provider(e.getProvider())
                .accountId(e.getAccountId())
                .cloudAccountId(e.getCloudAccountId())
                .enabled(e.getEnabled())
                .strategy(e.getStrategy())
                .waitSeconds(e.getWaitSeconds())
                .emailNotify(e.getEmailNotify())
                .build();
    }
}
