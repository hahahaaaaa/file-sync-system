package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.dto.BookSourceAdminDTO;
import com.synccloud.filesync.reader.dto.BookSourceDTO;
import com.synccloud.filesync.reader.dto.BookSourceDetailDTO;
import com.synccloud.filesync.reader.dto.BookSourceValidationDTO;
import com.synccloud.filesync.reader.dto.MediaAcceptanceDTO;
import com.synccloud.filesync.reader.dto.PageResult;
import com.synccloud.filesync.reader.service.BookSourceImportService;
import com.synccloud.filesync.reader.service.ReaderExtraSourceService;
import com.synccloud.filesync.reader.service.ReaderSourceMutationService;
import com.synccloud.filesync.reader.service.ReaderSourceValidationService;
import com.synccloud.filesync.reader.service.ReaderEngineErrorCode;
import com.synccloud.filesync.reader.service.ReaderEngineException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** G34 书源管理接口（A8：不做鉴权、仅内网使用）。 */
@RestController
@RequestMapping("/reader/sources")
@RequiredArgsConstructor
public class ReaderSourceController {

    private final ReaderExtraSourceService sourceService;
    private final ReaderSourceValidationService validationService;
    private final ReaderSourceMutationService mutationService;

    @GetMapping
    public ApiResponse<PageResult<BookSourceDTO>> list(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) Boolean enabledForReader,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(sourceService.list(type, group, keyword, enabled, enabledForReader, page, size));
    }

    /** 分组统计；未分组用 __UNGROUPED__ 表示。 */
    @GetMapping("/groups")
    public ApiResponse<List<BookSourceAdminDTO.Group>> groups() {
        return ApiResponse.success(mutationService.groups());
    }

    @GetMapping("/stats")
    public ApiResponse<MediaAcceptanceDTO.Stats> stats() {
        return ApiResponse.success(sourceService.stats());
    }

    /** 单条书源明细（含 rule_json），供编辑弹窗回填。 */
    @GetMapping("/{id}")
    public ApiResponse<BookSourceDetailDTO> detail(@PathVariable Long id) {
        return ApiResponse.success(sourceService.getDetail(id));
    }

    /** 编辑单条书源；bookSourceUrl 不可改，null 字段保持原值。 */
    @PutMapping("/{id}")
    public ApiResponse<BookSourceDetailDTO> update(@PathVariable Long id,
                                                    @RequestBody BookSourceAdminDTO.UpdateRequest request) {
        return ApiResponse.success("书源已保存", sourceService.update(id, request));
    }

    @PutMapping("/{id}/enabled")
    public ApiResponse<Void> setEnabled(@PathVariable Long id, @RequestParam boolean enabled) {
        sourceService.setEnabled(id, enabled);
        return ApiResponse.success(null);
    }

    /** 从服务器本地 JSON 导入（A9：默认 .tmp/bookSource.json），幂等。 */
    @PostMapping("/import")
    public ApiResponse<BookSourceImportService.ImportReport> importSources(
            @RequestParam(required = false) String path) {
        return ApiResponse.success("导入完成", sourceService.importSources(path));
    }

    /** 前端上传 JSON 文件导入；20MB 上限，幂等，重复 URL 更新而非新增。 */
    @PostMapping("/import/file")
    public ApiResponse<BookSourceImportService.ImportReport> importFile(
            @RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "上传的书源文件为空");
        }
        if (file.getSize() > BookSourceImportService.MAX_IMPORT_BYTES) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED,
                    "书源文件超过 20MB 上限，请先精简后再导入");
        }
        try {
            String text = new String(file.getBytes(), StandardCharsets.UTF_8);
            return ApiResponse.success("导入完成", sourceService.importFromText(text));
        } catch (IOException e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE,
                    "读取上传文件失败: " + e.getMessage(), e);
        }
    }

    /** 从网络地址下载书源 JSON 再导入；服务端做 SSRF 校验、重定向逐跳校验与大小限制。 */
    @PostMapping("/import/url")
    public ApiResponse<BookSourceImportService.ImportReport> importUrl(@RequestParam String url) {
        return ApiResponse.success("导入完成", sourceService.importFromUrl(url));
    }

    /** 静态规则校验 + 可选在线探测；ids 为空时校验全部书源（不区分启用状态，无条数上限）。 */
    @PostMapping("/validate")
    public ApiResponse<BookSourceValidationDTO.Report> validate(
            @RequestBody(required = false) BookSourceValidationDTO.ValidateRequest request) {
        return ApiResponse.success(validationService.validate(request));
    }

    /** 全量校验的 SSE 版本：逐条推 progress，结束推 result；前端据此显示真实进度条。 */
    @GetMapping(value = "/validate/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter validateStream(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "false") boolean online,
            @RequestParam(defaultValue = "search") String depth) {
        SseEmitter emitter = new SseEmitter(330_000L);
        validationService.validateAsync(keyword, online, depth,
                event -> ReaderSseHelper.send(emitter, "progress", event),
                report -> {
                    ReaderSseHelper.send(emitter, "result", report);
                    emitter.complete();
                },
                message -> {
                    ReaderSseHelper.send(emitter, "failed", Map.of("message", message));
                    emitter.complete();
                });
        return emitter;
    }

    /** 批量删除书源；被书架/小说引用的默认跳过，force=true 时清理书架引用。 */
    @PostMapping("/delete")
    public ApiResponse<BookSourceAdminDTO.DeleteReport> delete(
            @RequestBody BookSourceAdminDTO.DeleteRequest request) {
        return ApiResponse.success("删除完成", mutationService.delete(request));
    }

    /** 删除分组：all=连同书源一起删；detach=只清空分组标记、保留书源。 */
    @PostMapping("/groups/delete")
    public ApiResponse<BookSourceAdminDTO.GroupDeleteReport> deleteGroups(
            @RequestBody BookSourceAdminDTO.GroupDeleteRequest request) {
        return ApiResponse.success("分组删除完成", mutationService.deleteGroups(request));
    }
}
