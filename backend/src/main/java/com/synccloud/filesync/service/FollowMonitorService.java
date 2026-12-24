package com.synccloud.filesync.service;

import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.dto.UaaWorkerCatalog;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.FollowCheckLog;
import com.synccloud.filesync.entity.FollowGlobalConfig;
import com.synccloud.filesync.entity.FollowSubscription;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.repository.FollowCheckLogRepository;
import com.synccloud.filesync.repository.FollowSubscriptionRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 追更检查与静默入库（F5.2～F5.5）。
 *
 * <p>判定依据（方案 5）：目录 {@code menus[].id} 列表做 sha256 得到 catalog_hash；
 * 与上次相同直接判「无更新」；不同则只对本地不存在的章节建增量任务。
 * **首次标记不抓历史全量**：只记录基线，从下一次检查开始增量。
 * 全程静默：不站内提示、不发通知，只写 follow_check_log 与任务日志。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FollowMonitorService {

    private final FollowSubscriptionRepository subscriptionRepository;
    private final FollowCheckLogRepository checkLogRepository;
    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final CrawlerTaskRepository taskRepository;
    private final CrawlerTaskService taskService;
    private final FollowConfigService configService;
    private final FollowSubscriptionService subscriptionService;
    private final FollowBarrier barrier;
    private final UaaReadWorkerClient workerClient;

    /** 调度入口：按全局 / 单本周期检查到点的订阅。 */
    public void tick() {
        FollowGlobalConfig config = configService.load();
        barrier.forceOpenIfExpired();
        List<FollowSubscription> due = new ArrayList<>();
        for (FollowSubscription subscription : subscriptionRepository.findByEnabledTrueAndPausedFalseOrderByIdAsc()) {
            if (isDue(subscription, config)) {
                due.add(subscription);
            }
        }
        if (due.isEmpty()) {
            return;
        }
        String batchId = "follow-" + System.currentTimeMillis();
        barrier.begin(batchId, due.size(), config.getBatchMaxDurationMinutes());
        int checked = 0;
        int failed = 0;
        for (FollowSubscription subscription : due) {
            try {
                check(subscription, batchId, config);
                checked++;
            } catch (Exception e) {
                failed++;
                log.warn("追更检查失败 subscriptionId={}: {}", subscription.getId(), e.getMessage());
                subscriptionService.touchChecked(subscription, null, null, false, e.getMessage());
                writeLog(subscription.getId(), batchId, null, 0, 0, FollowCheckLog.STATUS_FAILED,
                        e.getMessage(), null);
            }
        }
        barrier.open(batchId);
        log.info("追更批次完成 batchId={} 检查={} 失败={}", batchId, checked, failed);
    }

    /** 单个作品检查：拉目录 → 比 catalog_hash → 有新增才建增量任务。 */
    public Map<String, Object> check(FollowSubscription subscription, String batchId, FollowGlobalConfig config) {
        NovelArticle article = articleRepository.findById(subscription.getArticleId())
                .orElseThrow(() -> new IllegalStateException("作品不存在: " + subscription.getArticleId()));
        LocalDateTime startedAt = LocalDateTime.now();
        UaaWorkerCatalog catalog;
        if (FollowSubscription.CONTENT_COMIC.equalsIgnoreCase(subscription.getContentType())) {
            Map<String, Object> raw = workerClient.comicCatalog(article.getSourceId(), null);
            catalog = toCatalog(raw);
        } else {
            catalog = workerClient.catalog(article.getSourceId(), null);
        }
        List<UaaWorkerCatalog.Chapter> chapters = catalog.getChapters() == null ? List.of() : catalog.getChapters();
        String hash = hashOf(chapters);
        String lastCursor = chapters.isEmpty() ? null : chapters.get(chapters.size() - 1).getChapterId();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("subscriptionId", subscription.getId());
        result.put("catalogHash", hash);
        result.put("chapterCount", chapters.size());

        if (subscription.getLastCatalogHash() == null) {
            // 首次标记：只记基线，不抓历史全量
            subscriptionService.touchChecked(subscription, hash, lastCursor, false, null);
            writeLog(subscription.getId(), batchId, hash, 0, 0, FollowCheckLog.STATUS_SKIPPED,
                    "首次检查仅建立基线", null);
            result.put("baseline", true);
            result.put("newItems", 0);
            return result;
        }
        // 有目录但正文为空（手动同步目录 / 按需阅读只拉目录留下的壳）：即使目录没变化也要补齐
        List<NovelChapter> missingChapters = chapterRepository.findMissingContentByArticleId(article.getId());
        result.put("missingChapters", missingChapters.size());

        if (hash.equals(subscription.getLastCatalogHash()) && missingChapters.isEmpty()) {
            subscriptionService.touchChecked(subscription, hash, lastCursor, false, null);
            writeLog(subscription.getId(), batchId, hash, 0, 0, FollowCheckLog.STATUS_NO_UPDATE, null, null);
            result.put("newItems", 0);
            return result;
        }

        // 差集：只抓本地不存在的章节（已入库章节靠唯一约束天然幂等）
        Set<String> localSourceIds = new LinkedHashSet<>();
        for (var chapter : chapterRepository.findByArticleIdOrderByChapterNoAsc(article.getId())) {
            if (chapter.getSourceId() != null) {
                localSourceIds.add(chapter.getSourceId());
            }
        }
        List<UaaWorkerCatalog.Chapter> newItems = new ArrayList<>();
        for (UaaWorkerCatalog.Chapter chapter : chapters) {
            if (chapter.getChapterId() != null && !localSourceIds.contains(chapter.getChapterId())) {
                newItems.add(chapter);
            }
        }
        result.put("newItems", newItems.size());

        if (newItems.isEmpty() && missingChapters.isEmpty()) {
            subscriptionService.touchChecked(subscription, hash, lastCursor, false, null);
            writeLog(subscription.getId(), batchId, hash, 0, 0, FollowCheckLog.STATUS_NO_UPDATE, null, null);
            return result;
        }

        // 同一本书已有未处理完的任务（进行中 / 暂停 / 失败待重试）时不再重复建：
        // 补齐可能跑十几分钟，每个 tick 都建一次会重复下载正文、重复消耗账号额度。
        // 成功任务会被自动删除，所以这里只可能是「在跑」或「等人工处理」的任务。
        long active = taskRepository.countByTaskSourceAndStatusInAndRequestJsonContaining(
                "FOLLOW",
                List.of(CrawlerTask.Status.PENDING, CrawlerTask.Status.RUNNING,
                        CrawlerTask.Status.PAUSED, CrawlerTask.Status.FAILED),
                "\"recrawlArticleId\":" + article.getId());
        if (active > 0) {
            subscriptionService.touchChecked(subscription, hash, lastCursor, false, null);
            writeLog(subscription.getId(), batchId, hash, 0, 0, FollowCheckLog.STATUS_SKIPPED,
                    "已有追更任务待完成（进行中/暂停/失败待重试），本次跳过", null);
            result.put("skipped", "activeTask");
            return result;
        }

        CrawlerTask task = enqueueIncrement(article, subscription, newItems, missingChapters);
        subscriptionService.touchChecked(subscription, hash, lastCursor, true, null);
        String reason = missingChapters.isEmpty() ? null
                : "补齐缺失正文 " + missingChapters.size() + " 章";
        writeLog(subscription.getId(), batchId, hash, newItems.size(), 0, FollowCheckLog.STATUS_SUCCESS,
                reason, null);
        result.put("taskId", task.getId());
        return result;
    }

    /** 建增量/补齐任务：UAA App API 通道，不注入任何浏览器 Profile 参数（R5.6）。 */
    private CrawlerTask enqueueIncrement(NovelArticle article, FollowSubscription subscription,
                                         List<UaaWorkerCatalog.Chapter> newItems,
                                         List<NovelChapter> missingChapters) {
        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode(article.getSiteCode());
        request.setTaskType(CrawlerTask.TaskType.CRAWL_DETAIL);
        request.setStartUrl(article.getSourceUrl());
        request.setMaxPages(1);
        request.setContentType(subscription.getContentType());
        request.setTaskSource("FOLLOW");
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("uaaApiOnly", true);
        options.put("followIncrement", true);
        options.put("recrawlArticleId", article.getId());
        options.put("recrawlArticleSourceId", article.getSourceId());
        options.put("recrawlFromSourceId", subscription.getLastCursorSourceId());
        options.put("forceRefreshExisting", false);
        options.put("saveImages", true);
        options.put("newChapterCount", newItems.size());
        // 目录里已有、但正文为空的章节：任务里显式记录，worker 抓详情时会把它们一并补齐
        options.put("repairMissingChapters", missingChapters.size());
        // 漫画追更：把差集话 ID + 缺失正文的话 ID 一起下发成白名单，
        // worker 只抓这些话——否则整本重抓会把已入库的话重新下载图片并再传一次对象存储。
        if (FollowSubscription.CONTENT_COMIC.equalsIgnoreCase(subscription.getContentType())) {
            List<String> comicChapterIds = new ArrayList<>();
            for (UaaWorkerCatalog.Chapter item : newItems) {
                if (item.getChapterId() != null && !item.getChapterId().isBlank()) {
                    comicChapterIds.add(item.getChapterId());
                }
            }
            for (NovelChapter chapter : missingChapters) {
                if (chapter.getSourceId() != null && !chapter.getSourceId().isBlank()
                        && !comicChapterIds.contains(chapter.getSourceId())) {
                    comicChapterIds.add(chapter.getSourceId());
                }
            }
            options.put("comicChapterIds", comicChapterIds);
        } else if (!missingChapters.isEmpty()) {
            // 小说补齐：worker 详情抓取会按目录重拉这些章节，正文为空才写回（后端 upsert 幂等）
            options.put("forceRefreshExisting", true);
        }
        request.setOptions(options);
        return taskService.createTask(request);
    }

    private void writeLog(Long subscriptionId, String batchId, String hash, int newItems, int saved,
                          String status, String failure, String doneSourceIds) {
        try {
            checkLogRepository.save(FollowCheckLog.builder()
                    .subscriptionId(subscriptionId)
                    .batchId(batchId)
                    .catalogHash(hash)
                    .newItemCount(newItems)
                    .savedCount(saved)
                    .status(status)
                    .failureReason(failure == null ? null : truncate(failure, 1000))
                    .doneSourceIds(doneSourceIds)
                    .checkStartedAt(LocalDateTime.now())
                    .checkFinishedAt(LocalDateTime.now())
                    .build());
        } catch (Exception e) {
            log.warn("写追更检查日志失败: {}", e.getMessage());
        }
    }

    private boolean isDue(FollowSubscription subscription, FollowGlobalConfig config) {
        if (subscription.getLastCheckedAt() == null) {
            return true;
        }
        try {
            CronExpression expression = configService.cronFor(subscription.getCronOverride());
            ZonedDateTime next = expression.next(
                    subscription.getLastCheckedAt().atZone(ZoneId.of("Asia/Shanghai")));
            return next == null || !next.toLocalDateTime().isAfter(LocalDateTime.now());
        } catch (Exception e) {
            log.warn("追更周期解析失败 subscriptionId={}: {}", subscription.getId(), e.getMessage());
            return false;
        }
    }

    private static String hashOf(List<UaaWorkerCatalog.Chapter> chapters) {
        StringBuilder builder = new StringBuilder();
        for (UaaWorkerCatalog.Chapter chapter : chapters) {
            if (chapter.getChapterId() != null) {
                builder.append(chapter.getChapterId()).append('|');
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(builder.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            return String.valueOf(builder.toString().hashCode());
        }
    }

    @SuppressWarnings("unchecked")
    private UaaWorkerCatalog toCatalog(Map<String, Object> raw) {
        UaaWorkerCatalog catalog = new UaaWorkerCatalog();
        catalog.setNovelId(str(raw.get("comicId")));
        catalog.setTitle(str(raw.get("title")));
        catalog.setAuthor(str(raw.get("author")));
        List<UaaWorkerCatalog.Chapter> chapters = new ArrayList<>();
        Object list = raw.get("chapters");
        if (list instanceof List<?> items) {
            for (Object item : items) {
                if (item instanceof Map<?, ?> map) {
                    UaaWorkerCatalog.Chapter chapter = new UaaWorkerCatalog.Chapter();
                    chapter.setChapterId(str(((Map<String, Object>) map).get("chapterId")));
                    chapter.setTitle(str(((Map<String, Object>) map).get("title")));
                    Object no = ((Map<String, Object>) map).get("chapterNo");
                    chapter.setChapterNo(no instanceof Number n ? n.intValue() : null);
                    chapters.add(chapter);
                }
            }
        }
        catalog.setChapters(chapters);
        return catalog;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
