package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.CrawlerTask;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerQueueService {
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ObjectMapper crawlerObjectMapper;

    @Value("${crawler.redis.enabled:false}")
    private boolean redisEnabled;

    @Value("${crawler.redis.task-stream:crawler:tasks}")
    private String taskStream;

    /** 追更任务独立 Stream：worker 先 drain 它，再消费普通任务（D20 串行屏障）。 */
    @Value("${crawler.redis.follow-task-stream:crawler:tasks:follow}")
    private String followTaskStream;

    @Value("${crawler.redis.checkpoint-prefix:crawler:task}")
    private String checkpointPrefix;

    public boolean isEnabled() {
        return redisEnabled && redisTemplateProvider.getIfAvailable() != null;
    }

    public void enqueue(CrawlerTask task) {
        enqueue(task, false);
    }

    public void enqueue(CrawlerTask task, boolean quotaResume) {
        if (!isEnabled()) {
            log.info("crawler.redis.enabled=false，跳过Redis Stream投递: taskId={}", task.getId());
            return;
        }
        Map<String, String> message = new LinkedHashMap<>();
        message.put("taskId", String.valueOf(task.getId()));
        if (quotaResume) {
            message.put("quotaResume", "true");
        }
        message.put("site", task.getSiteCode());
        message.put("adapter", adapterOf(task));
        message.put("taskType", task.getTaskType().name().toLowerCase());
        message.put("queueToken", task.getQueueToken() == null ? "" : task.getQueueToken());
        message.put("requestJson", task.getRequestJson() == null ? "{}" : task.getRequestJson());
        message.put("taskSource", task.getTaskSource() == null ? "" : task.getTaskSource());
        message.put("contentType", task.getContentType() == null ? "novel" : task.getContentType());

        // 追更任务走独立高优 Stream：worker 侧先 drain 追更队列，再消费普通队列（D20）
        String stream = "FOLLOW".equalsIgnoreCase(task.getTaskSource()) ? followTaskStream : taskStream;
        MapRecord<String, String, String> record = StreamRecords.string(message).withStreamKey(stream);
        redisTemplateProvider.getObject().opsForStream().add(record);
        log.info("已投递爬虫任务到Redis Stream: stream={}, taskId={}, taskSource={}",
                stream, task.getId(), task.getTaskSource());
    }

    public void deleteCheckpoint(Long taskId) {
        if (!isEnabled() || taskId == null) {
            return;
        }
        String key = checkpointPrefix + ":" + taskId + ":checkpoint";
        redisTemplateProvider.getObject().delete(key);
        log.info("已删除爬虫任务Redis checkpoint: key={}", key);
    }

    /**
     * 释放任务锁（`crawler:task:{id}:lock`）。
     *
     * <p>worker 被杀 / 容器重建时锁不会主动释放，要等 TTL（默认 5 分钟）。这期间重新入队
     * 的任务会一直 `task lock held, leave message pending`，表现为「任务卡住不动」。
     * 取消、重试、重新入队时由后端主动删除，下一次消费就能立刻拿到锁。</p>
     */
    public void releaseTaskLock(Long taskId) {
        if (!isEnabled() || taskId == null) {
            return;
        }
        String key = checkpointPrefix + ":" + taskId + ":lock";
        redisTemplateProvider.getObject().delete(key);
        log.info("已释放爬虫任务Redis锁: key={}", key);
    }

    public String toJson(Object value) {
        try {
            return crawlerObjectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("JSON序列化失败: " + e.getMessage(), e);
        }
    }

    private String adapterOf(CrawlerTask task) {
        if (task.getRequestJson() == null || task.getRequestJson().isBlank()) {
            return "";
        }
        try {
            return crawlerObjectMapper.readTree(task.getRequestJson()).path("adapter").asText("");
        } catch (Exception e) {
            return "";
        }
    }
}
