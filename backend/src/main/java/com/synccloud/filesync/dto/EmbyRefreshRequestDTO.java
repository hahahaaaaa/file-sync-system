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
public class EmbyRefreshRequestDTO {
    private Long embyAccountId;
    private String serverUrl;
    private String apiKey;
    private String mode; // ALL | LIBRARIES
    private List<String> libraryIds;
    private String operator;
}
