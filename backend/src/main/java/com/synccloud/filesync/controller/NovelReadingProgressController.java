package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.NovelReadingProgressDTO;
import com.synccloud.filesync.dto.NovelReadingProgressUpdateRequest;
import com.synccloud.filesync.service.NovelReadingProgressService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/novels")
@RequiredArgsConstructor
public class NovelReadingProgressController {
    private final NovelReadingProgressService progressService;

    @GetMapping("/{articleId}/reading-progress")
    public ApiResponse<NovelReadingProgressDTO> getProgress(@PathVariable Long articleId,
                                                            @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                            HttpServletRequest request) {
        return ApiResponse.success(progressService.getProgress(resolveUserId(userId, request), articleId).orElse(null));
    }

    @PutMapping("/{articleId}/reading-progress")
    public ApiResponse<NovelReadingProgressDTO> saveProgress(@PathVariable Long articleId,
                                                             @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                             @Valid @RequestBody NovelReadingProgressUpdateRequest body,
                                                             HttpServletRequest request) {
        return ApiResponse.success(progressService.saveProgress(resolveUserId(userId, request), articleId, body));
    }

    @GetMapping("/reading-progress/recent")
    public ApiResponse<List<NovelReadingProgressDTO>> recent(@RequestParam(defaultValue = "20") int size,
                                                             @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                             HttpServletRequest request) {
        return ApiResponse.success(progressService.listRecent(resolveUserId(userId, request), size));
    }

    @DeleteMapping("/{articleId}/reading-progress")
    public ApiResponse<Void> deleteProgress(@PathVariable Long articleId,
                                            @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                            HttpServletRequest request) {
        progressService.deleteProgress(resolveUserId(userId, request), articleId);
        return ApiResponse.success(null);
    }

    private Long resolveUserId(Long headerUserId, HttpServletRequest request) {
        if (headerUserId != null) {
            return headerUserId;
        }
        String paramUserId = request.getParameter("userId");
        if (paramUserId != null && !paramUserId.isBlank()) {
            try {
                return Long.parseLong(paramUserId.trim());
            } catch (NumberFormatException ignored) {
                return NovelReadingProgressService.DEFAULT_USER_ID;
            }
        }
        return NovelReadingProgressService.DEFAULT_USER_ID;
    }
}
