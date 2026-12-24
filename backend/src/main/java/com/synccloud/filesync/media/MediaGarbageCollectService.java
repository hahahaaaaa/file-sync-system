package com.synccloud.filesync.media;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** 事务提交后按候选 key 清理，历史孤儿通过 collect 单独预览和回收。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaGarbageCollectService {

    private static final int SAMPLE_LIMIT = 20;

    private final MediaObjectStorage storage;
    private final NamedParameterJdbcTemplate sql;
    private final ObjectMapper mapper;
    private final MediaStorageProperties properties;

    public void deletingChapters(Long articleId, Set<Long> ids) {
        if (ids.isEmpty() || !storage.enabled()) return;
        Set<String> keys = new HashSet<>();
        sql.query("""
                SELECT image_object_keys FROM novel_chapter WHERE article_id=:book AND id IN (:ids)
                UNION ALL
                SELECT image_object_keys FROM novel_content_segment WHERE article_id=:book AND chapter_id IN (:ids)
                """, Map.of("book", articleId, "ids", ids),
                (RowCallbackHandler) row -> visitImages(row.getString(1), keys::add));
        schedule(keys);
    }

    public void deletingArticle(Long articleId, String cover) {
        if (!storage.enabled()) return;
        Set<String> keys = new HashSet<>();
        if (cover != null && !cover.isBlank()) keys.add(cover);
        sql.query("""
                SELECT image_object_keys FROM novel_chapter WHERE article_id=:book
                UNION ALL
                SELECT image_object_keys FROM novel_content_segment WHERE article_id=:book
                """, Map.of("book", articleId),
                (RowCallbackHandler) row -> visitImages(row.getString(1), keys::add));
        schedule(keys);
    }

    private String mediaPrefix() {
        String prefix = properties.getPrefix();
        return prefix == null || prefix.isBlank() ? "media/" : prefix.replaceAll("^/+|/+$", "") + "/";
    }

    private void schedule(Set<String> keys) {
        String prefix = mediaPrefix();
        keys.removeIf(key -> !key.startsWith(prefix));
        if (keys.isEmpty()) return;
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("媒体清理必须在删除事务中登记");
        }
        // 批量删除和合并只在提交后核对一次全库引用。
        for (var sync : TransactionSynchronizationManager.getSynchronizations()) {
            if (sync instanceof PendingDeletion pending) {
                pending.keys.addAll(keys);
                return;
            }
        }
        TransactionSynchronizationManager.registerSynchronization(new PendingDeletion(keys));
    }

    private final class PendingDeletion implements TransactionSynchronization {
        private final Set<String> keys;

        PendingDeletion(Set<String> keys) {
            this.keys = keys;
        }

        @Override
        public void afterCommit() {
            try {
                visitReferences(keys::remove);
            } catch (RuntimeException ex) {
                log.warn("媒体引用核对失败，跳过本次清理，可稍后执行孤儿回收", ex);
                return;
            }
            for (String key : keys) {
                try {
                    storage.delete(key);
                } catch (RuntimeException ex) {
                    log.warn("删除媒体对象失败，留待孤儿回收 key={}", key, ex);
                }
            }
        }
    }

    /**
     * @param prefix    对象前缀，默认 media/
     * @param dryRun    true 只统计不删除
     * @param maxDelete 单次最多删除多少个（<=0 表示不限）
     */
    public Map<String, Object> collect(String prefix, boolean dryRun, int maxDelete) {
        if (!storage.enabled()) {
            throw new BusinessException("对象存储未启用（media.s3.enabled=false）");
        }
        String objectPrefix = (prefix == null || prefix.isBlank()) ? mediaPrefix() : prefix.trim();
        if (!objectPrefix.startsWith(mediaPrefix())) throw new BusinessException("只能回收媒体目录下的对象");
        List<String> objects = storage.listAll(objectPrefix);
        Set<String> referenced = new HashSet<>();
        visitReferences(referenced::add);
        List<String> orphans = new ArrayList<>();
        for (String key : objects) {
            if (key != null && key.startsWith(objectPrefix) && !referenced.contains(key)) {
                orphans.add(key);
            }
        }
        int limit = maxDelete <= 0 ? orphans.size() : Math.min(maxDelete, orphans.size());
        int deleted = 0;
        if (!dryRun) {
            for (int i = 0; i < limit; i++) {
                try {
                    storage.delete(orphans.get(i));
                    deleted++;
                } catch (Exception e) {
                    log.warn("孤儿对象删除失败 key={}: {}", orphans.get(i), e.getMessage());
                }
            }
            log.info("媒体孤儿回收完成 prefix={} 对象={} 引用={} 孤儿={} 删除={}",
                    objectPrefix, objects.size(), referenced.size(), orphans.size(), deleted);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("prefix", objectPrefix);
        result.put("dryRun", dryRun);
        result.put("objects", objects.size());
        result.put("referenced", referenced.size());
        result.put("orphans", orphans.size());
        result.put("deleted", deleted);
        result.put("sample", orphans.subList(0, Math.min(SAMPLE_LIMIT, orphans.size())));
        return result;
    }

    private void visitReferences(Consumer<String> sink) {
        sql.getJdbcTemplate().query("""
                SELECT cover_object_key, false FROM novel_article WHERE cover_object_key IS NOT NULL
                UNION ALL SELECT cover_object_key, false FROM novel_online_shelf WHERE cover_object_key IS NOT NULL
                UNION ALL SELECT image_object_keys, true FROM novel_chapter WHERE image_object_keys IS NOT NULL
                UNION ALL SELECT image_object_keys, true FROM novel_content_segment WHERE image_object_keys IS NOT NULL
                """, (RowCallbackHandler) row -> {
            String value = row.getString(1);
            if (row.getBoolean(2)) visitImages(value, sink);
            else if (!value.isBlank()) sink.accept(value);
        });
    }

    private void visitImages(String json, Consumer<String> sink) {
        if (json == null || json.isBlank()) return;
        try {
            var images = mapper.readTree(json);
            if (!images.isArray()) throw new BusinessException("图片索引格式异常，已停止清理");
            for (var image : images) {
                if (!image.isObject() || (image.hasNonNull("objectKey") && !image.get("objectKey").isTextual())) {
                    throw new BusinessException("图片索引条目异常，已停止清理");
                }
                String key = image.path("objectKey").asText("");
                if (!key.isBlank()) sink.accept(key);
            }
        } catch (JsonProcessingException ex) {
            throw new BusinessException("图片索引解析失败，已停止清理");
        }
    }
}
