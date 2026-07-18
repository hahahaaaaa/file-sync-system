package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class EmbyBatchScrapeRequestDTO {
    private Long embyAccountId;
    private String userId;
    private List<ScrapeItem> items;
    
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScrapeItem {
        private String itemId;
        private String searchTerm;
    }
}