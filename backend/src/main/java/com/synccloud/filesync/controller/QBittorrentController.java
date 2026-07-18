package com.synccloud.filesync.controller;

import com.synccloud.filesync.client.QBittorrentApiClient;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.QBittorrentAccount;
import com.synccloud.filesync.entity.QBittorrentExcludedTerm;
import com.synccloud.filesync.service.QBittorrentService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/qbittorrent")
@RequiredArgsConstructor
public class QBittorrentController {
    private final QBittorrentService qbittorrentService;

    @Value("${filesync.ingest.api-key:}")
    private String ingestApiKey;

    @GetMapping("/accounts")
    public ApiResponse<List<QBittorrentAccount>> getAccounts() {
        return ApiResponse.success(qbittorrentService.findAllAccounts());
    }

    @GetMapping("/accounts/{id}")
    public ApiResponse<QBittorrentAccount> getAccount(@PathVariable Long id) {
        return qbittorrentService.findAccountById(id)
                .map(ApiResponse::success)
                .orElse(ApiResponse.error("账户不存在"));
    }

    @PostMapping("/accounts")
    public ApiResponse<QBittorrentAccount> createAccount(@RequestBody QBittorrentAccount account) {
        return ApiResponse.success(qbittorrentService.saveAccount(account));
    }

    @PutMapping("/accounts/{id}")
    public ApiResponse<QBittorrentAccount> updateAccount(@PathVariable Long id, @RequestBody QBittorrentAccount account) {
        account.setId(id);
        return ApiResponse.success(qbittorrentService.saveAccount(account));
    }

    @DeleteMapping("/accounts/{id}")
    public ApiResponse<Void> deleteAccount(@PathVariable Long id) {
        qbittorrentService.deleteAccount(id);
        return ApiResponse.success(null);
    }

    @PostMapping("/accounts/{id}/test")
    public ApiResponse<Boolean> testConnection(@PathVariable Long id) {
        boolean success = qbittorrentService.testConnection(id);
        return ApiResponse.success(success);
    }

    @GetMapping("/accounts/{id}/torrents")
    public ApiResponse<List<QBittorrentApiClient.TorrentInfo>> getTorrents(@PathVariable Long id) {
        return ApiResponse.success(qbittorrentService.getTorrents(id));
    }

    @GetMapping("/accounts/{accountId}/torrents/{hash}")
    public ApiResponse<QBittorrentApiClient.TorrentInfo> getTorrent(
            @PathVariable Long accountId, @PathVariable String hash) {
        QBittorrentApiClient.TorrentInfo torrent = qbittorrentService.getTorrent(accountId, hash);
        return torrent != null ? ApiResponse.success(torrent) : ApiResponse.error("种子不存在");
    }

    @GetMapping("/accounts/{accountId}/torrents/{hash}/files")
    public ApiResponse<List<QBittorrentApiClient.TorrentFile>> getTorrentFiles(
            @PathVariable Long accountId, @PathVariable String hash) {
        return ApiResponse.success(qbittorrentService.getTorrentFiles(accountId, hash));
    }

    @PostMapping("/accounts/{id}/torrents")
    public ApiResponse<Boolean> addTorrent(
            @PathVariable Long id,
            @RequestBody Map<String, String> request) {
        String url = request.get("url");
        String savePath = request.get("savePath");
        String category = request.get("category");
        boolean success = qbittorrentService.addTorrent(id, url, savePath, category);
        return ApiResponse.success(success);
    }

    @PostMapping("/accounts/{id}/torrents/advanced")
    public ApiResponse<QBittorrentApiClient.CallResult> addTorrentAdvanced(
            @PathVariable Long id,
            @RequestBody QBittorrentApiClient.AddTorrentOptions options
    ) {
        QBittorrentApiClient.CallResult res = qbittorrentService.addTorrentAdvanced(id, options);
        if (res != null && res.isSuccess()) {
            return ApiResponse.success(res);
        }
        return ApiResponse.error(res != null ? res.getMessage() : "添加失败");
    }

