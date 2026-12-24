package com.synccloud.filesync.reader.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.backup.BackupAccountRef;
import com.synccloud.filesync.backup.BackupScheduleService;
import com.synccloud.filesync.backup.dto.BackupRunView;
import com.synccloud.filesync.backup.dto.BackupScheduleView;
import com.synccloud.filesync.backup.dto.RemotePackagePage;
import com.synccloud.filesync.backup.dto.RestorePreview;
import com.synccloud.filesync.backup.dto.RestoreSelection;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.dto.ReaderBackupReport;
import com.synccloud.filesync.reader.service.ReaderBackupService;
import com.synccloud.filesync.reader.service.ReaderEngineErrorCode;
import com.synccloud.filesync.reader.service.ReaderEngineException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 备份 / 恢复接口（A8：不做鉴权、仅内网使用）。
 *
 * <p>账户体系：统一使用「设置 → 云账户」里所有已启用账户，不再绑定 WebDAV；
 * 旧 {@code /webdav/*} 路径保留为别名，仅用于旧前端兼容，内部同样走统一账户解析。
 */
@RestController
@RequestMapping("/reader/backup")
@RequiredArgsConstructor
public class ReaderBackupController {

    private final ReaderBackupService backupService;
    private final BackupScheduleService scheduleService;
    private final ObjectMapper objectMapper;

    // ------------------------------------------------------------------ 本地包

    /** 直接下载 v3 备份包（JSON，浏览器与桌面端通用）。 */
    @GetMapping("/export")
    public ResponseEntity<byte[]> export() {
        byte[] bytes = backupService.exportBytes("MANUAL", null);
        String filename = "fss-reader-" + LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".json";
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .body(bytes);
    }

    /** 从请求体里的 JSON 字符串恢复（未传 selection 时按全类合并）。 */
    @PostMapping("/restore")
    public ApiResponse<ReaderBackupReport.Restore> restore(@RequestBody Map<String, Object> body) {
        String payload = text(body, "payload");
        if (payload == null || payload.isBlank()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "请提供备份包内容");
        }
        return ApiResponse.success("恢复完成", backupService.restore(payload, selectionOf(body)));
    }

    /** 上传备份文件恢复。 */
    @PostMapping("/restore/file")
    public ApiResponse<ReaderBackupReport.Restore> restoreFile(@RequestParam("file") MultipartFile file,
                                                               @RequestParam(required = false) String selection) {
        try {
            String payload = new String(file.getBytes(), StandardCharsets.UTF_8);
            RestoreSelection parsed = selection == null || selection.isBlank()
                    ? null : objectMapper.readValue(selection, RestoreSelection.class);
            return ApiResponse.success("恢复完成", backupService.restore(payload, parsed));
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "备份文件读取失败: " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ 账户与远端

    /** 所有已启用云账户统一下拉（不含任何凭证）。 */
    @GetMapping("/accounts")
    public ApiResponse<List<BackupAccountRef>> accounts() {
        return ApiResponse.success(backupService.accounts());
    }

    /** 远端备份包列表（分页；只列 .json）。 */
    @GetMapping("/remote")
    public ApiResponse<RemotePackagePage> remote(
            @RequestParam(required = false) String accountRef,
            @RequestParam(required = false) String prefix,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String marker) {
        return ApiResponse.success(backupService.listRemote(accountRef, prefix, page, size, marker));
    }

    /** 手动导出并上传到选定账户。 */
    @PostMapping("/export")
    public ApiResponse<ReaderBackupReport.UploadResult> upload(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> safe = body == null ? Map.of() : body;
        return ApiResponse.success("备份已上传", backupService.upload(
                text(safe, "accountRef"),
                text(safe, "key"),
                text(safe, "prefix"),
                bool(safe, "accountSegmentEnabled"),
                bool(safe, "dateSegmentEnabled"),
                intValue(safe, "retentionCount")));
    }

    /** 差异预览（只读）：支持远端包（accountRef + key）或直接传 payload。 */
    @PostMapping("/preview")
    public ApiResponse<RestorePreview> preview(@RequestBody Map<String, Object> body) {
        String payload = text(body, "payload");
        if (payload != null && !payload.isBlank()) {
            return ApiResponse.success(backupService.preview(payload));
        }
        String key = text(body, "key");
        if (key == null || key.isBlank()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "请选择要预览的备份包");
        }
        return ApiResponse.success(backupService.previewRemote(text(body, "accountRef"), key));
    }

    /** 按两级粒度执行远端包恢复。 */
    @PostMapping("/restore/remote")
    public ApiResponse<ReaderBackupReport.Restore> restoreRemote(@RequestBody Map<String, Object> body) {
        String key = text(body, "key");
        if (key == null || key.isBlank()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "请选择要恢复的备份包");
        }
        return ApiResponse.success("恢复完成", backupService.restoreRemote(
                text(body, "accountRef"), key, selectionOf(body)));
    }

    // ------------------------------------------------------------------ 周期

    @GetMapping("/schedule")
    public ApiResponse<BackupScheduleView> schedule() {
        return ApiResponse.success(scheduleService.view());
    }

    @PutMapping("/schedule")
    public ApiResponse<BackupScheduleView> saveSchedule(@RequestBody BackupScheduleView request) {
        return ApiResponse.success("已保存", scheduleService.save(request));
    }

    @GetMapping("/schedule/runs")
    public ApiResponse<List<BackupRunView>> runs(@RequestParam(defaultValue = "1") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(scheduleService.runs(page, size));
    }

    /** 立即执行一次周期口径的备份（复用导出 + 上传 + 保留清理）。 */
    @PostMapping("/schedule/run-now")
    public ApiResponse<ReaderBackupReport.UploadResult> runNow() {
        return ApiResponse.success("备份已执行", scheduleService.execute("MANUAL"));
    }

    // ------------------------------------------------------------------ 兼容别名（旧前端）

    @GetMapping("/webdav/accounts")
    public ApiResponse<List<BackupAccountRef>> legacyAccounts() {
        return accounts();
    }

    @GetMapping("/webdav")
    public ApiResponse<RemotePackagePage> legacyRemote(@RequestParam(required = false) Long accountId,
                                                       @RequestParam(required = false) String prefix) {
        return ApiResponse.success(backupService.listRemote(
                accountId == null ? null : "cloud:" + accountId, prefix, 1, 100, null));
    }

    @PostMapping("/webdav/export")
    public ApiResponse<ReaderBackupReport.UploadResult> legacyUpload(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> safe = body == null ? Map.of() : body;
        Long accountId = longValue(safe.get("accountId"));
        String accountRef = text(safe, "accountRef");
        if ((accountRef == null || accountRef.isBlank()) && accountId != null) {
            accountRef = "cloud:" + accountId;
        }
        return ApiResponse.success("备份已上传", backupService.upload(accountRef, text(safe, "key"),
                null, null, null, null));
    }

    @PostMapping("/webdav/restore")
    public ApiResponse<ReaderBackupReport.Restore> legacyRestoreRemote(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> safe = body == null ? Map.of() : body;
        Long accountId = longValue(safe.get("accountId"));
        String accountRef = text(safe, "accountRef");
        if ((accountRef == null || accountRef.isBlank()) && accountId != null) {
            accountRef = "cloud:" + accountId;
        }
        return ApiResponse.success("恢复完成", backupService.restoreRemote(
                accountRef, text(safe, "key"), selectionOf(safe)));
    }

    // ------------------------------------------------------------------ 工具

    private RestoreSelection selectionOf(Map<String, Object> body) {
        Object value = body == null ? null : body.get("selection");
        if (value == null) {
            return null;
        }
        return objectMapper.convertValue(value, RestoreSelection.class);
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? null : value.toString();
    }

    private static Boolean bool(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        if (value == null) return null;
        if (value instanceof Boolean b) return b;
        return Boolean.parseBoolean(value.toString());
    }

    private static Integer intValue(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        if (value == null) return null;
        try {
            return Integer.parseInt(value.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private static Long longValue(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        try {
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            return null;
        }
    }
}
