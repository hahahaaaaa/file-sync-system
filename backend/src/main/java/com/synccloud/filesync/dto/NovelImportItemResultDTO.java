package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class NovelImportItemResultDTO {
    private String fileName;
    private String title;
    private Long articleId;
    private boolean success;
    private String message;
}
