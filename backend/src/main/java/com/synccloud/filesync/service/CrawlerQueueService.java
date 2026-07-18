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

    @Value("${crawler.redis.checkpoint-prefix:crawler:task}")
    private String checkpointPrefix;

    public boolean isEnabled() {
        return redisEnabled && redisTemplateProvider.getIfAvailable() != null;
    }

    public void enqueue(CrawlerTask task) {
        if (!isEnabled()) {
            log.info("crawler.redis.enabled=false，跳过Redis Stream投递: taskId={}", task.getId());
            return;
        }
        Map<String, String> message = new LinkedHashMap<>();
        message.put("taskId", String.valueOf(task.getId()));
        message.put("site", task.getSiteCode());
        message.put("taskType", task.getTaskType().name().toLowerCase());
        message.put("queueToken", task.getQueueToken() == null ? "" : task.getQueueToken());
        message.put("requestJson", task.getRequestJson() == null ? "{}" : task.getRequestJson());

        MapRecord<String, String, String> record = StreamRecords.string(message).withStreamKey(taskStream);
        redisTemplateProvider.getObject().opsForStream().add(record);
        log.info("已投递爬虫任务到Redis Stream: stream={}, taskId={}", taskStream, task.getId());
    }

    public void deleteCheckpoint(Long taskId) {
        if (!isEnabled() || taskId == null) {
            return;
        }
        String key = checkpointPrefix + ":" + taskId + ":checkpoint";
        redisTemplateProvider.getObject().delete(key);
        log.info("已删除爬虫任务Redis checkpoint: key={}", key);
    }

    public String toJson(Object value) {
        try {
            return crawlerObjectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("JSON序列化失败: " + e.getMessage(), e);
        }
    }
}
