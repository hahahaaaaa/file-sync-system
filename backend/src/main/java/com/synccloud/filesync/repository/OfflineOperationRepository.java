package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.OfflineOperation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 离线操作日志仓库
 */
@Repository
public interface OfflineOperationRepository extends JpaRepository<OfflineOperation, Long> {
    
    /**
     * 查找待执行的操作（按优先级和创建时间排序）
     */
    @Query("SELECT o FROM OfflineOperation o WHERE o.status = 'PENDING' " +
           "AND (o.scheduledTime IS NULL OR o.scheduledTime <= :now) " +
           "ORDER BY o.priority ASC, o.createdTime ASC")
    List<OfflineOperation> findPendingOperations(LocalDateTime now);
    
    /**
     * 查找指定任务的待执行操作
     */
    List<OfflineOperation> findBySyncTaskIdAndStatus(
        Long syncTaskId, 
        OfflineOperation.OperationStatus status
    );
    
    /**
     * 查找所有待执行和处理中的操作
     */
    List<OfflineOperation> findByStatusIn(List<OfflineOperation.OperationStatus> statuses);
    
    /**
     * 统计待执行操作数量
     */
    long countByStatus(OfflineOperation.OperationStatus status);
    
    /**
     * 统计指定任务的待执行操作数量
     */
    long countBySyncTaskIdAndStatus(
        Long syncTaskId, 
        OfflineOperation.OperationStatus status
    );
    
    /**
     * 删除已完成的操作（清理历史）
     */
    @Modifying
    @Query("DELETE FROM OfflineOperation o WHERE o.status = 'COMPLETED' " +
           "AND o.completedTime < :beforeTime")
    void deleteCompletedBefore(LocalDateTime beforeTime);
    
    /**
     * 删除指定任务的所有操作
     */
    void deleteBySyncTaskId(Long syncTaskId);
    
    /**
     * 查找失败的操作（可重试）
     */
    @Query("SELECT o FROM OfflineOperation o WHERE o.status = 'FAILED' " +
           "AND o.retryCount < o.maxRetries " +
           "ORDER BY o.priority ASC, o.createdTime ASC")
    List<OfflineOperation> findRetryableOperations();
    
    /**
     * 查找冲突的操作
     */
    List<OfflineOperation> findByStatus(OfflineOperation.OperationStatus status);
    
    /**
     * 按时间范围查询操作
     */
    List<OfflineOperation> findByCreatedTimeBetween(
        LocalDateTime startTime, 
        LocalDateTime endTime
    );
}
