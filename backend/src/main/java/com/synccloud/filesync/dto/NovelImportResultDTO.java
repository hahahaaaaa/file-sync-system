package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class NovelImportResultDTO {
    private int totalCount;
    private int successCount;
    private int failedCount;
    private List<NovelImportItemResultDTO> items;
}
