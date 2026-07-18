package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.FileMetadataCache;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 文件元数据缓存仓库
 */
@Repository
public interface FileMetadataCacheRepository extends JpaRepository<FileMetadataCache, Long> {
    
    /**
     * 根据任务和本地路径查找
     */
    Optional<FileMetadataCache> findBySyncTaskIdAndLocalPath(Long syncTaskId, String localPath);
    
    /**
     * 根据任务和云端文件ID查找
     */
    Optional<FileMetadataCache> findBySyncTaskIdAndCloudFileId(Long syncTaskId, String cloudFileId);
    
    /**
     * 根据任务ID查找所有缓存
     */
    List<FileMetadataCache> findBySyncTaskId(Long syncTaskId);
    
    /**
     * 查找所有有冲突的文件
     */
    List<FileMetadataCache> findByHasConflictTrue();
    
    /**
     * 查找指定任务的冲突文件
     */
    List<FileMetadataCache> findBySyncTaskIdAndHasConflictTrue(Long syncTaskId);
    
    /**
     * 查找指定状态的文件
     */
    List<FileMetadataCache> findByStatus(FileMetadataCache.FileStatus status);
    
    /**
     * 查找指定任务和状态的文件
     */
    List<FileMetadataCache> findBySyncTaskIdAndStatus(
        Long syncTaskId, 
        FileMetadataCache.FileStatus status
    );
    
    /**
     * 删除指定任务的所有缓存
     */
    void deleteBySyncTaskId(Long syncTaskId);
    
    /**
     * 删除指定时间之前的缓存
     */
    void deleteByUpdatedTimeBefore(LocalDateTime beforeTime);
    
    /**
     * 统计冲突文件数量
     */
    long countByHasConflictTrue();
    
    /**
     * 统计指定任务的冲突文件数量
     */
    long countBySyncTaskIdAndHasConflictTrue(Long syncTaskId);
}
