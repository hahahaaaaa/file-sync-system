package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.dto.BookSourceDTO;
import com.synccloud.filesync.reader.dto.MediaAcceptanceDTO;
import com.synccloud.filesync.reader.service.ReaderExtraSourceService;
import com.synccloud.filesync.reader.service.ReaderEngineErrorCode;
import com.synccloud.filesync.reader.service.ReaderEngineException;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** G30/G31/P6 音频与图片书源、验收报告接口。 */
@RestController
@RequestMapping("/reader/media")
@RequiredArgsConstructor
public class ReaderMediaController {

    private final ReaderExtraSourceService sourceService;

    @GetMapping("/sources")
    public ApiResponse<List<BookSourceDTO>> sources(@RequestParam(defaultValue = "audio") String type) {
        String normalized = requireType(type);
        return ApiResponse.success(sourceService.mediaSources(normalized));
    }

    @GetMapping("/acceptance")
    public ApiResponse<MediaAcceptanceDTO.Report> acceptance(
            @RequestParam(defaultValue = "audio") String type,
            @RequestParam(defaultValue = "false") boolean online) {
        return ApiResponse.success(sourceService.acceptance(requireType(type), online));
    }

    /** body: {type:"audio"|"image", online:true|false}；在线探测会发起真实网络请求。 */
    @PostMapping("/acceptance")
    public ApiResponse<MediaAcceptanceDTO.Report> runAcceptance(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> safe = body == null ? Map.of() : body;
        String type = safe.get("type") == null ? "audio" : safe.get("type").toString();
        boolean online = Boolean.parseBoolean(String.valueOf(safe.getOrDefault("online", false)));
        return ApiResponse.success(sourceService.acceptance(requireType(type), online));
    }

    private static String requireType(String type) {
        if ("audio".equalsIgnoreCase(type) || "image".equalsIgnoreCase(type)) {
            return type.toLowerCase();
        }
        throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "type 只能是 audio 或 image");
    }
}