    @PostMapping(value = "/accounts/{id}/torrents/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<QBittorrentApiClient.CallResult> addTorrentFromFile(
            @PathVariable Long id,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "savePath", required = false) String savePath,
            @RequestParam(value = "category", required = false) String category,
            QBittorrentApiClient.AddTorrentOptions options
    ) {
        try {
            if (file == null || file.isEmpty()) return ApiResponse.error("文件不能为空");
            byte[] bytes = file.getBytes();
            QBittorrentApiClient.CallResult res = qbittorrentService.addTorrentFromFile(id, bytes, savePath, category, options);
            if (res != null && res.isSuccess()) {
                return ApiResponse.success(res);
            }
            return ApiResponse.error(res != null ? res.getMessage() : "添加失败");
        } catch (Exception e) {
            return ApiResponse.error("读取文件失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/accounts/{accountId}/torrents/{hash}")
    public ApiResponse<Boolean> deleteTorrent(
            @PathVariable Long accountId,
            @PathVariable String hash,
            @RequestParam(defaultValue = "false") boolean deleteFiles) {
        boolean success = qbittorrentService.deleteTorrent(accountId, hash, deleteFiles);
        return ApiResponse.success(success);
    }

    @PostMapping("/accounts/{accountId}/torrents/{hash}/pause")
    public ApiResponse<Boolean> pauseTorrent(
            @PathVariable Long accountId, @PathVariable String hash) {
        return ApiResponse.success(qbittorrentService.pauseTorrent(accountId, hash));
    }

    @PostMapping("/accounts/{accountId}/torrents/{hash}/resume")
    public ApiResponse<Boolean> resumeTorrent(
            @PathVariable Long accountId, @PathVariable String hash) {
        return ApiResponse.success(qbittorrentService.resumeTorrent(accountId, hash));
    }

    @PostMapping("/accounts/{accountId}/torrents/{hash}/rename")
    public ApiResponse<Boolean> renameTorrent(
            @PathVariable Long accountId,
            @PathVariable String hash,
            @RequestBody Map<String, String> request
    ) {
        String name = request != null ? request.get("name") : null;
        boolean success = qbittorrentService.renameTorrent(accountId, hash, name);
        return ApiResponse.success(success);
    }

    @PostMapping("/accounts/{accountId}/torrents/{hash}/priority")
    public ApiResponse<Boolean> setFilePriority(
            @PathVariable Long accountId,
            @PathVariable String hash,
            @RequestBody Map<String, Object> request) {
        @SuppressWarnings("unchecked")
        List<Integer> fileIds = (List<Integer>) request.get("fileIds");
        Integer priority = (Integer) request.get("priority");
        boolean success = qbittorrentService.setFilePriority(accountId, hash, fileIds, priority);
        return ApiResponse.success(success);
    }

    @PostMapping("/accounts/{id}/process-excluded")
    public ApiResponse<Void> processExcludedTerms(@PathVariable Long id) {
        qbittorrentService.processExcludedTerms(id);
        return ApiResponse.success(null);
    }

    @GetMapping("/accounts/{id}/excluded-terms")
    public ApiResponse<List<QBittorrentExcludedTerm>> getExcludedTerms(@PathVariable Long id) {
        return ApiResponse.success(qbittorrentService.getExcludedTerms(id));
    }

    @GetMapping("/accounts/{id}/excluded-terms/export")
    public ApiResponse<List<String>> exportExcludedTerms(@PathVariable Long id) {
        return ApiResponse.success(qbittorrentService.exportExcludedTerms(id));
    }

    @PostMapping("/accounts/{id}/excluded-terms")
    public ApiResponse<QBittorrentExcludedTerm> addExcludedTerm(
            @PathVariable Long id,
            @RequestBody Map<String, String> request) {
        String term = request.get("term");
        String description = request.get("description");
        return ApiResponse.success(qbittorrentService.addExcludedTerm(id, term, description));
    }

    @DeleteMapping("/excluded-terms/{termId}")
    public ApiResponse<Void> deleteExcludedTerm(@PathVariable Long termId) {
        qbittorrentService.deleteExcludedTerm(termId);
        return ApiResponse.success(null);
    }

    @PostMapping("/accounts/{id}/excluded-terms/import")
    public ApiResponse<Void> importExcludedTerms(
            @PathVariable Long id,
            @RequestBody List<String> terms) {
        qbittorrentService.importExcludedTerms(id, terms);
        return ApiResponse.success(null);
    }

    @GetMapping("/accounts/{id}/categories")
    public ApiResponse<List<String>> getCategories(@PathVariable Long id) {
        return ApiResponse.success(qbittorrentService.getCategories(id));
    }

    @GetMapping("/accounts/{id}/preferences")
    public ApiResponse<Map<String, Object>> getPreferences(@PathVariable Long id) {
        return ApiResponse.success(qbittorrentService.getPreferences(id));
    }

    @PostMapping("/accounts/{id}/preferences")
    public ApiResponse<QBittorrentApiClient.CallResult> setPreferences(
            @PathVariable Long id,
            @RequestBody Map<String, Object> preferences
    ) {
        QBittorrentApiClient.CallResult res = qbittorrentService.setPreferences(id, preferences);
        if (res != null && res.isSuccess()) {
            return ApiResponse.success(res);
        }
        return ApiResponse.error(res != null ? res.getMessage() : "保存失败");
    }

    @GetMapping("/accounts/{id}/transfer/limits")
    public ApiResponse<Map<String, Object>> getTransferLimits(@PathVariable Long id) {
        return ApiResponse.success(qbittorrentService.getTransferLimits(id));
    }

    @PostMapping("/accounts/{id}/transfer/downloadLimit")
    public ApiResponse<QBittorrentApiClient.CallResult> setDownloadLimit(
            @PathVariable Long id,
            @RequestParam("limit") long limit
    ) {
        QBittorrentApiClient.CallResult res = qbittorrentService.setDownloadLimit(id, limit);
        if (res != null && res.isSuccess()) return ApiResponse.success(res);
        return ApiResponse.error(res != null ? res.getMessage() : "设置失败");
    }

    @PostMapping("/accounts/{id}/transfer/uploadLimit")
    public ApiResponse<QBittorrentApiClient.CallResult> setUploadLimit(
            @PathVariable Long id,
            @RequestParam("limit") long limit
    ) {
        QBittorrentApiClient.CallResult res = qbittorrentService.setUploadLimit(id, limit);
        if (res != null && res.isSuccess()) return ApiResponse.success(res);
        return ApiResponse.error(res != null ? res.getMessage() : "设置失败");
    }

    @PostMapping("/accounts/{id}/transfer/toggleSpeedLimitsMode")
    public ApiResponse<QBittorrentApiClient.CallResult> toggleSpeedLimitsMode(@PathVariable Long id) {
        QBittorrentApiClient.CallResult res = qbittorrentService.toggleSpeedLimitsMode(id);
        if (res != null && res.isSuccess()) return ApiResponse.success(res);
        return ApiResponse.error(res != null ? res.getMessage() : "切换失败");
    }

    @GetMapping("/accounts/{id}/logs/main")
    public ApiResponse<List<Map<String, Object>>> getMainLog(
            @PathVariable Long id,
            @RequestParam(value = "lastKnownId", required = false) Integer lastKnownId,
            @RequestParam(value = "normal", required = false) Boolean normal,
            @RequestParam(value = "info", required = false) Boolean info,
            @RequestParam(value = "warning", required = false) Boolean warning,
            @RequestParam(value = "critical", required = false) Boolean critical
    ) {
        return ApiResponse.success(qbittorrentService.getMainLog(id, lastKnownId, normal, info, warning, critical));
    }

    @PostMapping("/ingest/torrents")
    public ApiResponse<Boolean> ingestAddTorrent(
            @RequestBody IngestAddTorrentRequest request,
            @RequestHeader(value = "X-Api-Key", required = false) String apiKey,
            HttpServletRequest httpServletRequest
    ) {
        if (ingestApiKey != null && !ingestApiKey.isBlank()) {
            if (apiKey == null || apiKey.isBlank() || !ingestApiKey.trim().equals(apiKey.trim())) {
                return ApiResponse.error("未授权");
            }
        }
        if (request == null || request.url() == null || request.url().isBlank()) {
            return ApiResponse.error("url不能为空");
        }
        String requester = httpServletRequest != null ? httpServletRequest.getRemoteAddr() : null;
        boolean ok = qbittorrentService.ingestAddTorrent(
                request.accountId(),
                request.url(),
                request.savePath(),
                request.category(),
                request.source() != null && !request.source().isBlank() ? request.source() : "INGEST",
                requester
        );
        return ApiResponse.success(ok);
    }

    public record IngestAddTorrentRequest(Long accountId, String url, String savePath, String category, String source) {
    }
}
