package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 采集规则（V37 起由本地 JSON 文件改为数据库存储）。
 *
 * <p>三类规则共用一张表，用 {@link #ruleType} 区分：</p>
 * <ul>
 *   <li>{@code replace}：正文替换规则（灌水/广告清理）；</li>
 *   <li>{@code toc}：TXT 目录识别规则；</li>
 *   <li>{@code pattern}：解析口径规则（如 sis001 的书名清洗/章节识别）。</li>
 * </ul>
 *
 * <p>{@link #payload} 保存规则完整 JSON：页面上还有若干未建模字段（example、remark、
 * serialNumber、enable 等），读出时以 payload 为准，保证前端拿到的结构与文件时代完全一致。
 * 关键字段同时落列，便于按 pattern/key 去重与查询。</p>
 */
@Data
@Entity
@Table(name = "crawler_rule")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "rule_type", nullable = false, length = 16)
    private String ruleType;

    @Column(name = "rule_group", length = 64)
    private String ruleGroup;

    @Column(length = 255)
    private String name;

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = true;

    @Column(name = "is_regex", nullable = false)
    @Builder.Default
    private Boolean isRegex = false;

    @Column(columnDefinition = "text")
    private String pattern;

    @Column(columnDefinition = "text")
    private String replacement;

    @Column(length = 32)
    private String scope;

    @Column(name = "scope_content")
    private Boolean scopeContent;

    @Column(name = "scope_title")
    private Boolean scopeTitle;

    @Column(name = "timeout_ms")
    private Integer timeoutMs;

    /** 仅解析口径规则使用：worker 侧约定的点分键。 */
    @Column(name = "rule_key", length = 128)
    private String ruleKey;

    @Column(name = "sort_order", nullable = false)
    @Builder.Default
    private Integer sortOrder = 0;

    @Column(nullable = false, columnDefinition = "text")
    private String payload;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
