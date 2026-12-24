package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 单条书源完整明细，供编辑弹窗回填（列表 DTO 不含规则字段，避免每页传输大 JSON）。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookSourceDetailDTO {
    private Long id;
    /** 书源唯一键，编辑时只读；改 URL 需重新导入，否则会被当成新增。 */
    private String bookSourceUrl;
    private String name;
    private String bookSourceGroup;
    private String bookSourceType;
    private Boolean enabled;
    private Boolean enabledForReader;
    private String status;
    private String lastError;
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
    private String ruleJson;
}
