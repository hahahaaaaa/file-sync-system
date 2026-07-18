package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.ReaderSyncHistory;
import com.synccloud.filesync.repository.ReaderSyncHistoryRepository;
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
public class ReaderSyncHistoryService {

    private final ReaderSyncHistoryRepository repository;

    @Transactional
    public void record(ReaderSyncHistory history) {
        repository.save(history);
    }

    public Page<ReaderSyncHistory> search(String source, String operationType,
                                           String status, Pageable pageable) {
        if (source == null || source.isBlank()) {
            source = "READER_SYNC";
        }
        return repository.findBySourceAndOperationTypeAndStatus(
                source,
                operationType == null || operationType.isBlank() ? null : operationType,
                status == null || status.isBlank() ? null : status,
                pageable);
    }

    @Transactional
    public void cleanupBefore(LocalDateTime before) {
        repository.deleteByOperationTimeBefore(before);
    }
}
