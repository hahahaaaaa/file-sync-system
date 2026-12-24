package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.service.ReaderDebugService;
import com.synccloud.filesync.reader.service.ReaderEngineErrorCode;
import com.synccloud.filesync.reader.service.ReaderEngineException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/** G33 调试 SSE 接口（A8：不做鉴权、仅内网使用）。 */
@RestController
@RequestMapping("/reader/debug")
@RequiredArgsConstructor
public class ReaderDebugController {

    private final ReaderDebugService debugService;

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "缺少 sessionId");
        }
        return debugService.subscribe(sessionId.trim());
    }

    /** body: {sessionId, bookSourceId, key}；key 支持 URL / ++目录 / --正文 / 搜索关键字。 */
    @PostMapping("/run")
    public ApiResponse<String> run(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> safe = body == null ? Map.of() : body;
        Object sessionValue = safe.get("sessionId");
        Object sourceValue = safe.get("bookSourceId");
        if (sessionValue == null || sourceValue == null) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "缺少 sessionId 或 bookSourceId");
        }
        Long sourceId;
        try {
            sourceId = Long.parseLong(sourceValue.toString());
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "bookSourceId 不是数字");
        }
        String key = safe.get("key") == null ? "" : safe.get("key").toString();
        return ApiResponse.success("调试已启动", debugService.run(sessionValue.toString().trim(), sourceId, key));
    }

    @GetMapping("/stats")
    public ApiResponse<Map<String, Integer>> stats() {
        return ApiResponse.success(debugService.stats());
    }
}
