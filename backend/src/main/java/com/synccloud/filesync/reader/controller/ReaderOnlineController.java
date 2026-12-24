package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.dto.BookInfo;
import com.synccloud.filesync.reader.dto.ChapterContent;
import com.synccloud.filesync.reader.dto.ChapterRef;
import com.synccloud.filesync.reader.dto.ReaderGroupSearchResult;
import com.synccloud.filesync.reader.dto.SearchItem;
import com.synccloud.filesync.reader.service.OnlineReadService;
import com.synccloud.filesync.reader.service.ReaderEngineOnlineReadService;
import com.synccloud.filesync.reader.service.ReaderGroupSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

/** G15: 搜索 / 详情 / 目录 / 正文由新增在线阅读 Controller 直接调 OnlineReadService。 */
@Slf4j
@RestController
@RequestMapping("/reader/online")
@RequiredArgsConstructor
public class ReaderOnlineController {

    private final OnlineReadService onlineReadService;
    private final ReaderEngineOnlineReadService engineReadService;
    private final ReaderGroupSearchService groupSearchService;

    @GetMapping("/search")
    public ApiResponse<List<SearchItem>> search(@RequestParam String keyword,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam Long bookSourceId) {
        return ApiResponse.success(onlineReadService.search(keyword, page, bookSourceId));
    }

    /**
     * 按书源分组并发搜索：group 为空 / all 表示全部启用源，支持逗号分隔多个分组；
     * dedupe=true 时按书名+作者归一化去重。失败书源逐条放进 errors，不打断整批。
     */
    @GetMapping("/search-by-group")
    public ApiResponse<ReaderGroupSearchResult> searchByGroup(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(required = false) String group,
            @RequestParam(defaultValue = "false") boolean dedupe,
            @RequestParam(defaultValue = "120000") long timeoutMs) {
        return ApiResponse.success(groupSearchService.search(keyword, page, group, dedupe, timeoutMs));
    }

    /**
     * 分组并发搜索的 SSE 版本：每完成一个书源推一次 progress，全部结束后推 result。
     * 前端据此显示真实进度条；连接失败时回退到上面的同步 /search-by-group。
     */
    @GetMapping(value = "/search-by-group/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter searchByGroupStream(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(required = false) String group,
            @RequestParam(defaultValue = "false") boolean dedupe,
            @RequestParam(defaultValue = "120000") long timeoutMs) {
        SseEmitter emitter = new SseEmitter(330_000L);
        groupSearchService.searchAsync(keyword, page, group, dedupe, timeoutMs,
                event -> ReaderSseHelper.send(emitter, "progress", event),
                // 每个书源一返回就推一次，前端边收边显示
                batch -> ReaderSseHelper.send(emitter, "items", batch),
                result -> {
                    ReaderSseHelper.send(emitter, "result", result);
                    emitter.complete();
                },
                message -> {
                    ReaderSseHelper.send(emitter, "failed", Map.of("message", message));
                    emitter.complete();
                });
        return emitter;
    }

    /**
     * 详情：按 reader-server 语义显式带 bookSourceId / origin 定位书源，
     * 返回的 tocUrl 会继承 bookUrl 的 UrlOption（请求头参数）。
     */
    @GetMapping("/book-info")
    public ApiResponse<BookInfo> bookInfo(@RequestParam String bookUrl,
                                          @RequestParam(required = false) String origin,
                                          @RequestParam(required = false) Long bookSourceId) {
        return ApiResponse.success(engineReadService.getBookInfoForSource(bookUrl, origin, bookSourceId));
    }

    /** 目录：bookUrl 提供基础上下文，tocUrl 是详情返回的目录地址，bookSourceId 显式指定书源。 */
    @GetMapping("/chapter-list")
    public ApiResponse<List<ChapterRef>> chapterList(@RequestParam String bookUrl,
                                                      @RequestParam(required = false) String tocUrl,
                                                      @RequestParam(required = false) Long bookSourceId) {
        return ApiResponse.success(engineReadService.getChapterListForSource(bookUrl, tocUrl, bookSourceId));
    }

    /** 正文：bookUrl / tocUrl / chapterUrl 三元组与 reader-server 的 getBookContent 对齐。 */
    @GetMapping("/chapter-content")
    public ApiResponse<ChapterContent> chapterContent(@RequestParam String chapterUrl,
                                                      @RequestParam Long bookSourceId,
                                                      @RequestParam(required = false) String bookUrl,
                                                      @RequestParam(required = false) String tocUrl,
                                                      @RequestParam(required = false) String chapterTitle) {
        return ApiResponse.success(engineReadService.getChapterContentForSource(
                chapterUrl, bookUrl, tocUrl, bookSourceId, chapterTitle));
    }
}
