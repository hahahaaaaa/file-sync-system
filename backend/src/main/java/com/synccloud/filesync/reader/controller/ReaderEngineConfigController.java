package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.dto.ReaderEngineConfigDTO;
import com.synccloud.filesync.reader.service.ReaderEngineConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** G38/A8: 全局 Profile 配置，不做鉴权、仅内网使用，不映射宿主公网端口。 */
@RestController
@RequestMapping("/reader/engine-config")
@RequiredArgsConstructor
public class ReaderEngineConfigController {

    private final ReaderEngineConfigService configService;

    @GetMapping
    public ApiResponse<ReaderEngineConfigDTO> get() {
        return ApiResponse.success(configService.get());
    }

    @PutMapping
    public ApiResponse<ReaderEngineConfigDTO> save(@RequestBody(required = false) Map<String, String> body) {
        String profileId = body == null ? null : body.get("browserProfileId");
        return ApiResponse.success("已保存，约 60 秒内生效", configService.save(profileId));
    }
}
