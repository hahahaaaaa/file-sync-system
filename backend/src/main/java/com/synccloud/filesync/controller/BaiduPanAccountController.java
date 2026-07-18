package com.synccloud.filesync.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/baidu-pan/account")
@RequiredArgsConstructor
public class BaiduPanAccountController {
    private final BaiduPanApiClient apiClient;

    @GetMapping("/uinfo")
    public ApiResponse<JsonNode> uinfo(@RequestParam(defaultValue = "true") boolean vipV2) {
        try {
            return ApiResponse.success(apiClient.uinfo(vipV2));
        } catch (Exception e) {
            log.error("获取百度网盘用户信息失败", e);
            return ApiResponse.error("获取用户信息失败: " + e.getMessage());
        }
    }

    @GetMapping("/quota")
    public ApiResponse<JsonNode> quota(
            @RequestParam(defaultValue = "1") Integer checkfree,
            @RequestParam(defaultValue = "1") Integer checkexpire
    ) {
        try {
            return ApiResponse.success(apiClient.quota(checkfree, checkexpire));
        } catch (Exception e) {
            log.error("获取百度网盘容量信息失败", e);
            return ApiResponse.error("获取容量信息失败: " + e.getMessage());
        }
    }
}

