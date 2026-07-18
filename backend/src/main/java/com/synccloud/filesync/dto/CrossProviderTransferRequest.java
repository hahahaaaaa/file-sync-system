package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrossProviderTransferRequest {
    private Long sourceAccountId;
    private String sourceKey;
    private Long destAccountId;
    private String destKey;
}

