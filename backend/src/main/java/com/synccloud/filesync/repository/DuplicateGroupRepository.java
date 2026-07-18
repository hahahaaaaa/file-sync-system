package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.DuplicateGroup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DuplicateGroupRepository extends JpaRepository<DuplicateGroup, Long> {
    
    List<DuplicateGroup> findByStatus(DuplicateGroup.ProcessStatus status);

    long countByStatus(DuplicateGroup.ProcessStatus status);
    
    List<DuplicateGroup> findByBaseCode(String baseCode);
    
    List<DuplicateGroup> findByTaskId(Long taskId);
    
    List<DuplicateGroup> findByTaskIdAndStatus(Long taskId, DuplicateGroup.ProcessStatus status);

    long countByTaskIdAndStatus(Long taskId, DuplicateGroup.ProcessStatus status);
    
    void deleteByTaskId(Long taskId);
}
