package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmbyUnscrapedItemVO {
    private String id;
    private String name;
    private String type;
    private Integer year;
    private List<String> missingFields;
    private String searchTerm;
    private String status;
}