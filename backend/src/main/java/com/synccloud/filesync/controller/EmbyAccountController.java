package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.EmbyAccountDTO;
import com.synccloud.filesync.service.EmbyAccountService;
import com.synccloud.filesync.service.EmbyProbeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;

@Slf4j
@RestController
@RequestMapping({"/emby-accounts", "/api/emby-accounts"})
@RequiredArgsConstructor
public class EmbyAccountController {
    private final EmbyAccountService embyAccountService;
    private final EmbyProbeService embyProbeService;

    @GetMapping
    public ApiResponse<List<EmbyAccountDTO>> list(@RequestParam(required = false) Boolean enabled) {
        return ApiResponse.success(embyAccountService.listSafe(enabled));
    }

    @PostMapping
    public ApiResponse<EmbyAccountDTO> create(@RequestBody EmbyAccountDTO dto) {
        try {
            EmbyAccountDTO result = embyAccountService.create(dto);
            CompletableFuture.runAsync(() -> embyProbeService.probeAccount(result.getId()));
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("创建Emby账号失败", e);
            return ApiResponse.error("创建失败: " + e.getMessage());
        }
    }

    @PutMapping("/{id}")
    public ApiResponse<EmbyAccountDTO> update(@PathVariable Long id, @RequestBody EmbyAccountDTO dto) {
        try {
            EmbyAccountDTO result = embyAccountService.update(id, dto);
            CompletableFuture.runAsync(() -> embyProbeService.probeAccount(result.getId()));
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("更新Emby账号失败", e);
            return ApiResponse.error("更新失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        try {
            embyAccountService.delete(id);
            return ApiResponse.success("已删除", null);
        } catch (Exception e) {
            log.error("删除Emby账号失败", e);
            return ApiResponse.error("删除失败: " + e.getMessage());
        }
    }
}

