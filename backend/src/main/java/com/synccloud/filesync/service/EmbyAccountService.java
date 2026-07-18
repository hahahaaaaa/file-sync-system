package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.EmbyAccountDTO;
import com.synccloud.filesync.entity.EmbyAccount;
import com.synccloud.filesync.repository.EmbyAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmbyAccountService {
    private final EmbyAccountRepository repository;

    public EmbyAccount getById(Long id) {
        return repository.findById(id).orElseThrow(() -> new IllegalArgumentException("账号不存在"));
    }

    public String resolveApiKey(EmbyAccount account) {
        if (account == null) return null;
        if (account.getApiKey() != null && !account.getApiKey().isBlank()) return account.getApiKey();
        if (account.getApiKeyEnv() != null && !account.getApiKeyEnv().isBlank()) {
            String env = System.getenv(account.getApiKeyEnv().trim());
            if (env != null && !env.isBlank()) return env.trim();
        }
        return null;
    }

    public List<EmbyAccountDTO> listSafe(Boolean enabled) {
        List<EmbyAccount> accounts = enabled == null ? repository.findAll() : repository.findByEnabledOrderByIdDesc(enabled);
        return accounts.stream().map(this::toSafeDto).collect(Collectors.toList());
    }

    public EmbyAccountDTO create(EmbyAccountDTO dto) {
        EmbyAccount saved = repository.save(fromDto(dto, null));
        log.info("创建Emby账号: id={}, name={}, serverUrl={}", saved.getId(), saved.getName(), saved.getServerUrl());
        return toSafeDto(saved);
    }

    public EmbyAccountDTO update(Long id, EmbyAccountDTO dto) {
        EmbyAccount existing = repository.findById(id).orElseThrow(() -> new IllegalArgumentException("账号不存在"));
        EmbyAccount saved = repository.save(fromDto(dto, existing));
        log.info("更新Emby账号: id={}, name={}, enabled={}", id, saved.getName(), saved.getEnabled());
        return toSafeDto(saved);
    }

    public void delete(Long id) {
        log.info("删除Emby账号: id={}", id);
        repository.deleteById(id);
    }

    @Transactional
    public void updateStatus(Long id, String status, String errorMessage) {
        repository.findById(id).ifPresent(a -> {
            log.info("更新Emby账号状态: id={}, name={}, status={}->{}", id, a.getName(), a.getStatus(), status);
            a.setStatus(status);
            a.setErrorMessage(errorMessage);
            a.setLastProbeTime(LocalDateTime.now());
            repository.save(a);
        });
    }

    private EmbyAccountDTO toSafeDto(EmbyAccount a) {
        if (a == null) return null;
        return EmbyAccountDTO.builder()
                .id(a.getId())
                .name(a.getName())
                .serverUrl(a.getServerUrl())
                .apiKey(null)
                .apiKeyEnv(a.getApiKeyEnv())
                .enabled(a.getEnabled())
                .status(a.getStatus())
                .errorMessage(a.getErrorMessage())
                .lastProbeTime(a.getLastProbeTime())
                .createdAt(a.getCreatedAt())
                .updatedAt(a.getUpdatedAt())
                .build();
    }

    private EmbyAccount fromDto(EmbyAccountDTO dto, EmbyAccount existing) {
        EmbyAccount a = Optional.ofNullable(existing).orElseGet(EmbyAccount::new);
        a.setName(dto.getName());
        a.setServerUrl(dto.getServerUrl());
        a.setApiKeyEnv(dto.getApiKeyEnv());
        a.setEnabled(dto.getEnabled());
        if (dto.getApiKey() != null && !dto.getApiKey().isBlank()) {
            a.setApiKey(dto.getApiKey());
        }
        return a;
    }
}

