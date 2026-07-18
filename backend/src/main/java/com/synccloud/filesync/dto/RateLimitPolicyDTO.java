package com.synccloud.filesync.dto;

import com.synccloud.filesync.entity.RateLimitStrategy;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RateLimitPolicyDTO {
    private Long id;
    private StorageProvider provider;
    private String accountId;
    private Long cloudAccountId;
    private Boolean enabled;
    private RateLimitStrategy strategy;
    private Integer waitSeconds;
    private Boolean emailNotify;
}
