package com.synccloud.filesync.dto;

import com.synccloud.filesync.entity.NovelExportJob;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class NovelExportRequest {
    @NotEmpty(message = "articleIds不能为空")
    private List<Long> articleIds;

    private NovelExportJob.Format format = NovelExportJob.Format.MARKDOWN;
    private boolean applyContentRules;
}
