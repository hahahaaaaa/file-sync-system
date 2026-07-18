package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.ReaderSyncHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface ReaderSyncHistoryRepository extends JpaRepository<ReaderSyncHistory, Long> {

    Page<ReaderSyncHistory> findBySourceAndOperationTypeAndStatus(
            String source, String operationType, String status, Pageable pageable);

    Page<ReaderSyncHistory> findBySource(String source, Pageable pageable);

    void deleteByOperationTimeBefore(LocalDateTime before);
}
