package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.WaterDetectRequest;
import com.synccloud.filesync.dto.WaterDetectResultDTO;
import com.synccloud.filesync.service.NovelWaterDetectService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 灌水检测（小说采集 → 灌水检测 tab）。
 * 检测只读正文 + 现有规则；生成规则写入 crawler replace 规则库。
 */
@RestController
@RequestMapping("/novels/water-detect")
@RequiredArgsConstructor
public class NovelWaterDetectController {

    private final NovelWaterDetectService waterDetectService;

    @PostMapping
    public ApiResponse<WaterDetectResultDTO> detect(@RequestBody WaterDetectRequest request) {
        try {
            return ApiResponse.success(waterDetectService.detect(request));
        } catch (Exception e) {
            return ApiResponse.error("灌水检测失败: " + e.getMessage());
        }
    }

    /**
     * 生成正文替换规则。
     *
     * <p>请求体：{@code {"texts": ["句子…"], "skipExisting": false}}。</p>
     * <ul>
     *   <li>{@code texts} 允许是页面上**编辑过**的句子，后端按提交内容原样生成规则；</li>
     *   <li>{@code skipExisting} 缺省 true（跳过已被现有规则覆盖的句子）；页面手工编辑后提交时应传
     *       false，否则改写成通用片段（例如只留 uaa点com）的句子会被「已覆盖」判断拦掉。</li>
     * </ul>
     */
    @PostMapping("/rules")
    public ApiResponse<Map<String, Object>> generateRules(@RequestBody Map<String, Object> body) {
        try {
            Object rawTexts = body == null ? null : body.get("texts");
            List<String> texts = null;
            if (rawTexts instanceof List<?> list) {
                texts = list.stream()
                        .filter(java.util.Objects::nonNull)
                        .map(String::valueOf)
                        .toList();
            }
            Object rawSkip = body == null ? null : body.get("skipExisting");
            boolean skipExisting = rawSkip == null || Boolean.parseBoolean(String.valueOf(rawSkip));
            int created = waterDetectService.generateRules(texts, skipExisting);
            return ApiResponse.success(Map.of("created", created, "skipExisting", skipExisting));
        } catch (Exception e) {
            return ApiResponse.error("生成规则失败: " + e.getMessage());
        }
    }
}
