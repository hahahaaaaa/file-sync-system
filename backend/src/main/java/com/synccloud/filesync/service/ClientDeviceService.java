package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.ClientDeviceDTO;
import com.synccloud.filesync.dto.ClientHeartbeatRequest;
import com.synccloud.filesync.dto.ClientHistoryRequest;
import com.synccloud.filesync.dto.ClientRegisterRequest;
import com.synccloud.filesync.dto.ClientTransferProgressRequest;
import com.synccloud.filesync.entity.ClientDevice;
import com.synccloud.filesync.entity.ClientOperationHistory;
import com.synccloud.filesync.entity.ClientTransferProgress;
import com.synccloud.filesync.repository.ClientDeviceRepository;
import com.synccloud.filesync.repository.ClientOperationHistoryRepository;
import com.synccloud.filesync.repository.ClientTransferProgressRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClientDeviceService {

    private static final long ONLINE_TIMEOUT_SECONDS = 90;

    private final ClientDeviceRepository clientDeviceRepository;
    private final ClientOperationHistoryRepository historyRepository;
    private final ClientTransferProgressRepository progressRepository;
    private final ObjectMapper objectMapper;

    @Transactional
    public ClientDeviceDTO register(ClientRegisterRequest request) {
        String clientId = normalizeClientId(request.getClientId());
        ClientDevice device = clientDeviceRepository.findById(clientId).orElseGet(ClientDevice::new);
        device.setClientId(clientId);
        mergeDevice(device, request.getName(), request.getHostname(), request.getOs(), request.getArch(),
                request.getVersion(), request.getBackendUrl(), request.getMetadata());
        device.setLastHeartbeatAt(LocalDateTime.now());
        return toDto(clientDeviceRepository.save(device));
    }

    @Transactional
    public ClientDeviceDTO heartbeat(String clientId, ClientHeartbeatRequest request) {
        ClientDevice device = clientDeviceRepository.findById(clientId).orElseGet(ClientDevice::new);
        device.setClientId(clientId);
        mergeDevice(device, null, request.getHostname(), request.getOs(), request.getArch(),
                request.getVersion(), request.getBackendUrl(), request.getMetadata());
        device.setLastHeartbeatAt(LocalDateTime.now());
        return toDto(clientDeviceRepository.save(device));
    }

    @Transactional(readOnly = true)
    public List<ClientDeviceDTO> list() {
        return clientDeviceRepository.findAll().stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public ClientOperationHistory appendHistory(String clientId, ClientHistoryRequest request) {
        ensureClient(clientId);
        ClientOperationHistory history = ClientOperationHistory.builder()
                .clientId(clientId)
                .taskId(request.getTaskId())
                .source(defaultString(request.getSource(), "CLIENT"))
                .operationType(defaultString(request.getOperationType(), "UNKNOWN"))
                .fileName(request.getFileName())
                .localPath(request.getLocalPath())
                .cloudPath(request.getCloudPath())
                .fileSize(request.getFileSize())
                .status(parseHistoryStatus(request.getStatus()))
                .errorMessage(request.getErrorMessage())
                .durationMs(request.getDurationMs())
                .operationTime(toDateTime(request.getOperationTime()))
                .build();
        return historyRepository.save(history);
    }

    @Transactional(readOnly = true)
    public List<ClientOperationHistory> listHistory(String clientId) {
        return historyRepository.findTop100ByClientIdOrderByOperationTimeDesc(clientId);
    }

    @Transactional
    public ClientTransferProgress upsertProgress(String clientId, ClientTransferProgressRequest request) {
        ensureClient(clientId);
        String transferId = normalizeTransferId(request.getTransferId());
        ClientTransferProgress progress = progressRepository.findById(transferId)
                .orElseGet(ClientTransferProgress::new);
        progress.setTransferId(transferId);
        progress.setClientId(clientId);
        progress.setTaskId(request.getTaskId());
        progress.setTransferType(defaultString(request.getTransferType(), "DOWNLOAD"));
        progress.setStatus(defaultString(request.getStatus(), "RUNNING"));
        progress.setFileName(request.getFileName());
        progress.setLocalPath(request.getLocalPath());
        progress.setRemotePath(request.getRemotePath());
        progress.setTotalBytes(request.getTotalBytes());
        progress.setTransferredBytes(request.getTransferredBytes());
        progress.setSpeedBytesPerSec(request.getSpeedBytesPerSec());
        progress.setErrorMessage(request.getErrorMessage());
        progress.setCompletedAt(toDateTime(request.getCompletedAt()));
        return progressRepository.save(progress);
    }

    @Transactional(readOnly = true)
    public List<ClientTransferProgress> listProgress(String clientId) {
        return progressRepository.findByClientIdOrderByUpdatedAtDesc(clientId);
    }

    private void ensureClient(String clientId) {
        if (!clientDeviceRepository.existsById(clientId)) {
            ClientDevice device = ClientDevice.builder()
                    .clientId(clientId)
                    .name(clientId)
                    .lastHeartbeatAt(LocalDateTime.now())
                    .build();
            clientDeviceRepository.save(device);
        }
    }

    private void mergeDevice(
            ClientDevice device,
            String name,
            String hostname,
            String os,
            String arch,
            String version,
            String backendUrl,
            Map<String, Object> metadata
    ) {
        if (hasText(name)) device.setName(name.trim());
        if (hasText(hostname)) device.setHostname(hostname.trim());
        if (hasText(os)) device.setOs(os.trim());
        if (hasText(arch)) device.setArch(arch.trim());
        if (hasText(version)) device.setVersion(version.trim());
        if (hasText(backendUrl)) device.setBackendUrl(backendUrl.trim());
        if (metadata != null && !metadata.isEmpty()) {
            device.setMetadataJson(toJson(metadata));
        }
        if (!hasText(device.getName())) {
            device.setName(hasText(device.getHostname()) ? device.getHostname() : device.getClientId());
        }
    }

    private ClientDeviceDTO toDto(ClientDevice device) {
        LocalDateTime lastHeartbeatAt = device.getLastHeartbeatAt();
        boolean online = lastHeartbeatAt != null
                && lastHeartbeatAt.isAfter(LocalDateTime.now().minusSeconds(ONLINE_TIMEOUT_SECONDS));
        return ClientDeviceDTO.builder()
                .clientId(device.getClientId())
                .name(device.getName())
                .hostname(device.getHostname())
                .os(device.getOs())
                .arch(device.getArch())
                .version(device.getVersion())
                .backendUrl(device.getBackendUrl())
                .metadata(fromJson(device.getMetadataJson()))
                .registeredAt(device.getRegisteredAt())
                .lastHeartbeatAt(lastHeartbeatAt)
                .updatedAt(device.getUpdatedAt())
                .online(online)
                .build();
    }

    private String normalizeClientId(String clientId) {
        if (hasText(clientId)) {
            return clientId.trim();
        }
        return UUID.randomUUID().toString();
    }

    private String normalizeTransferId(String transferId) {
        if (hasText(transferId)) {
            return transferId.trim();
        }
        return UUID.randomUUID().toString();
    }

    private ClientOperationHistory.Status parseHistoryStatus(String value) {
        if (!hasText(value)) {
            return ClientOperationHistory.Status.SUCCESS;
        }
        try {
            return ClientOperationHistory.Status.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return ClientOperationHistory.Status.SUCCESS;
        }
    }

    private LocalDateTime toDateTime(Long epochMillis) {
        if (epochMillis == null || epochMillis <= 0) {
            return null;
        }
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault());
    }

    private String toJson(Map<String, Object> metadata) {
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (Exception ignored) {
            return "{}";
        }
    }

    private Map<String, Object> fromJson(String raw) {
        if (!hasText(raw)) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(raw, new TypeReference<>() {
            });
        } catch (Exception ignored) {
            return Collections.emptyMap();
        }
    }

    private String defaultString(String value, String fallback) {
        return hasText(value) ? value.trim() : fallback;
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
