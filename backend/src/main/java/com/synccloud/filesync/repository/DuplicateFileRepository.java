package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.DuplicateFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DuplicateFileRepository extends JpaRepository<DuplicateFile, Long> {
    
    List<DuplicateFile> findByGroupId(Long groupId);

    List<DuplicateFile> findByGroupIdIn(List<Long> groupIds);
    
    List<DuplicateFile> findByFileId(String fileId);
    
    List<DuplicateFile> findByAction(DuplicateFile.FileAction action);
    
    void deleteByGroupId(Long groupId);
}
