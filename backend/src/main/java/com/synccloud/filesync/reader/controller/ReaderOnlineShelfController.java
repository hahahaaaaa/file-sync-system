package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.dto.ReaderOnlineShelfDTO;
import com.synccloud.filesync.reader.service.ReaderOnlineShelfService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;

/** 搜索结果加入在线书架（加书架即落库；A8：不做鉴权、仅内网使用）。 */
@RestController
@RequestMapping("/reader/shelf")
@RequiredArgsConstructor
public class ReaderOnlineShelfController {

    private final ReaderOnlineShelfService shelfService;

    @GetMapping
    public ApiResponse<List<ReaderOnlineShelfDTO.ShelfItem>> list() {
        return ApiResponse.success(shelfService.list());
    }

    /** 加入书架即落库：建 novel_article + 目录 + 封面，返回 articleId 供阅读器直接打开。 */
    @PostMapping("/add")
    public ApiResponse<ReaderOnlineShelfDTO.AddResult> add(
            @RequestBody ReaderOnlineShelfDTO.AddRequest request) {
        return ApiResponse.success("已处理", shelfService.add(request));
    }

    /** 书架封面图片字节（加书架时已落库；存量未落库则懒下载写回），供 <img src> 直接引用。 */
    @GetMapping("/{id}/cover")
    public ResponseEntity<byte[]> cover(@PathVariable Long id) {
        return shelfService.loadShelfCover(id)
                .map(payload -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(payload.contentType()))
                        .cacheControl(CacheControl.maxAge(Duration.ofDays(7)))
                        .body(payload.bytes()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** 书架里已有的书补建小说库记录。 */
    @PostMapping("/{id}/import")
    public ApiResponse<ReaderOnlineShelfDTO.AddResult> importToLibrary(@PathVariable Long id) {
        return ApiResponse.success("已加入小说库", shelfService.importToLibrary(id));
    }

    /** 只移除书架记录，已入库的小说与阅读进度保留。 */
    @PostMapping("/remove")
    public ApiResponse<ReaderOnlineShelfDTO.RemoveResult> remove(
            @RequestBody(required = false) ReaderOnlineShelfDTO.RemoveRequest request) {
        return ApiResponse.success("已移除", shelfService.remove(request));
    }
}
