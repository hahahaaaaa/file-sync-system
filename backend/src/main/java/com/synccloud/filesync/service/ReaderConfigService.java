package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.ReaderConnectionConfig;
import com.synccloud.filesync.repository.ReaderConnectionConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderConfigService {

    private final ReaderConnectionConfigRepository configRepository;

    public Optional<ReaderConnectionConfig> getConfig() {
        return configRepository.findFirstByOrderByIdAsc();
    }

    @Transactional
    public ReaderConnectionConfig saveConfig(ReaderConnectionConfig config) {
        Optional<ReaderConnectionConfig> existing = configRepository.findFirstByOrderByIdAsc();
        if (existing.isPresent()) {
            ReaderConnectionConfig entity = existing.get();
            entity.setEnabled(config.isEnabled());
            entity.setReaderBaseUrl(config.getReaderBaseUrl());
            entity.setApiPrefix(config.getApiPrefix());
            entity.setBackendPublicBaseUrl(config.getBackendPublicBaseUrl());
            entity.setBookSourceName(config.getBookSourceName());
            entity.setBookSourceStatus(config.getBookSourceStatus());
            entity.setAuthMode(config.getAuthMode());
            entity.setUsername(config.getUsername());
            entity.setEncryptedPassword(config.getEncryptedPassword());
            entity.setCustomHeader(config.getCustomHeader());
            entity.setAutoPushNewNovel(config.isAutoPushNewNovel());
            entity.setAutoPushChapterUpdate(config.isAutoPushChapterUpdate());
            entity.setAutoImportBookSource(config.isAutoImportBookSource());
            entity.setAutoRetryMax(config.getAutoRetryMax());
            entity.setBookSourceVersion(config.getBookSourceVersion());
            return configRepository.save(entity);
        }
        return configRepository.save(config);
    }

    @Transactional
    public void updateTestResult(boolean success, String message) {
        configRepository.findFirstByOrderByIdAsc().ifPresent(config -> {
            String safeMessage = message == null || message.isBlank()
                    ? "Reader 服务不可达或已关闭"
                    : message;
            config.setLastTestedAt(LocalDateTime.now());
            config.setLastTestResult((success ? "OK: " : "FAIL: ") + safeMessage);
            configRepository.save(config);
        });
    }

    @Transactional
    public void updateBookSourceStatus(String status, String version) {
        configRepository.findFirstByOrderByIdAsc().ifPresent(config -> {
            config.setBookSourceStatus(status);
            if (version != null) {
                config.setBookSourceVersion(version);
            }
            configRepository.save(config);
        });
    }

    public boolean isEnabled() {
        return configRepository.findFirstByOrderByIdAsc()
                .map(ReaderConnectionConfig::isEnabled)
                .orElse(false);
    }

    public String getReaderBaseUrl() {
        return configRepository.findFirstByOrderByIdAsc()
                .map(ReaderConnectionConfig::getReaderBaseUrl)
                .orElse(null);
    }
}
