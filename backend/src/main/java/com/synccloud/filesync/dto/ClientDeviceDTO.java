package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClientDeviceDTO {
    private String clientId;
    private String name;
    private String hostname;
    private String os;
    private String arch;
    private String version;
    private String backendUrl;
    private Map<String, Object> metadata;
    private LocalDateTime registeredAt;
    private LocalDateTime lastHeartbeatAt;
    private LocalDateTime updatedAt;
    private boolean online;
}
