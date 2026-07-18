package com.synccloud.filesync.repository;

import com.synccloud.filesync.dto.UnifiedHistoryView;
import com.synccloud.filesync.entity.EmbyHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface EmbyHistoryRepository extends JpaRepository<EmbyHistory, Long> {

    @Query(value = """
            SELECT e.id, 'EMBY' as source, 0 as syncTaskId,
              e.operation_type as operationType, e.file_name as fileName,
              e.local_path as localPath, NULL as cloudPath,
              NULL as fileSize, e.status as status, e.error_message as errorMessage,
              e.operation_time as operationTime, e.duration_ms as durationMs,
              e.provider as provider, e.cloud_account_id as cloudAccountId, NULL as sha1
            FROM emby_history e
            WHERE (:taskId IS NULL OR e.emby_account_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR e.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR e.status = :status)
            ORDER BY e.operation_time DESC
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
            SELECT count(*) FROM emby_history e
            WHERE (:taskId IS NULL OR e.emby_account_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR e.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR e.status = :status)
            """,
            nativeQuery = true)
    long countUnifiedHistory(
            @Param("taskId") Long taskId,
            @Param("operationType") String operationType,
            @Param("status") String status);

    Page<EmbyHistory> findByEmbyAccountIdAndOperationTypeOrderByOperationTimeDesc(Long embyAccountId, EmbyHistory.OperationType operationType, Pageable pageable);

    @Query("SELECT e FROM EmbyHistory e WHERE e.id > :lastId ORDER BY e.id ASC")
    List<EmbyHistory> findNextBatchById(@Param("lastId") Long lastId, Pageable pageable);
}
