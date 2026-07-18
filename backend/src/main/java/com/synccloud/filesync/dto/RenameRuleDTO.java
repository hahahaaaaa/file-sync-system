package com.synccloud.filesync.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 重命名规则 DTO
 */
@Data
public class RenameRuleDTO {
    
    private Long id;
    private String name;
    private String mode;  // 兼容旧格式
    private Boolean ignoreExtension;
    private ReplaceConfig replaceConfig;  // 兼容旧格式
    private AddDeleteConfig addDeleteConfig;  // 兼容旧格式
    private NumberingConfig numberingConfig;  // 兼容旧格式
    private CaseConfig caseConfig;  // 兼容旧格式
    private List<RuleItem> rules;  // 新格式：多规则列表
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    
    /**
     * 规则项（新格式）
     */
    @Data
    public static class RuleItem {
        private String type;
        private Object config;
    }
    
    /**
     * 查找替换配置
     */
    @Data
    public static class ReplaceConfig {
        private String find;
        private String replace;
        private Boolean useRegex;
        private String scope;
        private Boolean matchCase;
        private Boolean matchFirst;
    }
    
    /**
     * 增删补配置
     */
    @Data
    public static class AddDeleteConfig {
        private String mode;
        private String content;
        private String position;
        private Integer index;
        private Integer deleteCount;
    }
    
    /**
     * 编号规则配置
     */
    @Data
    public static class NumberingConfig {
        private String template;
        private Integer start;
        private Integer step;
        private Integer digit;
    }
    
    /**
     * 大小写配置
     */
    @Data
    public static class CaseConfig {
        private String type;
    }
}
