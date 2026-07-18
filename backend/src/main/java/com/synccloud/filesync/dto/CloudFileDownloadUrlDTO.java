package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CloudFileDownloadUrlDTO {
    private String fileId;
    private String pickCode;
    private String fileName;
    private Long fileSize;
    private String sha1;
    private String downloadUrl;
    private String method;
    private Map<String, String> headers;
    private String expiresAt;
    private Boolean acceptRanges;
}
