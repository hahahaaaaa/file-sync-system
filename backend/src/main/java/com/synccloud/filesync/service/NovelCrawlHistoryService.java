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
