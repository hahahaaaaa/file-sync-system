package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NotificationEmailConfigDTO;
import com.synccloud.filesync.entity.NotificationEmailConfig;
import com.synccloud.filesync.repository.NotificationEmailConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationEmailConfigService {
    public static final long SINGLETON_ID = 1L;
    public static final String DEFAULT_TO_ADDRESS = "2434537952@qq.com";

    private final NotificationEmailConfigRepository repository;

    public NotificationEmailConfig getOrCreate() {
        Optional<NotificationEmailConfig> existing = repository.findById(SINGLETON_ID);
        if (existing.isPresent()) return existing.get();
        NotificationEmailConfig cfg = NotificationEmailConfig.builder()
                .id(SINGLETON_ID)
                .enabled(false)
                .sslEnabled(true)
                .startTlsEnabled(false)
                .smtpPort(465)
                .toAddress(DEFAULT_TO_ADDRESS)
                .taskFailureNotifyEnabled(true)
                .notifyIntervalMinutes(30)
                .build();
        return repository.save(cfg);
    }

    public NotificationEmailConfigDTO getSafeDto() {
        return toSafeDto(getOrCreate());
    }

    public NotificationEmailConfigDTO save(NotificationEmailConfigDTO dto) {
        NotificationEmailConfig existing = getOrCreate();
        if (dto != null) {
            existing.setEnabled(dto.getEnabled());
            existing.setSmtpHost(trimToNull(dto.getSmtpHost()));
            existing.setSmtpPort(dto.getSmtpPort());
            existing.setSmtpUsername(trimToNull(dto.getSmtpUsername()));
            existing.setSmtpPasswordEnv(trimToNull(dto.getSmtpPasswordEnv()));
            existing.setSslEnabled(dto.getSslEnabled());
            existing.setStartTlsEnabled(dto.getStartTlsEnabled());
            existing.setFromAddress(trimToNull(dto.getFromAddress()));
            existing.setToAddress(trimToNull(dto.getToAddress()));
            existing.setTaskFailureNotifyEnabled(dto.getTaskFailureNotifyEnabled());
            existing.setNotifyStartTime(dto.getNotifyStartTime());
            existing.setNotifyEndTime(dto.getNotifyEndTime());
            existing.setNotifyIntervalMinutes(dto.getNotifyIntervalMinutes());
            if (dto.getSmtpPassword() != null && !dto.getSmtpPassword().isBlank()) {
                existing.setSmtpPassword(dto.getSmtpPassword());
            }
        }
        if (existing.getToAddress() == null || existing.getToAddress().isBlank()) {
            existing.setToAddress(DEFAULT_TO_ADDRESS);
        }
        NotificationEmailConfig saved = repository.save(existing);
        log.info("保存邮件通知配置: enabled={}, smtpHost={}, toAddress={}", saved.getEnabled(), saved.getSmtpHost(), saved.getToAddress());
        return toSafeDto(saved);
    }

    public void markNotifiedNow() {
        NotificationEmailConfig cfg = getOrCreate();
        cfg.setLastNotifyTime(java.time.LocalDateTime.now());
        repository.save(cfg);
        log.info("更新邮件通知时间: lastNotifyTime={}", cfg.getLastNotifyTime());
    }

    public String resolveSmtpPassword(NotificationEmailConfig cfg) {
        if (cfg == null) return null;
        if (cfg.getSmtpPassword() != null && !cfg.getSmtpPassword().isBlank()) return cfg.getSmtpPassword();
        if (cfg.getSmtpPasswordEnv() != null && !cfg.getSmtpPasswordEnv().isBlank()) {
            String env = System.getenv(cfg.getSmtpPasswordEnv().trim());
            if (env != null && !env.isBlank()) return env.trim();
        }
        return null;
    }

    public SmtpEmailSender.SmtpEmailSenderConfig toSenderConfig(NotificationEmailConfig cfg) {
        if (cfg == null) return null;
        return new SmtpEmailSender.SmtpEmailSenderConfig(
                Boolean.TRUE.equals(cfg.getEnabled()),
                trimToNull(cfg.getSmtpHost()),
                cfg.getSmtpPort(),
                trimToNull(cfg.getSmtpUsername()),
                resolveSmtpPassword(cfg),
                Boolean.TRUE.equals(cfg.getSslEnabled()),
                Boolean.TRUE.equals(cfg.getStartTlsEnabled()),
                trimToNull(cfg.getFromAddress()),
                trimToNull(cfg.getToAddress())
        );
    }

    private NotificationEmailConfigDTO toSafeDto(NotificationEmailConfig cfg) {
        if (cfg == null) return null;
        boolean passwordConfigured = (cfg.getSmtpPassword() != null && !cfg.getSmtpPassword().isBlank())
                || (cfg.getSmtpPasswordEnv() != null && !cfg.getSmtpPasswordEnv().isBlank());
        return NotificationEmailConfigDTO.builder()
                .id(cfg.getId())
                .enabled(cfg.getEnabled())
                .smtpHost(cfg.getSmtpHost())
                .smtpPort(cfg.getSmtpPort())
                .smtpUsername(cfg.getSmtpUsername())
                .smtpPassword(null)
                .smtpPasswordEnv(cfg.getSmtpPasswordEnv())
                .sslEnabled(cfg.getSslEnabled())
                .startTlsEnabled(cfg.getStartTlsEnabled())
                .fromAddress(cfg.getFromAddress())
                .toAddress(cfg.getToAddress())
                .taskFailureNotifyEnabled(cfg.getTaskFailureNotifyEnabled())
                .notifyStartTime(cfg.getNotifyStartTime())
                .notifyEndTime(cfg.getNotifyEndTime())
                .notifyIntervalMinutes(cfg.getNotifyIntervalMinutes())
                .lastNotifyTime(cfg.getLastNotifyTime())
                .passwordConfigured(passwordConfigured)
                .createdAt(cfg.getCreatedAt())
                .updatedAt(cfg.getUpdatedAt())
                .build();
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
