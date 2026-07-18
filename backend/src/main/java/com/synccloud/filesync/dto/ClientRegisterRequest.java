package com.synccloud.filesync.dto;

import lombok.Data;

import java.util.Map;

@Data
public class ClientRegisterRequest {
    private String clientId;
    private String name;
    private String hostname;
    private String os;
    private String arch;
    private String version;
    private String backendUrl;
    private Map<String, Object> metadata;
}
