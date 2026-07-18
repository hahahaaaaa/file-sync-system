package com.synccloud.filesync.service.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.ProgressProperties;
import com.synccloud.filesync.dto.SyncProgressDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "progress.store", havingValue = "redis", matchIfMissing = true)
public class RedisProgressStore implements ProgressStore {
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ProgressProperties progressProperties;

    @Override
    public void saveSyncProgress(SyncProgressDTO progress) {
        if (progress == null || progress.getTaskId() == null) {
            return;
        }
        try {
            String value = objectMapper.writeValueAsString(progress);
            redisTemplate.opsForValue().set(syncProgressKey(progress.getTaskId()), value, syncTtl());
            redisTemplate.opsForSet().add(syncRunningKey(), String.valueOf(progress.getTaskId()));
        } catch (Exception e) {
            log.warn("保存同步进度到Redis失败: taskId={}, error={}", progress.getTaskId(), e.getMessage());
        }
    }

    @Override
    public Optional<SyncProgressDTO> getSyncProgress(Long taskId) {
        if (taskId == null) {
            return Optional.empty();
        }
        try {
            String value = redisTemplate.opsForValue().get(syncProgressKey(taskId));
            if (value == null || value.isBlank()) {
                redisTemplate.opsForSet().remove(syncRunningKey(), String.valueOf(taskId));
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(value, SyncProgressDTO.class));
        } catch (Exception e) {
            log.warn("读取Redis同步进度失败: taskId={}, error={}", taskId, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public List<SyncProgressDTO> listRunningSyncProgress() {
        try {
            Set<String> taskIds = redisTemplate.opsForSet().members(syncRunningKey());
            if (taskIds == null || taskIds.isEmpty()) {
                return List.of();
            }
            return taskIds.stream()
                    .map(this::parseTaskId)
                    .flatMap(Optional::stream)
                    .map(this::getSyncProgress)
                    .flatMap(Optional::stream)
                    .toList();
        } catch (Exception e) {
            log.warn("读取Redis运行中同步进度索引失败: {}", e.getMessage());
            return List.of();
        }
    }

    @Override
    public void removeSyncProgress(Long taskId) {
        if (taskId == null) {
            return;
        }
        try {
            redisTemplate.delete(syncProgressKey(taskId));
            redisTemplate.opsForSet().remove(syncRunningKey(), String.valueOf(taskId));
        } catch (Exception e) {
            log.warn("删除Redis同步进度失败: taskId={}, error={}", taskId, e.getMessage());
        }
    }

    private Optional<Long> parseTaskId(String value) {
        try {
            return Optional.of(Long.parseLong(value));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private Duration syncTtl() {
        return Duration.ofHours(progressProperties.getRedis().getSyncTtlHours());
    }

    private String syncProgressKey(Long taskId) {
        return keyPrefix() + ":sync:progress:" + taskId;
    }

    private String syncRunningKey() {
        return keyPrefix() + ":sync:running";
    }

    private String keyPrefix() {
        String prefix = progressProperties.getRedis().getKeyPrefix();
        return prefix == null || prefix.isBlank() ? "filesync" : prefix.trim();
    }
}
