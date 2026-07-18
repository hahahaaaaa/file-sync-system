package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmbyScrapeRequestDTO {
    private Long embyAccountId;
    private String userId;
    private String itemId;
    private String searchTerm;
    private Integer resultIndex;
    private String operator;
}

