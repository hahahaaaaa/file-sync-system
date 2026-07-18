package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.CloudAccountDTO;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/cloud-accounts")
@RequiredArgsConstructor
public class CloudAccountController {
    private final CloudAccountService cloudAccountService;

    @GetMapping
    public ApiResponse<List<CloudAccountDTO>> list(
            @RequestParam(required = false) StorageProvider provider,
            @RequestParam(required = false) Boolean enabled) {
        return ApiResponse.success(cloudAccountService.listSafe(provider, enabled));
    }

    @PostMapping
    public ApiResponse<CloudAccountDTO> create(@RequestBody CloudAccountDTO dto) {
        return ApiResponse.success("创建成功", cloudAccountService.toSafeDto(cloudAccountService.create(dto)));
    }

    @PutMapping("/{id}")
    public ApiResponse<CloudAccountDTO> update(@PathVariable Long id, @RequestBody CloudAccountDTO dto) {
        return ApiResponse.success("更新成功", cloudAccountService.toSafeDto(cloudAccountService.update(id, dto)));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        cloudAccountService.delete(id);
        return ApiResponse.success("删除成功", null);
    }
}
