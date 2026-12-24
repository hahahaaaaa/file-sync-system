package com.synccloud.filesync.reader.spi;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * G10: crawler_book_source 行。规则字段全结构化 + rule_json 原始列；
 * 无 engine 列（A3）、无 profile_id 列（A17 全局配置）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookSourceRecord {
    private Long id;
    private String bookSourceUrl;
    private String name;
    /** V15: 内核 BookSource.bookSourceGroup，用于分组筛选与按分组删除。 */
    private String bookSourceGroup;
    private String bookSourceType;
    private Boolean enabled;
    private Boolean enabledForReader;
    private String status;
    private String lastError;
    private Long version;
    private String searchUrl;
    private String exploreUrl;
    private String ruleSearch;
    private String ruleBookInfo;
    private String ruleToc;
    private String ruleContent;
    private String header;
    private String loginUrl;
    private String bookUrlPattern;
    private String concurrentRate;
    /** 原始 JSON：回放、上游对比、未识别字段兜底；引擎调用始终用它。 */
    private String ruleJson;
    private String updatedAt;
}
