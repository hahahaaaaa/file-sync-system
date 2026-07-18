package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 向 Redis Stream 投递 Reader 同步事件。
 * 当 Redis 不可用时不会抛出异常，只是记录日志。
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "crawler.redis.enabled", havingValue = "true", matchIfMissing = false)
public class ReaderEventPublisher {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Value("${reader.sync.stream:reader:sync:events}")
    private String streamKey;

    public ReaderEventPublisher(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public void publishArticleSaved(Long articleId, String siteCode, String sourceId,
                                     boolean isNew, List<Long> changedChapterIds) {
        try {
            Map<String, String> fields = buildFields(
                    articleId, siteCode, sourceId,
                    isNew ? "ARTICLE_CREATED" : "ARTICLE_UPDATED",
                    changedChapterIds);
            redisTemplate.opsForStream().add(streamKey, fields);
            log.info("Published reader sync event: articleId={}, changeType={}", articleId, fields.get("changeType"));
        } catch (Exception e) {
            log.warn("Failed to publish reader sync event: articleId={}, error={}", articleId, e.getMessage());
        }
    }

    public void publishChapterSaved(Long articleId, String siteCode, String sourceId,
                                     Long chapterId) {
        try {
            Map<String, String> fields = buildFields(
                    articleId, siteCode, sourceId,
                    "CHAPTER_CREATED",
                    chapterId != null ? List.of(chapterId) : List.of());
            redisTemplate.opsForStream().add(streamKey, fields);
            log.info("Published reader sync event: articleId={}, chapterId={}", articleId, chapterId);
        } catch (Exception e) {
            log.warn("Failed to publish reader sync event: articleId={}, error={}", articleId, e.getMessage());
        }
    }

    public void publishSyncRequest(Long articleId, String triggerType) {
        try {
            Map<String, String> fields = new HashMap<>();
            fields.put("eventId", UUID.randomUUID().toString());
            fields.put("articleId", String.valueOf(articleId));
            fields.put("changeType", "MANUAL_SYNC");
            fields.put("triggerType", triggerType);
            fields.put("createdAt", Instant.now().toString());
            redisTemplate.opsForStream().add(streamKey, fields);
            log.info("Published manual sync event: articleId={}, triggerType={}", articleId, triggerType);
        } catch (Exception e) {
            log.warn("Failed to publish manual sync event: articleId={}, error={}", articleId, e.getMessage());
        }
    }

    private Map<String, String> buildFields(Long articleId, String siteCode, String sourceId,
                                             String changeType, List<Long> changedChapterIds) {
        Map<String, String> fields = new HashMap<>();
        fields.put("eventId", UUID.randomUUID().toString());
        fields.put("articleId", String.valueOf(articleId));
        fields.put("siteCode", siteCode != null ? siteCode : "");
        fields.put("sourceId", sourceId != null ? sourceId : "");
        fields.put("changeType", changeType);
        fields.put("changedChapterIds", changedChapterIds != null && !changedChapterIds.isEmpty()
                ? serializeList(changedChapterIds) : "");
        fields.put("createdAt", Instant.now().toString());
        return fields;
    }

    private String serializeList(List<Long> ids) {
        try {
            return objectMapper.writeValueAsString(ids);
        } catch (Exception e) {
            return "";
        }
    }
}
