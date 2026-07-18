package com.synccloud.filesync.repository;

import com.synccloud.filesync.dto.UnifiedHistoryView;
import com.synccloud.filesync.entity.DuplicateHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface DuplicateHistoryRepository extends JpaRepository<DuplicateHistory, Long> {

    @Query(value = """
            SELECT d.id, 'DUPLICATE' as source, d.task_id as syncTaskId,
              d.operation_type as operationType, d.file_name as fileName,
              CASE WHEN d.operation_type = 'DELETE_LOCAL' THEN d.file_path ELSE NULL END as localPath,
              CASE WHEN d.operation_type IN ('DELETE_CLOUD','WHITELIST','IGNORE') THEN d.file_path ELSE NULL END as cloudPath,
              d.file_size as fileSize, d.status as status, d.error_message as errorMessage,
              d.operation_time as operationTime, NULL as durationMs,
              d.provider as provider, d.cloud_account_id as cloudAccountId, d.sha1 as sha1
            FROM duplicate_history d
            WHERE (:taskId IS NULL OR d.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR d.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR d.status = :status)
            ORDER BY d.operation_time DESC
            LIMIT :lim OFFSET :off
            """,
            nativeQuery = true)
    List<UnifiedHistoryView> findUnifiedHistoryPage(
            @Param("taskId") Long taskId,
            @Param("operationType") String operationType,
            @Param("status") String status,
            @Param("lim") int limit,
            @Param("off") long offset);

    @Query(value = """
            SELECT count(*) FROM duplicate_history d
            WHERE (:taskId IS NULL OR d.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR d.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR d.status = :status)
            """,
            nativeQuery = true)
    long countUnifiedHistory(
            @Param("taskId") Long taskId,
            @Param("operationType") String operationType,
            @Param("status") String status);

    List<DuplicateHistory> findByTaskIdOrderByOperationTimeDesc(Long taskId);

    Page<DuplicateHistory> findByTaskIdOrderByOperationTimeDesc(Long taskId, Pageable pageable);

    Page<DuplicateHistory> findAllByOrderByOperationTimeDesc(Pageable pageable);

    List<DuplicateHistory> findByOperationTimeBetween(LocalDateTime start, LocalDateTime end);

    List<DuplicateHistory> findByGroupIdOrderByOperationTimeDesc(Long groupId);

    long countByStatus(DuplicateHistory.OperationStatus status);

    long countByOperationType(DuplicateHistory.OperationType operationType);

    @Query("SELECT SUM(d.fileSize) FROM DuplicateHistory d WHERE d.status = 'SUCCESS' AND d.operationType IN ('DELETE_LOCAL', 'DELETE_CLOUD')")
    Long sumFileSizeByStatusSuccessAndOperationTypeInDelete();

    @Query("SELECT d FROM DuplicateHistory d WHERE d.id > :lastId ORDER BY d.id ASC")
    List<DuplicateHistory> findNextBatchById(@Param("lastId") Long lastId, Pageable pageable);
}
