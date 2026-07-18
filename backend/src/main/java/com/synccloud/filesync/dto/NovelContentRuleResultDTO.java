package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class NovelContentRuleResultDTO {
    private String content;
    private String ruleVersion;
    private int appliedCount;
    private List<String> warnings;
}
