package com.synccloud.filesync.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class NovelBatchDeleteRequest {
    @NotEmpty(message = "小说ID不能为空")
    private List<Long> ids;
}
