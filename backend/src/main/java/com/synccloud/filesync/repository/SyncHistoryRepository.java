package com.synccloud.filesync.repository;

import com.synccloud.filesync.dto.UnifiedHistoryView;
import com.synccloud.filesync.entity.SyncHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface SyncHistoryRepository extends JpaRepository<SyncHistory, Long> {

    interface UnifiedStatusCountView {
        String getStatus();
        Long getCnt();
    }

    @Query(value = """
            SELECT h.id, :sourceLabel as source, h.sync_task_id as syncTaskId,
              h.operation_type as operationType, h.file_name as fileName,
              h.local_path as localPath, COALESCE(dc.directory_path, h.cloud_path) as cloudPath,
              h.file_size as fileSize, h.status as status, h.error_message as errorMessage,
              h.operation_time as operationTime, h.duration_ms as durationMs,
              h.provider as provider, h.cloud_account_id as cloudAccountId, NULL as sha1
            FROM sync_history h
            LEFT JOIN directory_cache dc ON h.cloud_path = dc.directory_id
            WHERE (:sourceLabel = 'SYNC' AND h.sync_task_id <> 0
                   OR :sourceLabel = 'CLOUD' AND h.sync_task_id = 0 AND h.operation_type = 'DOWNLOAD'
                   OR :sourceLabel = 'FILEMGMT' AND h.sync_task_id = 0 AND h.operation_type IN ('RENAME','MOVE','COPY','DELETE_CLOUD','DELETE_LOCAL')
                   OR :sourceLabel = 'RECYCLE_BIN' AND h.sync_task_id = 0 AND h.operation_type IN ('RECYCLE_BIN_REVERT','RECYCLE_BIN_DELETE'))
              AND (:taskId IS NULL OR h.sync_task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR h.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR h.status = :status)
            ORDER BY h.operation_time DESC
            LIMIT :lim OFFSET :off
            """,
            nativeQuery = true)
    List<UnifiedHistoryView> findSyncSourceHistoryPage(
            @Param("sourceLabel") String sourceLabel,
            @Param("taskId") Long taskId,
            @Param("operationType") String operationType,
            @Param("status") String status,
            @Param("lim") int limit,
            @Param("off") long offset);

    @Query(value = """
            SELECT count(*) FROM sync_history h
            WHERE (:sourceLabel = 'SYNC' AND h.sync_task_id <> 0
                   OR :sourceLabel = 'CLOUD' AND h.sync_task_id = 0 AND h.operation_type = 'DOWNLOAD'
                   OR :sourceLabel = 'FILEMGMT' AND h.sync_task_id = 0 AND h.operation_type IN ('RENAME','MOVE','COPY','DELETE_CLOUD','DELETE_LOCAL')
                   OR :sourceLabel = 'RECYCLE_BIN' AND h.sync_task_id = 0 AND h.operation_type IN ('RECYCLE_BIN_REVERT','RECYCLE_BIN_DELETE'))
              AND (:taskId IS NULL OR h.sync_task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR h.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR h.status = :status)
            """,
            nativeQuery = true)
    long countSyncSourceHistory(
            @Param("sourceLabel") String sourceLabel,
            @Param("taskId") Long taskId,
            @Param("operationType") String operationType,
            @Param("status") String status);

    @Query(value = """
         SELECT * FROM (
            SELECT
               h.id as id,
               CASE
                  WHEN h.sync_task_id = 0 AND h.operation_type IN ('RECYCLE_BIN_REVERT','RECYCLE_BIN_DELETE') THEN 'RECYCLE_BIN'
                  WHEN h.sync_task_id = 0 AND h.operation_type IN ('RENAME','MOVE','COPY','DELETE_CLOUD','DELETE_LOCAL') THEN 'FILEMGMT'
                  WHEN h.sync_task_id = 0 AND h.operation_type = 'DOWNLOAD' THEN 'CLOUD_DOWNLOAD'
                  WHEN h.sync_task_id = 0 THEN 'CLOUD'
                  ELSE 'SYNC'
               END as source,
               h.sync_task_id as syncTaskId,
               h.operation_type as operationType,
               h.file_name as fileName,
               h.local_path as localPath,
               COALESCE(dc.directory_path, h.cloud_path) as cloudPath,
               h.file_size as fileSize,
               h.status as status,
               h.error_message as errorMessage,
               h.operation_time as operationTime,
               h.duration_ms as durationMs,
               h.provider as provider,
               h.cloud_account_id as cloudAccountId,
               NULL as sha1
            FROM sync_history h
            LEFT JOIN directory_cache dc ON h.cloud_path = dc.directory_id
            WHERE (:source IS NULL OR :source = ''
                   OR (:source = 'SYNC' AND h.sync_task_id <> 0)
                   OR (:source = 'CLOUD' AND h.sync_task_id = 0 AND h.operation_type = 'DOWNLOAD')
                   OR (:source = 'FILEMGMT' AND h.sync_task_id = 0 AND h.operation_type IN ('RENAME','MOVE','COPY','DELETE_CLOUD','DELETE_LOCAL'))
                   OR (:source = 'RECYCLE_BIN' AND h.sync_task_id = 0 AND h.operation_type IN ('RECYCLE_BIN_REVERT','RECYCLE_BIN_DELETE')))
              AND (:taskId IS NULL OR h.sync_task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR h.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR h.status = :status)

             UNION ALL

             SELECT
                d.id as id,
                'DUPLICATE' as source,
                d.task_id as syncTaskId,
                d.operation_type as operationType,
                d.file_name as fileName,
                CASE WHEN d.operation_type = 'DELETE_LOCAL' THEN d.file_path ELSE NULL END as localPath,
                CASE WHEN d.operation_type = 'DELETE_CLOUD' OR d.operation_type = 'WHITELIST' OR d.operation_type = 'IGNORE' THEN d.file_path ELSE NULL END as cloudPath,
                d.file_size as fileSize,
                d.status as status,
                d.error_message as errorMessage,
                d.operation_time as operationTime,
                NULL as durationMs,
                d.provider as provider,
                d.cloud_account_id as cloudAccountId,
                d.sha1 as sha1
             FROM duplicate_history d
             WHERE (:source IS NULL OR :source = '' OR :source = 'DUPLICATE')
               AND (:taskId IS NULL OR d.task_id = :taskId)
               AND (:operationType IS NULL OR :operationType = '' OR d.operation_type = :operationType)
               AND (:status IS NULL OR :status = '' OR d.status = :status)

             UNION ALL

             SELECT
                v.id as id,
                'VIDEO_STRM' as source,
                v.task_id as syncTaskId,
                v.operation_type as operationType,
                v.file_name as fileName,
                v.local_path as localPath,
                v.cloud_path as cloudPath,
                v.file_size as fileSize,
                v.status as status,
                v.error_message as errorMessage,
                v.operation_time as operationTime,
                v.duration_ms as durationMs,
                v.provider as provider,
                v.cloud_account_id as cloudAccountId,
                v.sha1 as sha1
             FROM video_strm_history v
             WHERE (:source IS NULL OR :source = '' OR :source = 'VIDEO_STRM')
               AND (:taskId IS NULL OR v.task_id = :taskId)
               AND (:operationType IS NULL OR :operationType = '' OR v.operation_type = :operationType)
               AND (:status IS NULL OR :status = '' OR v.status = :status)

             UNION ALL

             SELECT
                e.id as id,
                'EMBY' as source,
                0 as syncTaskId,
                e.operation_type as operationType,
                e.file_name as fileName,
                e.local_path as localPath,
                NULL as cloudPath,
                NULL as fileSize,
                e.status as status,
                e.error_message as errorMessage,
                e.operation_time as operationTime,
                e.duration_ms as durationMs,
                e.provider as provider,
                e.cloud_account_id as cloudAccountId,
                NULL as sha1
             FROM emby_history e
             WHERE (:source IS NULL OR :source = '' OR :source = 'EMBY')
               AND (:taskId IS NULL OR e.emby_account_id = :taskId)
               AND (:operationType IS NULL OR :operationType = '' OR e.operation_type = :operationType)
               AND (:status IS NULL OR :status = '' OR e.status = :status)

             UNION ALL

             SELECT
                n.id as id,
                n.source as source,
                n.task_id as syncTaskId,
                n.operation_type as operationType,
                COALESCE(n.title, n.chapter_title) as fileName,
                NULL as localPath,
                n.source_url as cloudPath,
                n.word_count as fileSize,
                n.status as status,
                n.error_message as errorMessage,
                n.operation_time as operationTime,
                NULL as durationMs,
                n.site_code as provider,
                NULL as cloudAccountId,
                n.content_hash as sha1
             FROM novel_crawl_history n
             WHERE (:source IS NULL OR :source = '' OR n.source = :source)
               AND (:taskId IS NULL OR n.task_id = :taskId)
               AND (:operationType IS NULL OR :operationType = '' OR n.operation_type = :operationType)
               AND (:status IS NULL OR :status = '' OR n.status = :status)
         ) as unified_history
         ORDER BY operationTime DESC
         """,
         countQuery = """
         SELECT count(*) FROM (
            SELECT id FROM sync_history h
            WHERE (:source IS NULL OR :source = ''
                   OR (:source = 'SYNC' AND h.sync_task_id <> 0)
                   OR (:source = 'CLOUD' AND h.sync_task_id = 0 AND h.operation_type = 'DOWNLOAD')
                   OR (:source = 'FILEMGMT' AND h.sync_task_id = 0 AND h.operation_type IN ('RENAME','MOVE','COPY','DELETE_CLOUD','DELETE_LOCAL'))
                   OR (:source = 'RECYCLE_BIN' AND h.sync_task_id = 0 AND h.operation_type IN ('RECYCLE_BIN_REVERT','RECYCLE_BIN_DELETE')))
              AND (:taskId IS NULL OR h.sync_task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR h.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR h.status = :status)
            UNION ALL
           SELECT id FROM duplicate_history d 
           WHERE (:source IS NULL OR :source = '' OR :source = 'DUPLICATE') 
             AND (:taskId IS NULL OR d.task_id = :taskId)
             AND (:operationType IS NULL OR :operationType = '' OR d.operation_type = :operationType)
             AND (:status IS NULL OR :status = '' OR d.status = :status)

            UNION ALL
            SELECT id FROM video_strm_history v
            WHERE (:source IS NULL OR :source = '' OR :source = 'VIDEO_STRM')
              AND (:taskId IS NULL OR v.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR v.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR v.status = :status)

            UNION ALL
            SELECT id FROM emby_history e
            WHERE (:source IS NULL OR :source = '' OR :source = 'EMBY')
              AND (:taskId IS NULL OR e.emby_account_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR e.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR e.status = :status)
            UNION ALL
            SELECT n.id FROM novel_crawl_history n
            WHERE (:source IS NULL OR :source = '' OR n.source = :source)
              AND (:taskId IS NULL OR n.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR n.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR n.status = :status)
        ) as total
        """,
        nativeQuery = true)
    Page<UnifiedHistoryView> findUnifiedHistory(
            @Param("source") String source, 
            @Param("taskId") Long taskId, 
            @Param("operationType") String operationType,
            @Param("status") String status,
            Pageable pageable);

    @Query("SELECT h FROM SyncHistory h WHERE h.id > :lastId ORDER BY h.id ASC")
    List<SyncHistory> findNextBatchById(@Param("lastId") Long lastId, Pageable pageable);

    @Query(value = """
         SELECT * FROM (
            SELECT
               h.id as id,
               CASE
                  WHEN h.sync_task_id = 0 AND h.operation_type IN ('RECYCLE_BIN_REVERT','RECYCLE_BIN_DELETE') THEN 'RECYCLE_BIN'
                  WHEN h.sync_task_id = 0 AND h.operation_type IN ('RENAME','MOVE','COPY','DELETE_CLOUD','DELETE_LOCAL') THEN 'FILEMGMT'
                  WHEN h.sync_task_id = 0 AND h.operation_type = 'DOWNLOAD' THEN 'CLOUD_DOWNLOAD'
                  WHEN h.sync_task_id = 0 THEN 'CLOUD'
                  ELSE 'SYNC'
               END as source,
               h.sync_task_id as syncTaskId,
               h.operation_type as operationType,
               h.file_name as fileName,
               h.local_path as localPath,
               COALESCE(dc.directory_path, h.cloud_path) as cloudPath,
               h.file_size as fileSize,
               h.status as status,
               h.error_message as errorMessage,
               h.operation_time as operationTime,
               h.duration_ms as durationMs,
               h.provider as provider,
               h.cloud_account_id as cloudAccountId,
               NULL as sha1
            FROM sync_history h
            LEFT JOIN directory_cache dc ON h.cloud_path = dc.directory_id
            WHERE (:source IS NULL OR :source = ''
                   OR (:source = 'SYNC' AND h.sync_task_id <> 0)
                   OR (:source = 'CLOUD' AND h.sync_task_id = 0 AND h.operation_type = 'DOWNLOAD')
                   OR (:source = 'FILEMGMT' AND h.sync_task_id = 0 AND h.operation_type IN ('RENAME','MOVE','COPY','DELETE_CLOUD','DELETE_LOCAL'))
                   OR (:source = 'RECYCLE_BIN' AND h.sync_task_id = 0 AND h.operation_type IN ('RECYCLE_BIN_REVERT','RECYCLE_BIN_DELETE')))
              AND (:taskId IS NULL OR h.sync_task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR h.operation_type = :operationType)
              AND (:status IS NULL OR :status = '' OR h.status = :status)
             
             UNION ALL
             
             SELECT 
                d.id as id, 
                'DUPLICATE' as source, 
                d.task_id as syncTaskId, 
                d.operation_type as operationType, 
                d.file_name as fileName, 
                CASE WHEN d.operation_type = 'DELETE_LOCAL' THEN d.file_path ELSE NULL END as localPath,
                CASE WHEN d.operation_type = 'DELETE_CLOUD' OR d.operation_type = 'WHITELIST' OR d.operation_type = 'IGNORE' THEN d.file_path ELSE NULL END as cloudPath, 
                d.file_size as fileSize, 
                d.status as status, 
                d.error_message as errorMessage, 
                d.operation_time as operationTime,
                NULL as durationMs,
                d.provider as provider,
                d.cloud_account_id as cloudAccountId,
                d.sha1 as sha1
             FROM duplicate_history d
             WHERE (:source IS NULL OR :source = '' OR :source = 'DUPLICATE')
               AND (:taskId IS NULL OR d.task_id = :taskId)
               AND (:operationType IS NULL OR :operationType = '' OR d.operation_type = :operationType)
               AND (:status IS NULL OR :status = '' OR d.status = :status)

             UNION ALL

             SELECT
                v.id as id,
                'VIDEO_STRM' as source,
                v.task_id as syncTaskId,
                v.operation_type as operationType,
                v.file_name as fileName,
                v.local_path as localPath,
                v.cloud_path as cloudPath,
                v.file_size as fileSize,
                v.status as status,
                v.error_message as errorMessage,
                v.operation_time as operationTime,
                v.duration_ms as durationMs,
                v.provider as provider,
                v.cloud_account_id as cloudAccountId,
                v.sha1 as sha1
             FROM video_strm_history v
             WHERE (:source IS NULL OR :source = '' OR :source = 'VIDEO_STRM')
               AND (:taskId IS NULL OR v.task_id = :taskId)
               AND (:operationType IS NULL OR :operationType = '' OR v.operation_type = :operationType)
               AND (:status IS NULL OR :status = '' OR v.status = :status)

             UNION ALL

             SELECT
                e.id as id,
                'EMBY' as source,
                0 as syncTaskId,
                e.operation_type as operationType,
                e.file_name as fileName,
                e.local_path as localPath,
                NULL as cloudPath,
                NULL as fileSize,
                e.status as status,
                e.error_message as errorMessage,
                e.operation_time as operationTime,
                e.duration_ms as durationMs,
                e.provider as provider,
                e.cloud_account_id as cloudAccountId,
                NULL as sha1
             FROM emby_history e
             WHERE (:source IS NULL OR :source = '' OR :source = 'EMBY')
               AND (:taskId IS NULL OR e.emby_account_id = :taskId)
               AND (:operationType IS NULL OR :operationType = '' OR e.operation_type = :operationType)
               AND (:status IS NULL OR :status = '' OR e.status = :status)

             UNION ALL

             SELECT
                n.id as id,
                n.source as source,
                n.task_id as syncTaskId,
                n.operation_type as operationType,
                COALESCE(n.title, n.chapter_title) as fileName,
                NULL as localPath,
                n.source_url as cloudPath,
                n.word_count as fileSize,
                n.status as status,
                n.error_message as errorMessage,
                n.operation_time as operationTime,
                NULL as durationMs,
                n.site_code as provider,
                NULL as cloudAccountId,
                n.content_hash as sha1
             FROM novel_crawl_history n
             WHERE (:source IS NULL OR :source = '' OR n.source = :source)
               AND (:taskId IS NULL OR n.task_id = :taskId)
               AND (:operationType IS NULL OR :operationType = '' OR n.operation_type = :operationType)
               AND (:status IS NULL OR :status = '' OR n.status = :status)
         ) as unified_history
         ORDER BY operationTime DESC
         """, nativeQuery = true)
    List<UnifiedHistoryView> findUnifiedHistoryList(
            @Param("source") String source, 
            @Param("taskId") Long taskId, 
            @Param("operationType") String operationType,
            @Param("status") String status);

    @Query(value = """
         SELECT status as status, COUNT(*) as cnt FROM (
            SELECT h.status as status
            FROM sync_history h
            WHERE (:source IS NULL OR :source = ''
                   OR (:source = 'SYNC' AND h.sync_task_id <> 0)
                   OR (:source = 'CLOUD' AND h.sync_task_id = 0 AND h.operation_type = 'DOWNLOAD')
                   OR (:source = 'FILEMGMT' AND h.sync_task_id = 0 AND h.operation_type IN ('RENAME','MOVE','COPY','DELETE_CLOUD','DELETE_LOCAL'))
                   OR (:source = 'RECYCLE_BIN' AND h.sync_task_id = 0 AND h.operation_type IN ('RECYCLE_BIN_REVERT','RECYCLE_BIN_DELETE')))
              AND (:taskId IS NULL OR h.sync_task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR h.operation_type = :operationType)

            UNION ALL

            SELECT d.status as status
            FROM duplicate_history d
            WHERE (:source IS NULL OR :source = '' OR :source = 'DUPLICATE')
              AND (:taskId IS NULL OR d.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR d.operation_type = :operationType)

            UNION ALL

            SELECT v.status as status
            FROM video_strm_history v
            WHERE (:source IS NULL OR :source = '' OR :source = 'VIDEO_STRM')
              AND (:taskId IS NULL OR v.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR v.operation_type = :operationType)

            UNION ALL

            SELECT e.status as status
            FROM emby_history e
            WHERE (:source IS NULL OR :source = '' OR :source = 'EMBY')
              AND (:taskId IS NULL OR e.emby_account_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR e.operation_type = :operationType)

            UNION ALL

            SELECT n.status as status
            FROM novel_crawl_history n
            WHERE (:source IS NULL OR :source = '' OR n.source = :source)
              AND (:taskId IS NULL OR n.task_id = :taskId)
              AND (:operationType IS NULL OR :operationType = '' OR n.operation_type = :operationType)
         ) as unified_status
         GROUP BY status
         """, nativeQuery = true)
    List<UnifiedStatusCountView> findUnifiedStatusCounts(
            @Param("source") String source,
            @Param("taskId") Long taskId,
            @Param("operationType") String operationType);

    Page<SyncHistory> findBySyncTaskIdOrderByOperationTimeDesc(Long syncTaskId, Pageable pageable);
    
    List<SyncHistory> findByOperationTimeBetween(LocalDateTime start, LocalDateTime end);
    
    @Modifying
    @Query("DELETE FROM SyncHistory s WHERE s.operationTime < :before")
    int deleteOlderThan(LocalDateTime before);

    @Modifying
    @Query("DELETE FROM SyncHistory s WHERE s.syncTaskId = :taskId")
    void deleteBySyncTaskId(@Param("taskId") Long taskId);
    
    @Query("SELECT COUNT(s) FROM SyncHistory s WHERE s.syncTaskId = :taskId AND s.status = :status")
    long countByTaskIdAndStatus(Long taskId, SyncHistory.OperationStatus status);
    
    // 根据任务ID和操作类型查询
    Page<SyncHistory> findBySyncTaskIdAndOperationTypeOrderByOperationTimeDesc(
            Long syncTaskId, SyncHistory.OperationType operationType, Pageable pageable);
    
    // 根据任务ID和状态查询
    Page<SyncHistory> findBySyncTaskIdAndStatusOrderByOperationTimeDesc(
            Long syncTaskId, SyncHistory.OperationStatus status, Pageable pageable);
    
    // 根据任务ID、操作类型和状态查询
    Page<SyncHistory> findBySyncTaskIdAndOperationTypeAndStatusOrderByOperationTimeDesc(
            Long syncTaskId, SyncHistory.OperationType operationType, SyncHistory.OperationStatus status, Pageable pageable);
    
    // 根据操作类型查询（无任务筛选）
    Page<SyncHistory> findByOperationTypeOrderByOperationTimeDesc(
            SyncHistory.OperationType operationType, Pageable pageable);
    
    // 根据状态查询（无任务筛选）
    Page<SyncHistory> findByStatusOrderByOperationTimeDesc(
            SyncHistory.OperationStatus status, Pageable pageable);
    
    // 根据操作类型和状态查询（无任务筛选）
    Page<SyncHistory> findByOperationTypeAndStatusOrderByOperationTimeDesc(
            SyncHistory.OperationType operationType, SyncHistory.OperationStatus status, Pageable pageable);
    
    // 按时间倒序查询所有
    Page<SyncHistory> findAllByOrderByOperationTimeDesc(Pageable pageable);

    @Query("SELECT SUM(s.fileSize) FROM SyncHistory s WHERE s.status = 'SUCCESS' AND s.operationType IN ('UPLOAD', 'DOWNLOAD')")
    Long sumFileSizeByStatusSuccessAndOperationTypeInUploadOrDownload();

    SyncHistory findTopByOperationTypeAndCloudPathOrderByOperationTimeDesc(SyncHistory.OperationType operationType, String cloudPath);

    SyncHistory findTopByOperationTypeAndLocalPathOrderByOperationTimeDesc(SyncHistory.OperationType operationType, String localPath);

    // ==================== 统计仪表盘查询 ====================

    @Query(value = """
            SELECT period,
                   SUM(CASE WHEN operation_type = 'UPLOAD' THEN 1 ELSE 0 END) as upload_count,
                   SUM(CASE WHEN operation_type = 'DOWNLOAD' THEN 1 ELSE 0 END) as download_count,
                   COALESCE(SUM(CASE WHEN operation_type = 'UPLOAD' AND status = 'SUCCESS' THEN file_size ELSE 0 END), 0) as upload_bytes,
                   COALESCE(SUM(CASE WHEN operation_type = 'DOWNLOAD' AND status = 'SUCCESS' THEN file_size ELSE 0 END), 0) as download_bytes,
                   SUM(CASE WHEN status = 'SUCCESS' THEN 1 ELSE 0 END) as success_count,
                   SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END) as fail_count
            FROM (
                SELECT to_char(operation_time, :period) as period,
                       operation_type,
                       status,
                       file_size
                FROM sync_history
                WHERE sync_task_id = :taskId
            ) stats
            GROUP BY period
            ORDER BY period
            """, nativeQuery = true)
    List<Object[]> findStatsByTaskAndPeriod(@Param("taskId") Long taskId, @Param("period") String period);

    @Query(value = """
            SELECT period,
                   SUM(CASE WHEN operation_type = 'UPLOAD' THEN 1 ELSE 0 END) as upload_count,
                   SUM(CASE WHEN operation_type = 'DOWNLOAD' THEN 1 ELSE 0 END) as download_count,
                   COALESCE(SUM(CASE WHEN operation_type = 'UPLOAD' AND status = 'SUCCESS' THEN file_size ELSE 0 END), 0) as upload_bytes,
                   COALESCE(SUM(CASE WHEN operation_type = 'DOWNLOAD' AND status = 'SUCCESS' THEN file_size ELSE 0 END), 0) as download_bytes,
                   SUM(CASE WHEN status = 'SUCCESS' THEN 1 ELSE 0 END) as success_count,
                   SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END) as fail_count
            FROM (
                SELECT to_char(operation_time, :period) as period,
                       operation_type,
                       status,
                       file_size
                FROM sync_history
            ) stats
            GROUP BY period
            ORDER BY period
            """, nativeQuery = true)
    List<Object[]> findStatsByPeriod(@Param("period") String period);

    @Query("SELECT COUNT(s) FROM SyncHistory s WHERE s.status = :status")
    Long countByStatus(@Param("status") SyncHistory.OperationStatus status);

    @Query("SELECT COUNT(s) FROM SyncHistory s WHERE s.operationType = :opType AND s.status = :status")
    Long countByOperationTypeAndStatus(@Param("opType") SyncHistory.OperationType opType, @Param("status") SyncHistory.OperationStatus status);

    @Query("SELECT COALESCE(SUM(s.fileSize), 0) FROM SyncHistory s WHERE s.operationType = :opType AND s.status = :status")
    Long sumFileSizeByOperationTypeAndStatus(@Param("opType") SyncHistory.OperationType opType, @Param("status") SyncHistory.OperationStatus status);

    @Query(value = """
            SELECT operation_type, status, COUNT(*) as cnt, COALESCE(SUM(file_size), 0) as total_bytes
            FROM sync_history
            GROUP BY operation_type, status
            """, nativeQuery = true)
    List<Object[]> countAllGroupedByTypeAndStatus();

    @Query(value = """
            SELECT operation_type, status, COUNT(*) as cnt, COALESCE(SUM(file_size), 0) as total_bytes
            FROM sync_history
            WHERE sync_task_id = :taskId
            GROUP BY operation_type, status
            """, nativeQuery = true)
    List<Object[]> countByTaskIdGroupedByTypeAndStatus(@Param("taskId") Long taskId);
}
