package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CloudAccountDTO;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.repository.CloudAccountRepository;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class CloudAccountService {
    private final CloudAccountRepository cloudAccountRepository;

    public List<CloudAccount> list(StorageProvider provider, Boolean enabled) {
        if (provider != null && enabled != null) {
            return cloudAccountRepository.findByProviderAndEnabledOrderByIdDesc(provider, enabled);
        }
        if (enabled != null) {
            return cloudAccountRepository.findByEnabledOrderByIdDesc(enabled);
        }
        return cloudAccountRepository.findAll();
    }

    public List<CloudAccountDTO> listSafe(StorageProvider provider, Boolean enabled) {
        return list(provider, enabled).stream().map(this::toSafeDto).collect(Collectors.toList());
    }

    public CloudAccount getRequired(Long id) {
        return cloudAccountRepository.findById(id).orElseThrow(() -> new RuntimeException("云账号不存在: " + id));
    }

    public Optional<CloudAccount> get(Long id) {
        return cloudAccountRepository.findById(id);
    }

    @Transactional
    public CloudAccount create(CloudAccountDTO dto) {
        CloudAccount account = CloudAccount.builder()
                .name(dto.getName())
                .provider(dto.getProvider())
                .enabled(dto.getEnabled())
                .endpoint(dto.getEndpoint())
                .region(dto.getRegion())
                .bucket(dto.getBucket())
                .prefix(dto.getPrefix())
                .accessKeyId(dto.getAccessKeyId())
                .accessKeySecret(dto.getAccessKeySecret())
                .accessKeySecretEnv(dto.getAccessKeySecretEnv())
                .sessionToken(dto.getSessionToken())
                .sessionTokenEnv(dto.getSessionTokenEnv())
                .build();
        CloudAccount saved = cloudAccountRepository.save(account);
        log.info("创建云账号: id={}, name={}, provider={}", saved.getId(), saved.getName(), saved.getProvider());
        return saved;
    }

    @Transactional
    public CloudAccount update(Long id, CloudAccountDTO dto) {
        CloudAccount account = getRequired(id);
        account.setName(dto.getName());
        account.setProvider(dto.getProvider());
        account.setEnabled(dto.getEnabled());
        account.setEndpoint(dto.getEndpoint());
        account.setRegion(dto.getRegion());
        account.setBucket(dto.getBucket());
        account.setPrefix(dto.getPrefix());
        account.setAccessKeyId(dto.getAccessKeyId());
        if (dto.getAccessKeySecret() != null && !dto.getAccessKeySecret().isBlank()) {
            account.setAccessKeySecret(dto.getAccessKeySecret());
        }
        account.setAccessKeySecretEnv(dto.getAccessKeySecretEnv());
        if (dto.getSessionToken() != null && !dto.getSessionToken().isBlank()) {
            account.setSessionToken(dto.getSessionToken());
        }
        account.setSessionTokenEnv(dto.getSessionTokenEnv());
        CloudAccount saved = cloudAccountRepository.save(account);
        log.info("更新云账号: id={}, name={}, provider={}, enabled={}", id, saved.getName(), saved.getProvider(), saved.getEnabled());
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        log.info("删除云账号: id={}", id);
        cloudAccountRepository.deleteById(id);
    }

    public CloudAccountDTO toSafeDto(CloudAccount account) {
        return CloudAccountDTO.builder()
                .id(account.getId())
                .name(account.getName())
                .provider(account.getProvider())
                .enabled(account.getEnabled())
                .endpoint(account.getEndpoint())
                .region(account.getRegion())
                .bucket(account.getBucket())
                .prefix(account.getPrefix())
                .accessKeyId(account.getAccessKeyId())
                .accessKeySecret(null)
                .accessKeySecretEnv(account.getAccessKeySecretEnv())
                .sessionToken(null)
                .sessionTokenEnv(account.getSessionTokenEnv())
                .createdAt(account.getCreatedAt())
                .updatedAt(account.getUpdatedAt())
                .build();
    }


    public String resolveSecret(CloudAccount account) {
        if (account.getAccessKeySecret() != null && !account.getAccessKeySecret().isBlank()) {
            return account.getAccessKeySecret();
        }
        if (account.getAccessKeySecretEnv() != null && !account.getAccessKeySecretEnv().isBlank()) {
            return System.getenv(account.getAccessKeySecretEnv());
        }
        return null;
    }

    public String resolveSessionToken(CloudAccount account) {
        if (account.getSessionToken() != null && !account.getSessionToken().isBlank()) {
            return account.getSessionToken();
        }
        if (account.getSessionTokenEnv() != null && !account.getSessionTokenEnv().isBlank()) {
            return System.getenv(account.getSessionTokenEnv());
        }
        return null;
    }
}
