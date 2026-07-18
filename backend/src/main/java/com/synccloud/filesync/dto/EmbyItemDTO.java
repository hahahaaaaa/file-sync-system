package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmbyItemDTO {
    private String id;
    private String name;
    private String path;
    private String type;
    private Long size;
    private String officialRating;
}

