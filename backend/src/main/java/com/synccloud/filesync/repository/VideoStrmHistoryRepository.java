package com.synccloud.filesync.repository;

import com.synccloud.filesync.dto.UnifiedHistoryView;
import com.synccloud.filesync.entity.VideoStrmHistory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface VideoStrmHistoryRepository extends JpaRepository<VideoStrmHistory, Long> {

    @Query(value = """
            SELECT v.id, 'VIDEO_STRM' as source, v.task_id as syncTaskId,
              v.operation_type as operationType, v.file_name as fileName,
              v.local_path as localPath, v.cloud_path as cloudPath,
              v.file_size as fileSize, v.status as status, v.error_message as errorMessage,
              v.operation_time as operationTime, v.duration_ms as durationMs,
              v.provider as provider, v.cloud_account_id as cloudAccountId, v.sha1 as sha1
            FROM video_strm_history v
            WHERE (:taskId IS NULL OR v.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR v.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR v.status = :status)
            ORDER BY v.operation_time DESC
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
            SELECT count(*) FROM video_strm_history v
            WHERE (:taskId IS NULL OR v.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR v.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR v.status = :status)
            """,
            nativeQuery = true)
    long countUnifiedHistory(
            @Param("taskId") Long taskId,
            @Param("operationType") String operationType,
            @Param("status") String status);

    @Query("SELECT v FROM VideoStrmHistory v WHERE v.id > :lastId ORDER BY v.id ASC")
    List<VideoStrmHistory> findNextBatchById(@Param("lastId") Long lastId, Pageable pageable);
}

