package com.synccloud.filesync.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
public class NovelBatchReparseRequest extends NovelReparseRequest {
    @NotEmpty(message = "小说ID不能为空")
    private List<Long> articleIds;
}
