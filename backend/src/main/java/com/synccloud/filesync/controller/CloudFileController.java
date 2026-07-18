package com.synccloud.filesync.controller;

import com.synccloud.filesync.controller.cloud.CloudFileBatchController;
import com.synccloud.filesync.controller.cloud.CloudFileDownloadController;
import com.synccloud.filesync.controller.cloud.CloudFileOperationController;
import com.synccloud.filesync.controller.cloud.CloudFileQueryController;
import com.synccloud.filesync.dto.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 云端文件管理控制器
 *
 * @deprecated 已拆分为更细粒度的控制器，请使用 {@link com.synccloud.filesync.controller.cloud} 包下的控制器：
 * <ul>
 *   <li>{@link CloudFileQueryController} — 查询：列表、搜索</li>
 *   <li>{@link CloudFileOperationController} — 操作：重命名、移动、复制、删除、上传</li>
 *   <li>{@link CloudFileBatchController} — 批量：批量重命名、回滚</li>
 *   <li>{@link CloudFileDownloadController} — 下载：单文件下载</li>
 * </ul>
 */
@Slf4j
@Deprecated
@Component
@RequiredArgsConstructor
public class CloudFileController {

    private final CloudFileQueryController queryController;
    private final CloudFileOperationController operationController;
    private final CloudFileBatchController batchController;
    private final CloudFileDownloadController downloadController;

    public ApiResponse<Map<String, Object>> listFiles(
            String cid, int limit, int offset, String type, String suffix,
            String order, int desc, boolean force) {
        return queryController.listFiles(cid, limit, offset, type, suffix, order, desc, force);
    }

    public ApiResponse<Map<String, Object>> searchFiles(
            String search_value, int limit, int offset, String cid) {
        return queryController.searchFiles(search_value, limit, offset, cid);
    }

    public ApiResponse<Boolean> upload(
            MultipartFile file, String cid, String filename, Long speedLimitKBps) {
        return operationController.upload(file, cid, filename, speedLimitKBps);
    }

    public ApiResponse<Boolean> renameFile(Map<String, String> request) {
        return operationController.renameFile(request);
    }

    public ApiResponse<Boolean> moveFiles(Map<String, Object> request) {
        return operationController.moveFiles(request);
    }

    public ApiResponse<Boolean> copyFiles(Map<String, Object> request) {
        return operationController.copyFiles(request);
    }

    public ApiResponse<Boolean> deleteFiles(Map<String, Object> request) {
        return operationController.deleteFiles(request);
    }

    public ApiResponse<Boolean> batchRename(List<Map<String, String>> items) {
        return batchController.batchRename(items);
    }

    public ApiResponse<Boolean> rollbackRename(Map<String, String> request) {
        return batchController.rollbackRename(request);
    }

    public ApiResponse<Map<String, Object>> rollbackBatch(Map<String, Object> request) {
        return batchController.rollbackBatch(request);
    }

    public void downloadSingle(Map<String, Object> request,
                               HttpServletRequest servletRequest,
                               HttpServletResponse response) {
        downloadController.downloadSingle(request, servletRequest, response);
    }

    public void downloadSingleGet(String fileId,
                                  HttpServletRequest servletRequest,
                                  HttpServletResponse response) {
        downloadController.downloadSingleGet(fileId, servletRequest, response);
    }
}
