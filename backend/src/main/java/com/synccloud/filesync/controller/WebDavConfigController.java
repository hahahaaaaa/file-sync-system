package com.synccloud.filesync.controller;

import com.synccloud.filesync.config.WebDavProperties;
import com.synccloud.filesync.dto.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * WebDAV 服务端配置控制器
 */
@Slf4j
@RestController
@RequestMapping("/webdav/config")
@RequiredArgsConstructor
public class WebDavConfigController {

    private final WebDavProperties webDavProperties;

    /**
     * 获取 WebDAV 服务端配置（包含密码）
     */
    @GetMapping
    public ApiResponse<WebDavConfigDTO> getConfig() {
        WebDavConfigDTO dto = new WebDavConfigDTO();
        dto.setEnabled(webDavProperties.isEnabled());
        dto.setUsername(webDavProperties.getUsername());
        dto.setPassword(webDavProperties.getPassword());
        dto.setRangeRequestsEnabled(webDavProperties.isRangeRequestsEnabled());
        return ApiResponse.success(dto);
    }

    /**
     * 更新 WebDAV 服务端配置
     */
    @PutMapping
    public ApiResponse<Void> updateConfig(@Valid @RequestBody WebDavConfigUpdateDTO dto) {
        if (dto.getUsername() != null && !dto.getUsername().isBlank()) {
            webDavProperties.setUsername(dto.getUsername());
        }
        if (dto.getPassword() != null && !dto.getPassword().isBlank()) {
            webDavProperties.setPassword(dto.getPassword());
        }
        if (dto.getEnabled() != null) {
            webDavProperties.setEnabled(dto.getEnabled());
        }
        if (dto.getRangeRequestsEnabled() != null) {
            webDavProperties.setRangeRequestsEnabled(dto.getRangeRequestsEnabled());
        }
        log.info("WebDAV 配置已更新: username={}, enabled={}", webDavProperties.getUsername(), webDavProperties.isEnabled());
        return ApiResponse.success("配置已更新", null);
    }

    /**
     * 修改 WebDAV 账户密码
     */
    @PostMapping("/change-password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody WebDavPasswordChangeDTO dto) {
        // 验证当前用户名是否匹配（简化处理，实际可能需要更复杂的认证）
        if (!webDavProperties.getUsername().equals(dto.getCurrentUsername())) {
            return ApiResponse.error("当前用户名不正确");
        }
        
        webDavProperties.setUsername(dto.getNewUsername());
        webDavProperties.setPassword(dto.getNewPassword());
        log.info("WebDAV 账户密码已修改: username={}", dto.getNewUsername());
        return ApiResponse.success("账户密码已修改", null);
    }

    /**
     * WebDAV 配置 DTO（响应）
     */
    @Data
    public static class WebDavConfigDTO {
        private boolean enabled;
        private String username;
        private String password;
        private boolean rangeRequestsEnabled;
    }

    /**
     * WebDAV 配置更新 DTO
     */
    @Data
    public static class WebDavConfigUpdateDTO {
        private String username;
        private String password;
        private Boolean enabled;
        private Boolean rangeRequestsEnabled;
    }

    /**
     * WebDAV 密码修改 DTO
     */
    @Data
    public static class WebDavPasswordChangeDTO {
        @NotBlank(message = "当前用户名不能为空")
        private String currentUsername;
        
        @NotBlank(message = "新用户名不能为空")
        private String newUsername;
        
        @NotBlank(message = "新密码不能为空")
        private String newPassword;
    }
}
