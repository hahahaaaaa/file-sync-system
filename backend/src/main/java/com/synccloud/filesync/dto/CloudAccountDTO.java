package com.synccloud.filesync.dto;

import com.synccloud.filesync.storage.StorageProvider;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CloudAccountDTO {
    private Long id;
    private String name;
    private StorageProvider provider;
    private Boolean enabled;

    private String endpoint;
    private String region;
    private String bucket;
    private String prefix;

    private String accessKeyId;
    private String accessKeySecret;
    private String accessKeySecretEnv;
    private String sessionToken;
    private String sessionTokenEnv;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

