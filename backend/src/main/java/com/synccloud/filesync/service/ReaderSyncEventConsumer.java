package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.ReaderConnectionConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * 消费小说保存后投递的 Reader 同步事件。
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "crawler.redis.enabled", havingValue = "true", matchIfMissing = false)
public class ReaderSyncEventConsumer {

    private static final String ARTICLE_CREATED = "ARTICLE_CREATED";
    private static final String ARTICLE_UPDATED = "ARTICLE_UPDATED";
    private static final String CHAPTER_CREATED = "CHAPTER_CREATED";
    private static final String CHAPTER_UPDATED = "CHAPTER_UPDATED";
    private static final String MANUAL_SYNC = "MANUAL_SYNC";

    private final StringRedisTemplate redisTemplate;
    private final ReaderConfigService configService;
    private final ReaderSyncService syncService;
    private final Executor readerSyncExecutor;

    @Value("${reader.sync.stream:reader:sync:events}")
    private String streamKey;

    @Value("${reader.sync.consumer-group:file-sync-backend}")
    private String consumerGroup;

    @Value("${reader.sync.consumer-name:}")
    private String configuredConsumerName;

    @Value("${reader.sync.poll-count:20}")
    private int pollCount;

    @Value("${reader.sync.block-ms:1000}")
    private long blockMs;

    private final String instanceId = UUID.randomUUID().toString();
    private volatile boolean groupReady;

    public ReaderSyncEventConsumer(StringRedisTemplate redisTemplate,
                                   ReaderConfigService configService,
                                   ReaderSyncService syncService,
                                   @Qualifier("readerSyncExecutor") Executor readerSyncExecutor) {
        this.redisTemplate = redisTemplate;
        this.configService = configService;
        this.syncService = syncService;
        this.readerSyncExecutor = readerSyncExecutor;
    }

    @Scheduled(
            fixedDelayString = "${reader.sync.poll-delay-ms:3000}",
            initialDelayString = "${reader.sync.initial-delay-ms:10000}")
    public void pollEvents() {
        if (!configService.isEnabled()) {
            groupReady = false;
            return;
        }
        if (!ensureGroup()) {
            return;
        }
        try {
            List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream().read(
                    Consumer.from(consumerGroup, consumerName()),
                    StreamReadOptions.empty()
                            .count(Math.max(1, pollCount))
                            .block(Duration.ofMillis(Math.max(0, blockMs))),
                    StreamOffset.create(streamKey, ReadOffset.lastConsumed())
            );
            if (records == null || records.isEmpty()) {
                return;
            }
            for (MapRecord<String, Object, Object> record : records) {
                handleRecord(record);
                redisTemplate.opsForStream().acknowledge(streamKey, consumerGroup, record.getId());
            }
        } catch (Exception e) {
            log.warn("消费 Reader 同步事件失败: stream={}, error={}", streamKey, e.getMessage());
        }
    }

    private boolean ensureGroup() {
        if (groupReady) {
            return true;
        }
        try {
            if (!Boolean.TRUE.equals(redisTemplate.hasKey(streamKey))) {
                return false;
            }
            redisTemplate.opsForStream().createGroup(streamKey, ReadOffset.from("0-0"), consumerGroup);
            groupReady = true;
            log.info("已创建 Reader 同步事件消费组: stream={}, group={}", streamKey, consumerGroup);
            return true;
        } catch (DataAccessException e) {
            if (e.getMessage() != null && e.getMessage().contains("BUSYGROUP")) {
                groupReady = true;
                return true;
            }
            log.warn("创建 Reader 同步事件消费组失败: stream={}, group={}, error={}",
                    streamKey, consumerGroup, e.getMessage());
            return false;
        }
    }

    private void handleRecord(MapRecord<String, Object, Object> record) {
        Map<Object, Object> values = record.getValue();
        Long articleId = parseLong(values.get("articleId"));
        String changeType = stringValue(values.get("changeType"));
        String triggerType = triggerType(changeType, stringValue(values.get("triggerType")));
        if (articleId == null) {
            log.warn("Reader 同步事件缺少 articleId: eventId={}", values.get("eventId"));
            return;
        }
        if (!shouldSync(changeType)) {
            log.debug("Reader 自动推送策略跳过事件: articleId={}, changeType={}", articleId, changeType);
            return;
        }
        readerSyncExecutor.execute(() -> syncService.syncArticle(articleId, triggerType));
    }

    boolean shouldSync(String changeType) {
        Optional<ReaderConnectionConfig> configOpt = configService.getConfig();
        if (configOpt.isEmpty() || !configOpt.get().isEnabled()) {
            return false;
        }
        ReaderConnectionConfig config = configOpt.get();
        if (MANUAL_SYNC.equals(changeType)) {
            return true;
        }
        if (ARTICLE_CREATED.equals(changeType)) {
            return config.isAutoPushNewNovel();
        }
        if (ARTICLE_UPDATED.equals(changeType)
                || CHAPTER_CREATED.equals(changeType)
                || CHAPTER_UPDATED.equals(changeType)) {
            return config.isAutoPushChapterUpdate();
        }
        return false;
    }

    private String triggerType(String changeType, String explicitTriggerType) {
        if (explicitTriggerType != null && !explicitTriggerType.isBlank()) {
            return explicitTriggerType;
        }
        return MANUAL_SYNC.equals(changeType) ? "MANUAL_PUSH" : "AUTO_PUSH";
    }

    private String consumerName() {
        if (configuredConsumerName != null && !configuredConsumerName.isBlank()) {
            return configuredConsumerName;
        }
        return "backend-" + instanceId;
    }

    private Long parseLong(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String stringValue(Object value) {
        return value == null ? null : value.toString();
    }
}
