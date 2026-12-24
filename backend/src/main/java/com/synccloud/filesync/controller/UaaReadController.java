package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.NovelChapterContentDTO;
import com.synccloud.filesync.dto.UaaBookMetaDTO;
import com.synccloud.filesync.dto.UaaBookSearchResultDTO;
import com.synccloud.filesync.dto.UaaCatalogResultDTO;
import com.synccloud.filesync.dto.UaaCatalogSaveRequest;
import com.synccloud.filesync.dto.UaaEnrichRequest;
import com.synccloud.filesync.dto.UaaSearchRequest;
import com.synccloud.filesync.exception.UaaReadException;
import com.synccloud.filesync.service.NovelArticleService;
import com.synccloud.filesync.service.UaaReadService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * UAA 在线阅读按需入库接口，见 md/UAA在线阅读按需入库方案.md §5.1。
 * 对外全路径带 /api（全局 context-path）。
 */
@RestController
@RequestMapping("/uaa-read")
@RequiredArgsConstructor
public class UaaReadController {
    private final UaaReadService uaaReadService;
    private final NovelArticleService articleService;

    /** 在线书架搜索（结果标注是否已入库）。 */
    @PostMapping("/search")
    public ApiResponse<UaaBookSearchResultDTO> search(@RequestBody(required = false) UaaSearchRequest request) {
        UaaSearchRequest safe = request == null ? new UaaSearchRequest() : request;
        try {
            return ApiResponse.success(uaaReadService.search(
                    safe.getKeyword(), safe.getPage(), safe.getSize(), safe.getAccountId()));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        } catch (Exception e) {
            return ApiResponse.error("搜索 UAA 书库失败: " + e.getMessage());
        }
    }

    /** 批量补封面与肉量（在线书架图标卡片）；一页最多 20 本，已入库的直接用库里的值。 */
    @PostMapping("/enrich")
    public ApiResponse<List<UaaBookMetaDTO>> enrich(@RequestBody(required = false) UaaEnrichRequest request) {
        UaaEnrichRequest safe = request == null ? new UaaEnrichRequest() : request;
        try {
            return ApiResponse.success(uaaReadService.enrich(safe.getNovelIds(), safe.getAccountId()));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        } catch (Exception e) {
            return ApiResponse.error("补全封面与肉量失败: " + e.getMessage());
        }
    }

    /** 保存目录：书 + 章节壳（只增不删、不覆盖已读正文）。 */
    @PostMapping("/catalog")
    public ApiResponse<UaaCatalogResultDTO> catalog(@RequestBody UaaCatalogSaveRequest request) {
        try {
            return ApiResponse.success(uaaReadService.saveCatalog(request.getNovelId(), request.getAccountId()));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        } catch (Exception e) {
            return ApiResponse.error("保存目录失败: " + e.getMessage());
        }
    }

    /**
     * 打开阅读器时刷新目录：把 UAA 上新增的章节补成 PENDING 壳（实时目录）。
     *
     * <p>{@code force=false}（打开阅读器自动触发）时，目录 10 分钟内拉过就直接返回缓存，
     * 不打 UAA 登录；手动「刷新目录」传 {@code force=true}。</p>
     */
    @PostMapping("/books/{id}/refresh")
    public ApiResponse<UaaCatalogResultDTO> refreshCatalog(@PathVariable Long id,
                                                           @RequestParam(defaultValue = "false") boolean force,
                                                           @RequestBody(required = false) UaaSearchRequest request) {
        Long accountId = request == null ? null : request.getAccountId();
        try {
            return ApiResponse.success(uaaReadService.refreshCatalog(id, accountId, force));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        } catch (Exception e) {
            return ApiResponse.error("刷新目录失败: " + e.getMessage());
        }
    }

    /** 按需补全单章正文（前端重试/预取用；已缓存时直接返回）。 */
    @PostMapping("/books/{id}/chapters/{chapterId}/fill")
    public ApiResponse<NovelChapterContentDTO> fill(@PathVariable Long id,
                                                    @PathVariable Long chapterId,
                                                    @RequestBody(required = false) UaaSearchRequest request) {
        Long accountId = request == null ? null : request.getAccountId();
        try {
            return ApiResponse.success(articleService.getChapterContent(id, chapterId, false, accountId));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        } catch (Exception e) {
            return ApiResponse.error("拉取章节正文失败: " + e.getMessage());
        }
    }
}
