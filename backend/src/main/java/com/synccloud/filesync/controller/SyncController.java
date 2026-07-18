package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.FileVersion;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.scheduler.SyncSchedulerService;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.CloudSpaceService;
import com.synccloud.filesync.service.FileSyncService;
import com.synccloud.filesync.service.FileVersionService;
import com.synccloud.filesync.service.RateLimitPolicyService;
import com.synccloud.filesync.service.RateLimitService;
import com.synccloud.filesync.service.SyncTemplateService;
import com.synccloud.filesync.service.TaskPauseCoordinatorService;
import com.synccloud.filesync.service.UserService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.SchedulerException;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 同步任务控制器
 *
 * @deprecated 同步相关端点已拆分至 {@link com.synccloud.filesync.controller.sync} 包下的专用控制器
 */
@Deprecated
@Slf4j
@RestController
@RequestMapping("/sync")
@RequiredArgsConstructor
public class SyncController {

    private final FileSyncService fileSyncService;
    private final RateLimitService rateLimitService;
    private final RateLimitPolicyService rateLimitPolicyService;
    private final SyncSchedulerService syncSchedulerService;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final TaskPauseCoordinatorService taskPauseCoordinatorService;
    private final SyncTemplateService templateService;
    private final CloudSpaceService cloudSpaceService;
    private final FileVersionService fileVersionService;
    private final UserService userService;

    // ==================== 风控状态API ====================

