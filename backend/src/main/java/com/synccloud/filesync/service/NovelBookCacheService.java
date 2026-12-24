package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.reader.service.ReaderEngineOnlineReadService;
import com.synccloud.filesync.reader.service.ReaderChapterDispatchService;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.dto.NovelChapterStateDTO;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class NovelBookCacheService {
    private final NovelArticleRepository articles;
    private final CrawlerTaskRepository tasks;
    private final CrawlerTaskService taskService;
    private final ReaderEngineOnlineReadService engine;
    private final CrawlerQueueService queue;
    private final NovelChapterRepository chapters;
    private final ReaderChapterDispatchService dispatch;

    public record Status(Long taskId, String state, String message) {}

    private CrawlerTask latest(Long id) {
        return tasks.findFirstBySiteCodeAndRequestJsonContainingOrderByIdDesc("rule", "\"cacheBookId\":\"" + id + "\"")
                .orElse(null);
    }

    private boolean active(CrawlerTask task) {
        return task != null && switch (task.getStatus()) {
            case PENDING, RUNNING, PAUSED -> true;
            default -> false;
        };
    }

    private Status describe(CrawlerTask task) {
        if (task == null) return null;
        String message = switch (task.getStatus()) {
            case PENDING -> "等待 Reader 缓存";
            case RUNNING -> "正在缓存";
            case PAUSED -> "已暂停，可在采集任务中恢复";
            case CANCELLED -> "已停止，已缓存章节保留";
            case FAILED -> "缓存失败，请查看采集任务日志";
            case SUCCESS -> "任务已结束";
        };
        return new Status(task.getId(), task.getStatus().name(), message);
    }

    public Status status(Long id) {
        return describe(latest(id));
    }

    // Redis 只携带书库 ID。书源规则、会话和正文始终留在 Reader 后端。
    @Transactional
    public Status start(Long id) {
        var article = articles.lockArticle(id).orElseThrow(() -> new BusinessException("小说不存在"));
        if (!"rule".equalsIgnoreCase(article.getSiteCode()) || !engine.supports(article)) {
            throw new BusinessException("请选择已启用书源的 Reader 小说");
        }
        CrawlerTask existing = latest(id);
        if (active(existing)) return describe(existing);
        if (!queue.isEnabled()) throw new BusinessException("采集队列未启用，无法提交整本缓存");
        var request = new CrawlerTaskCreateRequest();
        request.setSiteCode("rule");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_DETAIL);
        request.setTaskSource("READER_CACHE");
        request.setContentType("novel");
        request.setStartUrl("reader://book/" + id);
        request.setMaxPages(1);
        request.setFilters(Map.of());
        request.setOptions(Map.of("cacheBookId", id.toString()));
        return describe(taskService.createTask(request));
    }

    public record Batch(Long articleId, String queueToken) {}
    public record Plan(int total, List<Long> pending) {}

    private NovelArticle requireRunning(Long taskId, Batch batch) {
        CrawlerTask task = tasks.findById(taskId).orElseThrow(() -> new BusinessException("缓存任务不存在"));
        if (!"READER_CACHE".equals(task.getTaskSource()) || !"rule".equals(task.getSiteCode())
                || task.getStatus() != CrawlerTask.Status.RUNNING
                || batch.queueToken() == null || !batch.queueToken().equals(task.getQueueToken())
                || batch.articleId() == null || !task.getRequestJson().contains("\"cacheBookId\":\"" + batch.articleId() + "\"")) {
            throw new BusinessException("缓存任务已停止或已变更");
        }
        var article = articles.findById(batch.articleId()).orElseThrow(() -> new BusinessException("小说不存在"));
        if (!engine.supports(article)) throw new BusinessException("Reader 书源已不可用");
        return article;
    }

    public Plan plan(Long taskId, Batch batch) {
        requireRunning(taskId, batch);
        var states = chapters.findStatesByArticleId(batch.articleId());
        return new Plan(states.size(), states.stream()
                .filter(row -> "PENDING".equalsIgnoreCase(row.getContentState()))
                .map(NovelChapterStateDTO::getId).toList());
    }

    public void cacheChapter(Long taskId, Batch batch, Long chapterId) {
        var article = requireRunning(taskId, batch);
        var chapter = chapters.findById(chapterId)
                .filter(c -> Objects.equals(batch.articleId(), c.getArticleId()) && c.getMergedIntoId() == null)
                .orElseThrow(() -> new BusinessException("章节不属于当前小说"));
        if (!"PENDING".equalsIgnoreCase(chapter.getContentState())) return;
        var result = dispatch.fillChapter(article, chapter);
        if (!"READY".equalsIgnoreCase(result.getContentState())) {
            throw new BusinessException("章节未成功缓存");
        }
    }

    @Transactional
    public Status stop(Long id) {
        CrawlerTask task = latest(id);
        return describe(active(task) ? taskService.cancel(task.getId()) : task);
    }
}
