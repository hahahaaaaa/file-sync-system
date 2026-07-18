package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.RenameRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 重命名规则数据访问层
 */
@Repository
public interface RenameRuleRepository extends JpaRepository<RenameRule, Long> {
    
    /**
     * 根据名称查找规则
     */
    List<RenameRule> findByNameContainingIgnoreCase(String name);
    
    /**
     * 根据模式查找规则
     */
    List<RenameRule> findByMode(String mode);
    
    /**
     * 按创建时间倒序查询所有规则
     */
    List<RenameRule> findAllByOrderByCreatedAtDesc();
}
