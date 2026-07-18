package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.SyncTaskPauseState;
import com.synccloud.filesync.repository.SyncTaskPauseStateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 同步任务暂停状态持久化服务
 * 负责将暂停状态（JSON 格式）保存到数据库，以及恢复时读取
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PauseStateService {

    private final SyncTaskPauseStateRepository repository;
    private final ObjectMapper objectMapper;

    @Transactional
    public void savePauseState(Long taskId, String downloadOpsJson, String uploadOpsJson,
                               Long totalBytes, Integer processedCount, Long transferredBytes,
                               String phase, String progressJson) {
        savePauseState(taskId, downloadOpsJson, uploadOpsJson, totalBytes, processedCount,
                transferredBytes, phase, progressJson, null);
    }

    @Transactional
    public void savePauseState(Long taskId, String downloadOpsJson, String uploadOpsJson,
                               Long totalBytes, Integer processedCount, Long transferredBytes,
                               String phase, String progressJson, String scanStateJson) {
        try {
            SyncTaskPauseState state = repository.findById(taskId).orElse(null);
            if (state == null) {
                state = SyncTaskPauseState.builder()
                        .taskId(taskId)
                        .build();
            }
            state.setDownloadOpsJson(downloadOpsJson);
            state.setUploadOpsJson(uploadOpsJson);
            state.setTotalBytes(totalBytes);
            state.setProcessedCount(processedCount);
            state.setTransferredBytes(transferredBytes);
            state.setPhase(phase);
            state.setProgressJson(progressJson);
            state.setScanStateJson(scanStateJson);
            state.setPausedAt(LocalDateTime.now());
            state.setUpdatedAt(LocalDateTime.now());

            repository.save(state);
            log.info("暂停状态已持久化: taskId={}, processedCount={}, transferredBytes={}",
                    taskId, processedCount, transferredBytes);
        } catch (Exception e) {
            log.error("持久化暂停状态失败: taskId={}", taskId, e);
        }
    }

    @Transactional(readOnly = true)
    public SyncTaskPauseState loadPauseState(Long taskId) {
        return repository.findById(taskId).orElse(null);
    }

    @Transactional
    public void clearPauseState(Long taskId) {
        try {
            repository.deleteById(taskId);
            log.info("暂停状态已清理: taskId={}", taskId);
        } catch (Exception e) {
            log.warn("清理暂停状态失败: taskId={}", taskId);
        }
    }

    /**
     * 将对象序列化为 JSON 字符串
     */
    public String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            log.error("JSON 序列化失败", e);
            return null;
        }
    }

    /**
     * 将 JSON 字符串反序列化为对象
     */
    public <T> T fromJson(String json, Class<T> clazz) {
        try {
            return objectMapper.readValue(json, clazz);
        } catch (Exception e) {
            log.error("JSON 反序列化失败", e);
            return null;
        }
    }

    /**
     * 将 JSON 字符串反序列化为带泛型的对象
     */
    public <T> T fromJson(String json, TypeReference<T> typeRef) {
        try {
            return objectMapper.readValue(json, typeRef);
        } catch (Exception e) {
            log.error("JSON 反序列化失败", e);
            return null;
        }
    }
}
