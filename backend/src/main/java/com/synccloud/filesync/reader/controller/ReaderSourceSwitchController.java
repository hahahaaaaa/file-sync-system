package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.service.ReaderEngineErrorCode;
import com.synccloud.filesync.reader.service.ReaderEngineException;
import com.synccloud.filesync.reader.service.ReaderSourceSwitchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** §4.2 换源弹层接口（A8：不做鉴权、仅内网使用）。 */
@RestController
@RequestMapping("/reader/source-switch")
@RequiredArgsConstructor
public class ReaderSourceSwitchController {

    private final ReaderSourceSwitchService switchService;

    @GetMapping("/candidates")
    public ApiResponse<List<ReaderSourceSwitchService.Candidate>> candidates(
            @RequestParam String keyword,
            @RequestParam(required = false) Long articleId) {
        return ApiResponse.success(switchService.candidates(keyword, articleId));
    }

    /** body: {articleId, bookSourceId, bookUrl}；bookUrl 留空则沿用当前小说详情地址。 */
    @PostMapping("/apply")
    public ApiResponse<ReaderSourceSwitchService.ApplyResult> apply(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> safe = body == null ? Map.of() : body;
        Long articleId = asLong(safe.get("articleId"));
        Long bookSourceId = asLong(safe.get("bookSourceId"));
        if (articleId == null || bookSourceId == null) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "缺少 articleId 或 bookSourceId");
        }
        String bookUrl = safe.get("bookUrl") == null ? null : safe.get("bookUrl").toString();
        return ApiResponse.success("换源完成", switchService.apply(articleId, bookSourceId, bookUrl));
    }

    private static Long asLong(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        try {
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            return null;
        }
    }
}
