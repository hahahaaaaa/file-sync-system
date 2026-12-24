package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.NovelCrawlHistory;
import com.synccloud.filesync.repository.NovelCrawlHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class NovelCrawlHistoryService {

    private final NovelCrawlHistoryRepository repository;

    @Transactional
    public void record(NovelCrawlHistory history) {
        repository.save(history);
    }

    /**
     * 记录一次阅读（阅读器打开/翻章）。同一本书 10 分钟内只留一条，
     * 避免进度每 5 秒保存一次就把历史记录刷满。
     */
    @Transactional
    public void recordReading(Long articleId, Long chapterId, String chapterTitle, Integer chapterNo,
                              String articleTitle, String siteCode, String sourceUrl) {
        if (articleId == null) {
            return;
        }
        if (repository.existsBySourceAndArticleIdAndOperationTimeAfter(
                SOURCE_NOVEL_READ, articleId, LocalDateTime.now().minusMinutes(READ_THROTTLE_MINUTES))) {
            return;
        }
        repository.save(NovelCrawlHistory.builder()
                .source(SOURCE_NOVEL_READ)
                .operationType("READ_CHAPTER")
                .status("SUCCESS")
                .articleId(articleId)
                .chapterId(chapterId)
                .siteCode(siteCode)
                .sourceUrl(sourceUrl)
                .title(articleTitle)
                .chapterTitle(chapterTitle)
                .chapterNo(chapterNo)
                .build());
    }

    public static final String SOURCE_NOVEL_READ = "NOVEL_READ";
    private static final long READ_THROTTLE_MINUTES = 10;

    public Page<NovelCrawlHistory> search(String source, Long taskId,
                                           String operationType, String status,
                                           Pageable pageable) {
        if (source == null || source.isBlank()) {
            source = "NOVEL_CRAWL";
        }
        return repository.findBySourceAndTaskIdAndOperationTypeAndStatus(
                source, taskId,
                operationType == null || operationType.isBlank() ? null : operationType,
                status == null || status.isBlank() ? null : status,
                pageable);
    }

    @Transactional
    public void cleanupBefore(LocalDateTime before) {
        repository.deleteByOperationTimeBefore(before);
    }
}
