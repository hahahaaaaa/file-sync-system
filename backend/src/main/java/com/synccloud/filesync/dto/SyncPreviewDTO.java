package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.util.List;

/**
 * 同步预览结果DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncPreviewDTO {
    private Long taskId;
    private String taskName;
    private List<PreviewFileItem> toUpload;
    private List<PreviewFileItem> toDownload;
    private List<PreviewFileItem> toDelete;
    private List<PreviewFileItem> toSkip;
    private PreviewStats stats;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PreviewFileItem {
        private String fileName;
        private String filePath;
        private Long fileSize;
        private String source; // LOCAL or CLOUD
        private String reason; // 跳过原因
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PreviewStats {
        private int uploadCount;
        private int downloadCount;
        private int deleteCount;
        private int skipCount;
        private long uploadBytes;
        private long downloadBytes;
        private long deleteBytes;
    }
}
