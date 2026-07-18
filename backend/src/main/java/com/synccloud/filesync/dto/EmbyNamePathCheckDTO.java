package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmbyNamePathCheckDTO {
    private String id;
    private String type;
    private String name;
    private String nameFirstPart;
    private String path;
    private boolean match;
}