    /**
     * 获取风控状态
     */
    @GetMapping("/rate-limit/status")
    public ApiResponse<Map<String, Object>> getRateLimitStatus(
            @RequestParam(required = false) StorageProvider provider,
            @RequestParam(required = false) String accountId,
            @RequestParam(required = false) Long cloudAccountId) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        boolean useAccountId = p == StorageProvider.CLOUD115 || p == StorageProvider.BAIDU_PAN;
        Long accId = useAccountId ? null : cloudAccountId;
        String accName = useAccountId ? accountId : null;
        return ApiResponse.success(rateLimitService.getStatus(p, accName, accId));
    }

    /**
     * 手动清除风控状态
     */
    @PostMapping("/rate-limit/clear")
    public ApiResponse<Void> clearRateLimit(
            @RequestParam(required = false) StorageProvider provider,
            @RequestParam(required = false) String accountId,
            @RequestParam(required = false) Long cloudAccountId) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        boolean useAccountId = p == StorageProvider.CLOUD115 || p == StorageProvider.BAIDU_PAN;
        Long accId = useAccountId ? null : cloudAccountId;
        String accName = useAccountId ? accountId : null;
        rateLimitService.clearRateLimit(p, accName, accId);
        return ApiResponse.success("风控状态已清除", null);
    }

    /**
     * 清除待处理请求队列
     */
    @PostMapping("/rate-limit/clear-queue")
    public ApiResponse<Integer> clearPendingQueue(
            @RequestParam(required = false) StorageProvider provider,
            @RequestParam(required = false) String accountId,
            @RequestParam(required = false) Long cloudAccountId) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        boolean useAccountId = p == StorageProvider.CLOUD115 || p == StorageProvider.BAIDU_PAN;
        Long accId = useAccountId ? null : cloudAccountId;
        String accName = useAccountId ? accountId : null;
        int count = rateLimitService.clearPendingRequests(p, accName, accId);
        return ApiResponse.success("已清除 " + count + " 个待处理请求", count);
    }

    @GetMapping("/rate-limit/policies")
    public ApiResponse<List<com.synccloud.filesync.dto.RateLimitPolicyDTO>> listRateLimitPolicies() {
        return ApiResponse.success(rateLimitPolicyService.listAll());
    }

    @PutMapping("/rate-limit/policies")
    public ApiResponse<com.synccloud.filesync.dto.RateLimitPolicyDTO> upsertRateLimitPolicy(
            @RequestBody com.synccloud.filesync.dto.RateLimitPolicyDTO dto) {
        return ApiResponse.success("保存成功", rateLimitPolicyService.upsert(dto));
    }

    // ==================== 115账号异常提示/暂停 ====================

    @GetMapping("/cloud115/issue/status")
    public ApiResponse<com.synccloud.filesync.dto.Cloud115AccountIssueStatusDTO> getCloud115IssueStatus() {
        return ApiResponse.success(cloud115AccountIssueService.getStatus());
    }

    @PostMapping("/cloud115/issue/clear")
    public ApiResponse<Void> clearCloud115Issue() {
        cloud115AccountIssueService.clear();
        taskPauseCoordinatorService.resumeAllPausedSyncTasks();
        return ApiResponse.success("已解除115账号异常状态", null);
    }

    // ==================== 文件夹下载API ====================

    /**
     * 使用文件夹pick_code直接下载整个文件夹
     * 根据API文档，文件夹也有pick_code，可以直接下载而不需要递归遍历
     */
    @PostMapping("/folder/download")
    public ApiResponse<Boolean> downloadFolder(
            @RequestParam String cloudPath,
            @RequestParam String localPath,
            @RequestParam(defaultValue = "true") boolean extract) {
        if (isWindowsClientPath(localPath)) {
            return ApiResponse.error("Windows 客户端路径不能交给后端文件夹下载接口，请使用客户端递归下载执行");
        }
        boolean success = fileSyncService.downloadFolderByPickCode(cloudPath, localPath, extract);
        return success ? ApiResponse.success("文件夹下载成功", true) : ApiResponse.error("文件夹下载失败");
    }

    private boolean isWindowsClientPath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String normalized = path.replace('/', '\\');
        return normalized.matches("^[A-Za-z]:\\\\.*")
                || normalized.startsWith("\\\\?\\")
                || normalized.startsWith("\\\\");
    }

    /**
     * 获取文件夹详情（包含pick_code）
     */
    @GetMapping("/folder/info")
    public ApiResponse<Map<String, Object>> getFolderInfo(@RequestParam String cloudPath) {
        Map<String, Object> info = fileSyncService.getFolderInfo(cloudPath);
        if (info != null) {
            return ApiResponse.success(info);
        }
        return ApiResponse.error("获取文件夹详情失败");
    }

    /**
     * 获取指定目录下的文件列表（用于文件选择）
     */
    @GetMapping("/folder/files")
    public ApiResponse<List<Map<String, Object>>> getFolderFiles(
            @RequestParam String cloudPath,
            @RequestParam(required = false) Long cloudAccountId) {
        List<Map<String, Object>> files = fileSyncService.getFolderFiles(cloudPath, cloudAccountId);
        if (files != null) {
            return ApiResponse.success(files);
        }
        return ApiResponse.error("获取文件列表失败");
    }

    @PostMapping("/selection/stats")
    public ApiResponse<Map<String, Object>> selectionStats(@RequestBody Map<String, Object> req) {
        try {
            Map<String, Object> stats = fileSyncService.computeSelectionStats(req);
            return ApiResponse.success(stats);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    // ==================== 115分类 ====================

    @GetMapping("/cloud115/categories")
    public ApiResponse<List<Map<String, Object>>> getCloud115Categories() {
        List<Map<String, Object>> categories = new java.util.ArrayList<>();
        categories.add(Map.of("code", "1", "name", "文档"));
        categories.add(Map.of("code", "2", "name", "图片"));
        categories.add(Map.of("code", "3", "name", "音乐"));
        categories.add(Map.of("code", "4", "name", "视频"));
        categories.add(Map.of("code", "5", "name", "压缩包"));
        categories.add(Map.of("code", "6", "name", "应用"));
        categories.add(Map.of("code", "7", "name", "书籍"));
        return ApiResponse.success(categories);
    }

    // ==================== 同步模板 ====================

    @GetMapping("/templates")
    public ApiResponse<List<com.synccloud.filesync.dto.SyncTemplateDTO>> listTemplates() {
        return ApiResponse.success(templateService.listAll());
    }

    @PostMapping("/templates")
    public ApiResponse<com.synccloud.filesync.dto.SyncTemplateDTO> createTemplate(
            @RequestBody com.synccloud.filesync.dto.SyncTemplateDTO dto) {
        return ApiResponse.success("创建成功", templateService.createTemplate(dto));
    }

    @PostMapping("/templates/from-task/{taskId}")
    public ApiResponse<com.synccloud.filesync.dto.SyncTemplateDTO> createTemplateFromTask(
            @PathVariable Long taskId) {
        return ApiResponse.success("创建成功", templateService.createFromTask(taskId));
    }

    @PostMapping("/templates/{id}/create-task")
    public ApiResponse<SyncTask> createTaskFromTemplate(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, String> variables) {
        SyncTask task = templateService.createTaskFromTemplate(id, variables != null ? variables : Map.of());
        try {
            if (task.isEnabled()) {
                syncSchedulerService.scheduleTask(task);
            }
        } catch (SchedulerException e) {
            log.warn("同步任务调度失败: {}", e.getMessage());
        }
        return ApiResponse.success("创建成功", task);
    }

    @DeleteMapping("/templates/{id}")
    public ApiResponse<Void> deleteTemplate(@PathVariable Long id) {
        templateService.deleteTemplate(id);
        return ApiResponse.success("删除成功", null);
    }

    // ==================== 网盘空间监控 ====================

    @GetMapping("/space-info")
    public ApiResponse<com.synccloud.filesync.dto.CloudSpaceInfo> getSpaceInfo(
            @RequestParam StorageProvider provider,
            @RequestParam String accountId) {
        return ApiResponse.success(cloudSpaceService.getSpaceInfo(provider, accountId));
    }

    @GetMapping("/space-info/all")
    public ApiResponse<List<com.synccloud.filesync.dto.CloudSpaceInfo>> getAllSpaceInfo() {
        return ApiResponse.success(cloudSpaceService.getAllSpaceInfo());
    }

    @GetMapping("/space-info/warnings")
    public ApiResponse<List<com.synccloud.filesync.dto.CloudSpaceInfo>> getSpaceWarnings(
            @RequestParam(defaultValue = "90") double threshold) {
        return ApiResponse.success(cloudSpaceService.getSpaceWarnings(threshold));
    }

    // ==================== 文件版本管理 ====================

    @GetMapping("/versions")
    public ApiResponse<List<com.synccloud.filesync.entity.FileVersion>> getFileVersions(
            @RequestParam String fileId,
            @RequestParam(required = false) String source) {
        return ApiResponse.success(fileVersionService.getVersions(fileId, source));
    }

    @GetMapping("/versions/latest")
    public ApiResponse<com.synccloud.filesync.entity.FileVersion> getLatestVersion(
            @RequestParam String fileId,
            @RequestParam String source) {
        FileVersion version = fileVersionService.getLatestVersion(fileId, source);
        return version != null ? ApiResponse.success(version) : ApiResponse.error("版本不存在");
    }

    @GetMapping("/versions/{versionId}")
    public ApiResponse<com.synccloud.filesync.entity.FileVersion> getVersion(
            @PathVariable Long versionId) {
        return fileVersionService.getVersionById(versionId)
                .map(ApiResponse::success)
                .orElse(ApiResponse.error("版本不存在"));
    }

    @GetMapping("/versions/count")
    public ApiResponse<Long> getVersionCount(@RequestParam String fileId) {
        return ApiResponse.success(fileVersionService.getVersionCount(fileId));
    }

    // ==================== 用户认证 ====================

    @PostMapping("/auth/login")
    public ApiResponse<Map<String, Object>> login(@RequestBody Map<String, String> req) {
        String username = req.get("username");
        String password = req.get("password");
        if (username == null || password == null) {
            return ApiResponse.error("用户名和密码不能为空");
        }
        if (userService.authenticate(username, password)) {
            var user = userService.findByUsername(username).orElseThrow();
            log.info("用户登录成功: {}", username);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("userId", user.getId());
            result.put("username", user.getUsername());
            result.put("role", user.getRole().name());
            return ApiResponse.success("登录成功", result);
        }
        log.warn("用户登录失败: {}", username);
        return ApiResponse.error("用户名或密码错误");
    }

    @PostMapping("/auth/register")
    public ApiResponse<Map<String, Object>> register(@RequestBody Map<String, String> req) {
        String username = req.get("username");
        String password = req.get("password");
        String roleStr = req.get("role");
        if (username == null || password == null || username.isBlank() || password.isBlank()) {
            return ApiResponse.error("用户名和密码不能为空");
        }
        com.synccloud.filesync.entity.User.Role role = roleStr != null
                ? com.synccloud.filesync.entity.User.Role.valueOf(roleStr)
                : com.synccloud.filesync.entity.User.Role.USER;
        var user = userService.createUser(username, password, role);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("userId", user.getId());
        result.put("username", user.getUsername());
        result.put("role", user.getRole().name());
        return ApiResponse.success("注册成功", result);
    }

    @PostMapping("/auth/change-password")
    public ApiResponse<Void> changePassword(@RequestBody Map<String, String> req) {
        Long userId = Long.parseLong(req.get("userId"));
        String oldPassword = req.get("oldPassword");
        String newPassword = req.get("newPassword");
        if (userId == null || oldPassword == null || newPassword == null) {
            return ApiResponse.error("参数不完整");
        }
        userService.changePassword(userId, oldPassword, newPassword);
        return ApiResponse.success("密码修改成功", null);
    }

    @GetMapping("/auth/users")
    public ApiResponse<List<com.synccloud.filesync.entity.User>> listUsers() {
        return ApiResponse.success(userService.listUsers());
    }

    @DeleteMapping("/auth/users/{id}")
    public ApiResponse<Void> deleteUser(@PathVariable Long id) {
        userService.deleteUser(id);
        return ApiResponse.success("删除成功", null);
    }

    @GetMapping("/auth/permissions")
    public ApiResponse<List<com.synccloud.filesync.entity.TaskPermission>> getUserPermissions(
            @RequestParam Long userId) {
        return ApiResponse.success(userService.getUserPermissions(userId));
    }

    @PostMapping("/auth/permissions/grant")
    public ApiResponse<Void> grantPermission(@RequestBody Map<String, String> req) {
        Long userId = Long.parseLong(req.get("userId"));
        Long taskId = Long.parseLong(req.get("taskId"));
        com.synccloud.filesync.entity.TaskPermission.Permission permission =
                com.synccloud.filesync.entity.TaskPermission.Permission.valueOf(req.get("permission"));
        userService.grantPermission(userId, taskId, permission);
        return ApiResponse.success("授权成功", null);
    }

    @PostMapping("/auth/permissions/revoke")
    public ApiResponse<Void> revokePermission(@RequestBody Map<String, String> req) {
        Long userId = Long.parseLong(req.get("userId"));
        Long taskId = Long.parseLong(req.get("taskId"));
        com.synccloud.filesync.entity.TaskPermission.Permission permission =
                com.synccloud.filesync.entity.TaskPermission.Permission.valueOf(req.get("permission"));
        userService.revokePermission(userId, taskId, permission);
        return ApiResponse.success("取消授权成功", null);
    }
}
