package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VideoUrl {
    private String url;
    private String pickCode;
    private Long cloudFileId;
    private Long expireTime;
    private String accountType;
    private Long accountId;
}
