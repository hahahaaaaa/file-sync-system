package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/**
 * 采集规则仓库（V37：规则落库）。
 */
public interface CrawlerRuleRepository extends JpaRepository<CrawlerRule, Long> {

    /** 按类型顺序取全部规则（worker / 阅读器 / 页面展示都依赖顺序）。 */
    List<CrawlerRule> findByRuleTypeOrderBySortOrderAscIdAsc(String ruleType);

    long countByRuleType(String ruleType);

    /** 导入去重：同类型下 pattern + key 完全相同视为同一条。 */
    @Query("""
            select r from CrawlerRule r
            where r.ruleType = :ruleType
              and coalesce(r.pattern, '') = :pattern
              and coalesce(r.ruleKey, '') = :ruleKey
            """)
    Optional<CrawlerRule> findDuplicate(@Param("ruleType") String ruleType,
                                        @Param("pattern") String pattern,
                                        @Param("ruleKey") String ruleKey);

    /** 同类型内最大排序号，用于追加规则。 */
    @Query("select coalesce(max(r.sortOrder), -1) from CrawlerRule r where r.ruleType = :ruleType")
    int maxSortOrder(@Param("ruleType") String ruleType);

    void deleteByRuleType(String ruleType);
}
