package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmbyAccountDTO {
    private Long id;
    private String name;
    private String serverUrl;
    private String apiKey;
    private String apiKeyEnv;
    private Boolean enabled;
    private String status;
    private String errorMessage;
    private LocalDateTime lastProbeTime;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

