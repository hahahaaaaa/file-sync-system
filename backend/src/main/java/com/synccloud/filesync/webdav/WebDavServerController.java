package com.synccloud.filesync.webdav;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.config.WebDavProperties;
import com.synccloud.filesync.service.DirectoryCacheService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * WebDAV 服务端控制器
 * 处理 PROPFIND/GET/HEAD/PUT/MKCOL/DELETE/MOVE/COPY/OPTIONS 请求
 *
 * 资源树:
 * /webdav/local/...   - 本地文件系统
 * /webdav/cloud115/... - 115 网盘
 */
@Slf4j
@Controller
@RequestMapping("/webdav")
@RequiredArgsConstructor
public class WebDavServerController {

    private final WebDavProperties webDavProperties;
    private final SyncProperties syncProperties;
    private final Cloud115ApiClient cloud115ApiClient;
    private final DirectoryCacheService directoryCacheService;

    private static final int SC_MULTI_STATUS = 207;
    private static final DateTimeFormatter DAV_DATE_FORMAT =
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'")
                    .withZone(ZoneId.of("GMT"));

    @RequestMapping(value = "/**")
    public void handleWebDav(HttpServletRequest request, HttpServletResponse response) throws Exception {
        if (!webDavProperties.isEnabled()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        String method = request.getMethod();
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();

        // Strip context path if present (e.g., /api)
        String resourcePath = path;
        if (contextPath != null && !contextPath.isEmpty() && resourcePath.startsWith(contextPath)) {
            resourcePath = resourcePath.substring(contextPath.length());
        }

        // Compute dynamic DAV prefix based on reverse-proxy headers or request URI
        String davPrefix = "/webdav";
        String forwardedPrefix = request.getHeader("X-Forwarded-Prefix");
        if (forwardedPrefix != null && !forwardedPrefix.isEmpty()) {
            davPrefix = forwardedPrefix;
        } else {
            int webdavIndex = path.indexOf("/webdav");
            if (webdavIndex >= 0) {
                davPrefix = path.substring(0, webdavIndex + 7);
            }
        }

        // Strip /webdav prefix
        if (resourcePath.startsWith("/webdav")) {
            resourcePath = resourcePath.substring(7);
        }
        if (resourcePath.isEmpty()) resourcePath = "/";

        // URL-decode path segments (e.g., %E4%BA%91%E4%B8%8B%E8%BD%BD -> 云下载)
        resourcePath = java.net.URLDecoder.decode(resourcePath, StandardCharsets.UTF_8);

        log.debug("WebDAV {} {}", method, resourcePath);

        switch (method) {
            case "OPTIONS" -> handleOptions(request, response);
            case "PROPFIND" -> handlePropfind(resourcePath, davPrefix, request, response);
            case "HEAD" -> handleHead(resourcePath, request, response);
            case "GET" -> handleGet(resourcePath, request, response);
            case "PUT" -> handlePut(resourcePath, request, response);
            case "MKCOL" -> handleMkcol(resourcePath, request, response);
            case "DELETE" -> handleDelete(resourcePath, request, response);
            case "MOVE" -> handleMove(resourcePath, request, response);
            case "COPY" -> handleCopy(resourcePath, request, response);
            default -> response.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
        }
    }

    private void handleOptions(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("DAV", "1, 2");
        response.setHeader("Allow", "OPTIONS, GET, HEAD, PUT, DELETE, MKCOL, COPY, MOVE, PROPFIND");
        response.setHeader("MS-Author-Via", "DAV");
        response.setStatus(HttpServletResponse.SC_OK);
    }

    // ==================== PROPFIND ====================

    private void handlePropfind(String resourcePath, String davPrefix, HttpServletRequest request, HttpServletResponse response) throws Exception {
        if (resourcePath.equals("/") || resourcePath.isEmpty()) {
            // Root: list available mounts
            sendPropfindRoot(response, davPrefix);
            return;
        }

        String[] parts = resourcePath.split("/", 3);
        String mount = parts[1];

        switch (mount) {
            case "local" -> {
                String localPath = parts.length > 2 ? "/" + parts[2] : "/";
                sendPropfindLocal(localPath, response, davPrefix);
            }
            case "cloud115" -> {
                String cloudPath = parts.length > 2 ? "/" + parts[2] : "/";
                sendPropfindCloud(cloudPath, response, davPrefix);
            }
            default -> response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private void sendPropfindRoot(HttpServletResponse response, String davPrefix) throws IOException {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        xml.append("<D:multistatus xmlns:D=\"DAV:\">\n");
        var now = java.time.Instant.now();
        xml.append(davEntry(davPrefix + "/", true, 0, now, ""));
        xml.append(davEntry(davPrefix + "/local/", true, 0, now, "local"));
        xml.append(davEntry(davPrefix + "/cloud115/", true, 0, now, "cloud115"));
        xml.append("</D:multistatus>");

        response.setStatus(SC_MULTI_STATUS);
        response.setContentType("application/xml; charset=utf-8");
        response.getWriter().write(xml.toString());
    }

    private Path resolveLocalPath(Path basePath, String localPath) {
        if (localPath.equals("/")) return basePath;
        String rel = localPath.startsWith("/") ? localPath.substring(1) : localPath;
        return basePath.resolve(rel).normalize();
    }

    private void sendPropfindLocal(String localPath, HttpServletResponse response, String davPrefix) throws IOException {
        Path basePath = Paths.get(syncProperties.getLocalBasePath()).toAbsolutePath().normalize();
        Path targetPath = resolveLocalPath(basePath, localPath);

        if (!targetPath.startsWith(basePath)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        if (!Files.exists(targetPath)) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        xml.append("<D:multistatus xmlns:D=\"DAV:\">\n");

        if (Files.isDirectory(targetPath)) {
            // Directory entry (ensure trailing slash)
            String dirHref = (davPrefix + "/local" + localPath).replaceAll("/+$", "") + "/";
            String dirDisplayName = localPath.equals("/") ? "" : targetPath.getFileName().toString();
            xml.append(davEntry(dirHref, true, 0, java.time.Instant.now(), dirDisplayName));

            // List children
            try (var stream = Files.list(targetPath)) {
                var children = stream.toList();
                for (Path child : children) {
                    String childName = child.getFileName().toString();
                    String childPath = localPath.endsWith("/") ? localPath + childName : localPath + "/" + childName;
                    boolean isDir = Files.isDirectory(child);
                    long size = isDir ? 0 : Files.size(child);
                    var lastMod = Files.getLastModifiedTime(child).toInstant();
                    String childHref = davPrefix + "/local" + childPath + (isDir ? "/" : "");
                    xml.append(davEntry(childHref, isDir, size, lastMod, childName));
                }
            }
        } else {
            long size = Files.size(targetPath);
            var lastMod = Files.getLastModifiedTime(targetPath).toInstant();
            xml.append(davEntry(davPrefix + "/local" + localPath, false, size, lastMod, targetPath.getFileName().toString()));
        }

        xml.append("</D:multistatus>");

        response.setStatus(SC_MULTI_STATUS);
        response.setContentType("application/xml; charset=utf-8");
        response.getWriter().write(xml.toString());
    }

    private void sendPropfindCloud(String cloudPath, HttpServletResponse response, String davPrefix) throws Exception {
        // Resolve directory path to ID
        String dirId = directoryCacheService.getDirectoryId(cloudPath);

        if (dirId == null) {
            // Try to get file info directly (might be a file)
            try {
                String filePath = cloudPath.replaceAll("/+$", "");
                Map<String, Object> fileInfo = cloud115ApiClient.getFileInfoByPath(filePath);
                if (fileInfo != null && !fileInfo.isEmpty()) {
                    String fileName = (String) fileInfo.get("file_name");
                    Long fileSize = ((Number) fileInfo.getOrDefault("size_byte", 0L)).longValue();
                    xmlFileEntry(response, davPrefix + "/cloud115" + cloudPath, fileName, fileSize, null);
                    return;
                }
            } catch (Exception ignored) {
            }
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        List<Map<String, Object>> files = cloud115ApiClient.getFileList(dirId, 1000, 0, null);

        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        xml.append("<D:multistatus xmlns:D=\"DAV:\">\n");

        // Directory itself (ensure trailing slash)
        String dirHref = (davPrefix + "/cloud115" + cloudPath).replaceAll("/+$", "") + "/";
        String dirDisplayName = cloudPath.equals("/") ? "" : Paths.get(cloudPath).getFileName().toString();
        xml.append(davEntry(dirHref, true, 0, java.time.Instant.now(), dirDisplayName));

        for (Map<String, Object> file : files) {
            boolean isDir = "0".equals(file.get("fc"));
            String fileName = (String) file.getOrDefault("fn", "unknown");
            Long fileSize = 0L;
            Object fsObj = file.get("fs");
            if (fsObj instanceof Number) fileSize = ((Number) fsObj).longValue();
            else if (fsObj instanceof String) fileSize = Long.parseLong((String) fsObj);

            String childPath = cloudPath.endsWith("/") ? cloudPath + fileName : cloudPath + "/" + fileName;
            String childHref = davPrefix + "/cloud115" + childPath + (isDir ? "/" : "");
            xml.append(davEntry(childHref, isDir, fileSize, null, fileName));
        }

        xml.append("</D:multistatus>");

        response.setStatus(SC_MULTI_STATUS);
        response.setContentType("application/xml; charset=utf-8");
        response.getWriter().write(xml.toString());
    }

    private String davEntry(String href, boolean isDir, long size, java.time.Instant lastMod, String displayName) {
        StringBuilder sb = new StringBuilder();
        sb.append("  <D:response>\n");
        sb.append("    <D:href>").append(encodeXml(href)).append("</D:href>\n");
        sb.append("    <D:propstat>\n");
        sb.append("      <D:prop>\n");
        if (isDir) {
            sb.append("        <D:resourcetype><D:collection/></D:resourcetype>\n");
        } else {
            sb.append("        <D:resourcetype/>\n");
        }
        sb.append("        <D:getcontentlength>").append(size).append("</D:getcontentlength>\n");
        if (displayName != null) {
            sb.append("        <D:displayname>").append(encodeXml(displayName)).append("</D:displayname>\n");
        }
        if (lastMod != null) {
            sb.append("        <D:getlastmodified>").append(DAV_DATE_FORMAT.format(lastMod)).append("</D:getlastmodified>\n");
        }
        sb.append("      </D:prop>\n");
        sb.append("      <D:status>HTTP/1.1 200 OK</D:status>\n");
        sb.append("    </D:propstat>\n");
        sb.append("  </D:response>\n");
        return sb.toString();
    }

    private void xmlFileEntry(HttpServletResponse response, String href, String name, long size, java.time.Instant lastMod) throws IOException {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        xml.append("<D:multistatus xmlns:D=\"DAV:\">\n");
        xml.append(davEntry(href, false, size, lastMod, name));
        xml.append("</D:multistatus>");
        response.setStatus(SC_MULTI_STATUS);
        response.setContentType("application/xml; charset=utf-8");
        response.getWriter().write(xml.toString());
    }

    // ==================== GET / HEAD ====================

    private void handleGet(String resourcePath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        if (resourcePath.equals("/") || resourcePath.isEmpty()) {
            response.setContentType("text/html; charset=utf-8");
            response.getWriter().write("<html><body><ul><li><a href='/webdav/local/'>local</a></li><li><a href='/webdav/cloud115/'>cloud115</a></li></ul></body></html>");
            return;
        }

        String[] parts = resourcePath.split("/", 3);
        if (parts.length < 2 || parts[1].isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        String mount = parts[1];
        String subPath = parts.length > 2 ? "/" + parts[2] : "/";

        switch (mount) {
            case "local" -> handleGetLocal(subPath, request, response);
            case "cloud115" -> handleGetCloud(subPath, request, response);
            default -> response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private void handleHead(String resourcePath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        handleGet(resourcePath, request, response);
    }

    private void handleGetLocal(String localPath, HttpServletRequest request, HttpServletResponse response) throws IOException {
        Path basePath = Paths.get(syncProperties.getLocalBasePath()).toAbsolutePath().normalize();
        Path targetPath = resolveLocalPath(basePath, localPath);

        if (!targetPath.startsWith(basePath) || !Files.exists(targetPath)) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        if (Files.isDirectory(targetPath)) {
            response.setContentType("text/html; charset=utf-8");
            response.getWriter().write("<html><body><h1>Directory listing not supported via GET</h1></body></html>");
            return;
        }

        long size = Files.size(targetPath);
        String contentType = Files.probeContentType(targetPath);
        if (contentType == null) contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;

        response.setContentType(contentType);
        response.setContentLengthLong(size);
        response.setHeader("Content-Disposition", "attachment; filename=\"" + encodeHeader(targetPath.getFileName().toString()) + "\"");

        try (InputStream in = Files.newInputStream(targetPath);
             OutputStream out = response.getOutputStream()) {
            in.transferTo(out);
        }
    }

    private void handleGetCloud(String cloudPath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        // Get file info
        Map<String, Object> fileInfo = cloud115ApiClient.getFileInfoByPath(cloudPath);
        if (fileInfo == null || fileInfo.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        String pickCode = (String) fileInfo.get("pick_code");
        if (pickCode == null || pickCode.isBlank()) {
            // It's a directory
            response.setContentType("text/html; charset=utf-8");
            response.getWriter().write("<html><body><h1>Directory listing not supported via GET</h1></body></html>");
            return;
        }

        String fileName = (String) fileInfo.getOrDefault("file_name", "download");
        Long fileSize = ((Number) fileInfo.getOrDefault("size_byte", 0L)).longValue();

        response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        response.setContentLengthLong(fileSize);
        response.setHeader("Content-Disposition", "attachment; filename=\"" + encodeHeader(fileName) + "\"");

        try (InputStream in = cloud115ApiClient.getDownloadStream(pickCode);
             OutputStream out = response.getOutputStream()) {
            in.transferTo(out);
        }
    }

    // ==================== PUT ====================

    private void handlePut(String resourcePath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        String[] parts = resourcePath.split("/", 3);
        if (parts.length < 3 || parts[1].isEmpty()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        String mount = parts[1];
        String subPath = "/" + parts[2];

        switch (mount) {
            case "local" -> handlePutLocal(subPath, request, response);
            case "cloud115" -> handlePutCloud(subPath, request, response);
            default -> response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private void handlePutLocal(String localPath, HttpServletRequest request, HttpServletResponse response) throws IOException {
        Path basePath = Paths.get(syncProperties.getLocalBasePath()).toAbsolutePath().normalize();
        Path targetPath = resolveLocalPath(basePath, localPath);

        if (!targetPath.startsWith(basePath)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            log.warn("WebDAV PUT 本地文件被拒绝（路径越界）: {}", localPath);
            return;
        }

        Files.createDirectories(targetPath.getParent());
        try (InputStream in = request.getInputStream()) {
            Files.copy(in, targetPath, StandardCopyOption.REPLACE_EXISTING);
        }
        log.info("WebDAV PUT 上传本地文件: {}", localPath);
        response.setStatus(HttpServletResponse.SC_CREATED);
    }

    private void handlePutCloud(String cloudPath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        // Get parent directory ID
        String parentPath = cloudPath.substring(0, cloudPath.lastIndexOf('/'));
        if (parentPath.isEmpty()) parentPath = "/";

        String parentDirId = directoryCacheService.getDirectoryId(parentPath);
        if (parentDirId == null) {
            log.warn("WebDAV PUT 云端文件上传失败，父目录不存在: {}", cloudPath);
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        String fileName = cloudPath.substring(cloudPath.lastIndexOf('/') + 1);

        // Save to temp file
        Path tempFile = Files.createTempFile("webdav-upload-", fileName);
        try {
            try (InputStream in = request.getInputStream()) {
                Files.copy(in, tempFile, StandardCopyOption.REPLACE_EXISTING);
            }

            cloud115ApiClient.uploadFile(tempFile, parentDirId, null);
            log.info("WebDAV PUT 上传云端文件: {} -> 目录ID: {}", cloudPath, parentDirId);
            response.setStatus(HttpServletResponse.SC_CREATED);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    // ==================== MKCOL ====================

    private void handleMkcol(String resourcePath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        String[] parts = resourcePath.split("/", 3);
        if (parts.length < 3 || parts[1].isEmpty()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        String mount = parts[1];
        String subPath = "/" + parts[2];

        switch (mount) {
            case "local" -> {
                Path basePath = Paths.get(syncProperties.getLocalBasePath()).toAbsolutePath().normalize();
                Path targetPath = resolveLocalPath(basePath, subPath);
                if (!targetPath.startsWith(basePath)) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
                Files.createDirectories(targetPath);
                log.info("WebDAV MKCOL 创建本地目录: {}", subPath);
                response.setStatus(HttpServletResponse.SC_CREATED);
            }
            case "cloud115" -> {
                String parentPath = subPath.substring(0, subPath.lastIndexOf('/'));
                if (parentPath.isEmpty()) parentPath = "/";
                String dirName = subPath.substring(subPath.lastIndexOf('/') + 1);

                String parentDirId = directoryCacheService.getDirectoryId(parentPath);
                if (parentDirId == null) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }

                cloud115ApiClient.createDirectory(parentDirId, dirName);
                log.info("WebDAV MKCOL 创建云端目录: {} -> 目录ID: {}", subPath, parentDirId);
                response.setStatus(HttpServletResponse.SC_CREATED);
            }
            default -> response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    // ==================== DELETE ====================

    private void handleDelete(String resourcePath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        String[] parts = resourcePath.split("/", 3);
        if (parts.length < 3 || parts[1].isEmpty()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        String mount = parts[1];
        String subPath = "/" + parts[2];

        switch (mount) {
            case "local" -> {
                Path basePath = Paths.get(syncProperties.getLocalBasePath()).toAbsolutePath().normalize();
                Path targetPath = resolveLocalPath(basePath, subPath);
                if (!targetPath.startsWith(basePath)) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
                if (Files.isDirectory(targetPath)) {
                    Files.walk(targetPath)
                            .sorted((a, b) -> b.compareTo(a))
                            .forEach(p -> { try { Files.delete(p); } catch (IOException e) { log.warn("WebDAV DELETE 删除失败: {}", p, e); }});
                } else {
                    Files.deleteIfExists(targetPath);
                }
                log.info("WebDAV DELETE 删除本地文件/目录: {}", subPath);
                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
            }
            case "cloud115" -> {
                Map<String, Object> fileInfo = cloud115ApiClient.getFileInfoByPath(subPath);
                if (fileInfo == null || fileInfo.isEmpty()) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }
                String fid = (String) fileInfo.get("fid");
                if (fid == null) fid = (String) fileInfo.get("cid");
                if (fid != null) {
                    cloud115ApiClient.deleteFiles(List.of(fid));
                }
                log.info("WebDAV DELETE 删除云端文件: {}, fid={}", subPath, fid);
                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
            }
            default -> response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    // ==================== MOVE ====================

    private void handleMove(String resourcePath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        String destHeader = request.getHeader("Destination");
        if (destHeader == null) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        // Parse destination URL to get path
        String destPath = destHeader;
        int davIndex = destPath.indexOf("/webdav");
        if (davIndex >= 0) {
            destPath = destPath.substring(davIndex + 7);
        }
        if (destPath.isEmpty()) destPath = "/";

        String[] parts = resourcePath.split("/", 3);
        String[] destParts = destPath.split("/", 3);

        if (parts.length < 3 || destParts.length < 3) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        String mount = parts[1];
        String subPath = "/" + parts[2];
        String destMount = destParts[1];
        String destSubPath = "/" + destParts[2];

        if (!mount.equals(destMount)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        switch (mount) {
            case "local" -> {
                Path basePath = Paths.get(syncProperties.getLocalBasePath()).toAbsolutePath().normalize();
                Path srcPath = resolveLocalPath(basePath, subPath);
                Path dstPath = resolveLocalPath(basePath, destSubPath);
                if (!srcPath.startsWith(basePath) || !dstPath.startsWith(basePath)) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
                Files.createDirectories(dstPath.getParent());
                Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING);
                log.info("WebDAV MOVE 本地: {} -> {}", subPath, destSubPath);
                response.setStatus(HttpServletResponse.SC_CREATED);
            }
            case "cloud115" -> {
                Map<String, Object> fileInfo = cloud115ApiClient.getFileInfoByPath(subPath);
                if (fileInfo == null || fileInfo.isEmpty()) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }
                String fid = (String) fileInfo.get("fid");
                if (fid == null) fid = (String) fileInfo.get("cid");

                String destParentPath = destSubPath.substring(0, destSubPath.lastIndexOf('/'));
                if (destParentPath.isEmpty()) destParentPath = "/";
                String destDirId = directoryCacheService.getDirectoryId(destParentPath);
                if (destDirId == null) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }

                if (fid != null) {
                    cloud115ApiClient.moveFiles(List.of(fid), destDirId);
                    // Rename if name changed
                    String newName = destSubPath.substring(destSubPath.lastIndexOf('/') + 1);
                    String oldName = (String) fileInfo.get("file_name");
                    if (!newName.equals(oldName)) {
                        cloud115ApiClient.renameFile(fid, newName);
                    }
                }
                log.info("WebDAV MOVE 云端: {} -> {}, fid={}", subPath, destSubPath, fid);
                response.setStatus(HttpServletResponse.SC_CREATED);
            }
            default -> response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    // ==================== COPY ====================

    private void handleCopy(String resourcePath, HttpServletRequest request, HttpServletResponse response) throws Exception {
        String destHeader = request.getHeader("Destination");
        if (destHeader == null) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        String destPath = destHeader;
        if (destPath.contains("/webdav/")) {
            destPath = destPath.substring(destPath.indexOf("/webdav/") + 8);
        }

        String[] parts = resourcePath.split("/", 3);
        String[] destParts = destPath.split("/", 3);

        if (parts.length < 3 || destParts.length < 3) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        String mount = parts[1];
        String subPath = "/" + parts[2];
        String destMount = destParts[1];
        String destSubPath = "/" + destParts[2];

        if (!mount.equals(destMount)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        switch (mount) {
            case "local" -> {
                Path basePath = Paths.get(syncProperties.getLocalBasePath()).toAbsolutePath().normalize();
                Path srcPath = resolveLocalPath(basePath, subPath);
                Path dstPath = resolveLocalPath(basePath, destSubPath);
                if (!srcPath.startsWith(basePath) || !dstPath.startsWith(basePath)) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
                Files.createDirectories(dstPath.getParent());
                if (Files.isDirectory(srcPath)) {
                    copyDirectory(srcPath, dstPath);
                } else {
                    Files.copy(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING);
                }
                log.info("WebDAV COPY 本地: {} -> {}", subPath, destSubPath);
                response.setStatus(HttpServletResponse.SC_CREATED);
            }
            case "cloud115" -> {
                Map<String, Object> fileInfo = cloud115ApiClient.getFileInfoByPath(subPath);
                if (fileInfo == null || fileInfo.isEmpty()) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }
                String fid = (String) fileInfo.get("fid");
                if (fid == null) fid = (String) fileInfo.get("cid");

                String destParentPath = destSubPath.substring(0, destSubPath.lastIndexOf('/'));
                if (destParentPath.isEmpty()) destParentPath = "/";
                String destDirId = directoryCacheService.getDirectoryId(destParentPath);
                if (destDirId == null) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }

                if (fid != null) {
                    cloud115ApiClient.copyFiles(List.of(fid), destDirId);
                }
                log.info("WebDAV COPY 云端: {} -> {}, fid={}", subPath, destSubPath, fid);
                response.setStatus(HttpServletResponse.SC_CREATED);
            }
            default -> response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private void copyDirectory(Path source, Path target) throws IOException {
        Files.walk(source).forEach(src -> {
            try {
                Path dest = target.resolve(source.relativize(src));
                if (Files.isDirectory(src)) {
                    Files.createDirectories(dest);
                } else {
                    Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                log.warn("复制失败: {}", src, e);
            }
        });
    }

    // ==================== Utilities ====================

    private String encodeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private String encodeHeader(String s) {
        if (s == null) return "";
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
