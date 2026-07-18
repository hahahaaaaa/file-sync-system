package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.ClientDeviceDTO;
import com.synccloud.filesync.dto.ClientHeartbeatRequest;
import com.synccloud.filesync.dto.ClientHistoryRequest;
import com.synccloud.filesync.dto.ClientRegisterRequest;
import com.synccloud.filesync.dto.ClientTransferProgressRequest;
import com.synccloud.filesync.entity.ClientOperationHistory;
import com.synccloud.filesync.entity.ClientTransferProgress;
import com.synccloud.filesync.service.ClientDeviceService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/clients")
@RequiredArgsConstructor
public class ClientController {

    private final ClientDeviceService clientDeviceService;

    @PostMapping("/register")
    public ApiResponse<ClientDeviceDTO> register(@RequestBody ClientRegisterRequest request) {
        return ApiResponse.success("客户端已注册", clientDeviceService.register(request));
    }

    @PostMapping("/{clientId}/heartbeat")
    public ApiResponse<ClientDeviceDTO> heartbeat(
            @PathVariable String clientId,
            @RequestBody ClientHeartbeatRequest request
    ) {
        return ApiResponse.success("客户端心跳已更新", clientDeviceService.heartbeat(clientId, request));
    }

    @GetMapping
    public ApiResponse<List<ClientDeviceDTO>> list() {
        return ApiResponse.success(clientDeviceService.list());
    }

    @PostMapping("/{clientId}/history")
    public ApiResponse<ClientOperationHistory> appendHistory(
            @PathVariable String clientId,
            @RequestBody ClientHistoryRequest request
    ) {
        return ApiResponse.success("客户端历史已记录", clientDeviceService.appendHistory(clientId, request));
    }

    @GetMapping("/{clientId}/history")
    public ApiResponse<List<ClientOperationHistory>> listHistory(@PathVariable String clientId) {
        return ApiResponse.success(clientDeviceService.listHistory(clientId));
    }

    @PostMapping("/{clientId}/transfer-progress")
    public ApiResponse<ClientTransferProgress> upsertProgress(
            @PathVariable String clientId,
            @RequestBody ClientTransferProgressRequest request
    ) {
        return ApiResponse.success("客户端传输进度已更新", clientDeviceService.upsertProgress(clientId, request));
    }

    @GetMapping("/{clientId}/transfer-progress")
    public ApiResponse<List<ClientTransferProgress>> listProgress(@PathVariable String clientId) {
        return ApiResponse.success(clientDeviceService.listProgress(clientId));
    }
}
