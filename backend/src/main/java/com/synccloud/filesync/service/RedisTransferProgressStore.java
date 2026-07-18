package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.ProgressProperties;
import com.synccloud.filesync.entity.FileTransferProgress;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "progress.store", havingValue = "redis", matchIfMissing = true)
public class RedisTransferProgressStore implements TransferProgressStore {
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ProgressProperties progressProperties;

    @Override
    public FileTransferProgress save(FileTransferProgress progress) {
        if (progress == null) {
            return null;
        }
        try {
            if (progress.getId() == null) {
                Long id = redisTemplate.opsForValue().increment(sequenceKey());
                progress.setId(id);
                progress.setCreatedTime(LocalDateTime.now());
            }
            progress.setUpdatedTime(LocalDateTime.now());
            if (progress.getTransferredSize() == null) {
                progress.setTransferredSize(0L);
            }
            if (progress.getStatus() == null) {
                progress.setStatus(FileTransferProgress.TransferStatus.PENDING);
            }
            redisTemplate.opsForValue().set(progressKey(progress.getId()), objectMapper.writeValueAsString(progress), ttl());
            updateIndexes(progress);
        } catch (Exception e) {
            log.warn("保存传输进度到Redis失败: progressId={}, error={}", progress.getId(), e.getMessage());
        }
        return progress;
    }

    @Override
    public Optional<FileTransferProgress> findById(Long progressId) {
        if (progressId == null) {
            return Optional.empty();
        }
        try {
            String value = redisTemplate.opsForValue().get(progressKey(progressId));
            if (value == null || value.isBlank()) {
                redisTemplate.opsForSet().remove(activeKey(), String.valueOf(progressId));
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(value, FileTransferProgress.class));
        } catch (Exception e) {
            log.warn("读取Redis传输进度失败: progressId={}, error={}", progressId, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<FileTransferProgress> findByFileSha1AndStatus(String fileSha1, FileTransferProgress.TransferStatus status) {
        if (fileSha1 == null || fileSha1.isBlank()) {
            return Optional.empty();
        }
        try {
            String progressId = redisTemplate.opsForValue().get(sha1Key(fileSha1));
            if (progressId == null || progressId.isBlank()) {
                return Optional.empty();
            }
            return findById(Long.parseLong(progressId))
                    .filter(progress -> status == progress.getStatus());
        } catch (Exception e) {
            log.warn("按SHA1读取Redis传输进度失败: sha1={}, error={}", fileSha1, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public List<FileTransferProgress> findByStatusIn(List<FileTransferProgress.TransferStatus> statuses) {
        try {
            Set<String> ids = redisTemplate.opsForSet().members(activeKey());
            if (ids == null || ids.isEmpty()) {
                return List.of();
            }
            return ids.stream()
                    .map(this::parseLong)
                    .flatMap(Optional::stream)
                    .map(this::findById)
                    .flatMap(Optional::stream)
                    .filter(progress -> statuses.contains(progress.getStatus()))
                    .toList();
        } catch (Exception e) {
            log.warn("读取Redis传输进度索引失败: {}", e.getMessage());
            return List.of();
        }
    }

    @Override
    public void deleteCompletedBefore(LocalDateTime beforeTime) {
        // Completed transfer snapshots are removed from active indexes and expire by TTL.
    }

    @Override
    public void deleteBySyncTaskId(Long taskId) {
        if (taskId == null) {
            return;
        }
        findByStatusIn(List.of(
                FileTransferProgress.TransferStatus.PENDING,
                FileTransferProgress.TransferStatus.UPLOADING,
                FileTransferProgress.TransferStatus.DOWNLOADING,
                FileTransferProgress.TransferStatus.PAUSED,
                FileTransferProgress.TransferStatus.FAILED
        )).stream()
                .filter(progress -> taskId.equals(progress.getSyncTaskId()))
                .forEach(progress -> deleteProgress(progress.getId()));
    }

    private void updateIndexes(FileTransferProgress progress) {
        String id = String.valueOf(progress.getId());
        if (isActive(progress.getStatus())) {
            redisTemplate.opsForSet().add(activeKey(), id);
            if (progress.getFileSha1() != null && !progress.getFileSha1().isBlank()) {
                redisTemplate.opsForValue().set(sha1Key(progress.getFileSha1()), id, ttl());
            }
            if (progress.getUploadId() != null && !progress.getUploadId().isBlank()) {
                redisTemplate.opsForValue().set(uploadKey(progress.getUploadId()), id, ttl());
            }
            return;
        }
        redisTemplate.opsForSet().remove(activeKey(), id);
        if (progress.getFileSha1() != null && !progress.getFileSha1().isBlank()) {
            redisTemplate.delete(sha1Key(progress.getFileSha1()));
        }
        if (progress.getUploadId() != null && !progress.getUploadId().isBlank()) {
            redisTemplate.delete(uploadKey(progress.getUploadId()));
        }
    }

    private boolean isActive(FileTransferProgress.TransferStatus status) {
        return status == FileTransferProgress.TransferStatus.PENDING
                || status == FileTransferProgress.TransferStatus.UPLOADING
                || status == FileTransferProgress.TransferStatus.DOWNLOADING
                || status == FileTransferProgress.TransferStatus.PAUSED
                || status == FileTransferProgress.TransferStatus.FAILED;
    }

    private void deleteProgress(Long progressId) {
        findById(progressId).ifPresent(progress -> {
            redisTemplate.delete(progressKey(progressId));
            redisTemplate.opsForSet().remove(activeKey(), String.valueOf(progressId));
            if (progress.getFileSha1() != null) {
                redisTemplate.delete(sha1Key(progress.getFileSha1()));
            }
            if (progress.getUploadId() != null) {
                redisTemplate.delete(uploadKey(progress.getUploadId()));
            }
        });
    }

    private Optional<Long> parseLong(String value) {
        try {
            return Optional.of(Long.parseLong(value));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private Duration ttl() {
        return Duration.ofDays(progressProperties.getRedis().getTransferTtlDays());
    }

    private String progressKey(Long progressId) {
        return keyPrefix() + ":transfer:progress:" + progressId;
    }

    private String activeKey() {
        return keyPrefix() + ":transfer:active";
    }

    private String sha1Key(String sha1) {
        return keyPrefix() + ":transfer:sha1:" + sha1;
    }

    private String uploadKey(String uploadId) {
        return keyPrefix() + ":transfer:upload:" + uploadId;
    }

    private String sequenceKey() {
        return keyPrefix() + ":transfer:sequence";
    }

    private String keyPrefix() {
        String prefix = progressProperties.getRedis().getKeyPrefix();
        return prefix == null || prefix.isBlank() ? "filesync" : prefix.trim();
    }
}
