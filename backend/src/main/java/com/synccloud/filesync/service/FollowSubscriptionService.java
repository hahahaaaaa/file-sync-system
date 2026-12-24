package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NovelRecrawlRequest;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.FollowCheckLog;
import com.synccloud.filesync.entity.FollowSubscription;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.FollowCheckLogRepository;
import com.synccloud.filesync.repository.FollowSubscriptionRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 追更标记管理（F5.1 / F5.7）：仅书库已入库作品可标记，单本操作，不提供批量开启。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FollowSubscriptionService {

    private final FollowSubscriptionRepository subscriptionRepository;
    private final FollowCheckLogRepository checkLogRepository;
    private final NovelArticleRepository articleRepository;
    private final NovelRecrawlService recrawlService;
    private final JdbcTemplate jdbcTemplate;

    /** 标记一部已入库作品为追更。 */
    @Transactional
    public FollowSubscription mark(Long articleId) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("作品不存在（仅已入库作品可追更）: " + articleId));
        FollowSubscription subscription = subscriptionRepository.findByArticleId(articleId)
                .orElseGet(() -> FollowSubscription.builder()
                        .articleId(articleId)
                        .contentType(normalizeContentType(article.getContentType()))
                        .build());
        subscription.setEnabled(Boolean.TRUE);
        subscription.setPaused(Boolean.FALSE);
        subscription.setRetryCount(0);
        subscription.setLastFailureReason(null);
        return subscriptionRepository.save(subscription);
    }

    @Transactional
    public void unmark(Long id) {
        FollowSubscription subscription = require(id);
        subscriptionRepository.delete(subscription);
    }

    @Transactional
    public FollowSubscription update(Long id, Boolean paused, Boolean enabled, String cronOverride) {
        FollowSubscription subscription = require(id);
        if (paused != null) {
            subscription.setPaused(paused);
        }
        if (enabled != null) {
            subscription.setEnabled(enabled);
        }
        if (cronOverride != null) {
            subscription.setCronOverride(cronOverride.isBlank() ? null : cronOverride.trim());
        }
        return subscriptionRepository.save(subscription);
    }

    /** 手动触发整本重抓（F5.6）：走 UAA App API 口径，与需求 2 一致。 */
    public CrawlerTask recrawlFull(Long id) {
        FollowSubscription subscription = require(id);
        NovelRecrawlRequest request = new NovelRecrawlRequest();
        return recrawlService.recrawlArticle(subscription.getArticleId(), request);
    }

    /** 追更管理视图：被动查看最近检查 / 最近更新 / 暂停状态 / 失败原因。 */
    public List<Map<String, Object>> list() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT s.id, s.article_id, s.content_type, s.enabled, s.paused, s.cron_override, "
                        + "s.last_checked_at, s.last_catalog_hash, s.last_updated_at, s.last_failure_reason, "
                        + "s.retry_count, a.title, a.author, a.site_code, a.source_id "
                        + "FROM follow_subscription s LEFT JOIN novel_article a ON a.id = s.article_id "
                        + "ORDER BY s.id DESC");
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("articleId", row.get("article_id"));
            item.put("contentType", row.get("content_type"));
            item.put("title", row.get("title"));
            item.put("author", row.get("author"));
            item.put("siteCode", row.get("site_code"));
            item.put("sourceId", row.get("source_id"));
            item.put("enabled", truthy(row.get("enabled")));
            item.put("paused", truthy(row.get("paused")));
            item.put("cronOverride", row.get("cron_override"));
            item.put("lastCheckedAt", row.get("last_checked_at"));
            item.put("lastUpdatedAt", row.get("last_updated_at"));
            item.put("lastCatalogHash", row.get("last_catalog_hash"));
            item.put("lastFailureReason", row.get("last_failure_reason"));
            item.put("retryCount", row.get("retry_count"));
            items.add(item);
        }
        return items;
    }

    public List<FollowCheckLog> logs(Long id) {
        return checkLogRepository.findTop20BySubscriptionIdOrderByIdDesc(id);
    }

    public FollowSubscription require(Long id) {
        return subscriptionRepository.findById(id)
                .orElseThrow(() -> new BusinessException("追更记录不存在: " + id));
    }

    public void touchChecked(FollowSubscription subscription, String catalogHash, String cursorSourceId,
                             boolean updated, String failure) {
        subscription.setLastCheckedAt(LocalDateTime.now());
        if (catalogHash != null) {
            subscription.setLastCatalogHash(catalogHash);
        }
        if (cursorSourceId != null) {
            subscription.setLastCursorSourceId(cursorSourceId);
        }
        if (updated) {
            subscription.setLastUpdatedAt(LocalDateTime.now());
        }
        subscription.setLastFailureReason(failure == null ? null : truncate(failure, 1000));
        if (failure != null) {
            subscription.setRetryCount((subscription.getRetryCount() == null ? 0 : subscription.getRetryCount()) + 1);
        } else {
            subscription.setRetryCount(0);
        }
        subscriptionRepository.save(subscription);
    }

    private static String normalizeContentType(String value) {
        return "comic".equalsIgnoreCase(value) ? FollowSubscription.CONTENT_COMIC : FollowSubscription.CONTENT_NOVEL;
    }

    private static boolean truthy(Object value) {
        if (value == null) return false;
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return n.intValue() != 0;
        return "true".equalsIgnoreCase(value.toString()) || "1".equals(value.toString());
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
