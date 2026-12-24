package com.synccloud.filesync.client.cloud115;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.PutObjectRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.UploadResultDTO;
import com.synccloud.filesync.util.RateLimitedInputStream;
import com.synccloud.filesync.util.io.ProgressTrackingInputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * 115网盘文件上传客户端
 * 负责文件上传、OSS直传、签名
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Cloud115UploadClient {

    private final Cloud115BaseClient baseClient;
    private final ObjectMapper objectMapper;

    /**
     * 上传文件
     */
    public String uploadFile(Path filePath, String targetDirectoryId, Consumer<Long> progressCallback) throws Exception {
        return uploadFile(filePath, targetDirectoryId, progressCallback, null, null);
    }

    /**
     * 上传文件（支持速度限制）
     */
    public String uploadFile(Path filePath, String targetDirectoryId, Consumer<Long> progressCallback, Long speedLimitKBps) throws Exception {
        return uploadFile(filePath, targetDirectoryId, progressCallback, speedLimitKBps, null);
    }

    /**
     * 上传文件（支持速度限制和断点续传）
     */
    public String uploadFile(Path filePath, String targetDirectoryId, Consumer<Long> progressCallback,
                             Long speedLimitKBps, String resumePickCode) throws Exception {
        return uploadFile(filePath, targetDirectoryId, progressCallback, speedLimitKBps, resumePickCode, null);
    }

    /**
     * 上传文件（指定账号）：targetAccountId 为空时沿用当前激活账号。
     * 备份等「按账号隔离」的链路必须显式传入，避免写到激活账号的网盘。
     */
    public String uploadFile(Path filePath, String targetDirectoryId, Consumer<Long> progressCallback,
                             Long speedLimitKBps, String resumePickCode, String targetAccountId) throws Exception {
        log.info("开始上传文件: {} -> 目录ID:{}, 速度限制: {}KB/s, 断点续传: {}",
                filePath, targetDirectoryId, speedLimitKBps != null ? speedLimitKBps : "无限制",
                resumePickCode != null ? "是" : "否");

        if (!Files.exists(filePath)) {
            throw new FileNotFoundException("文件不存在: " + filePath);
        }

        String fileName = filePath.getFileName().toString();
        long fileSize = Files.size(filePath);

        // 计算文件SHA1
        String sha1 = calculateSHA1(filePath);
        log.debug("文件SHA1: {}", sha1);

        String target = "U_1_" + (targetDirectoryId != null ? targetDirectoryId : "0");

        // Step 1: 如果提供了resumePickCode，使用断点续传接口
        JsonNode initResponse;
        if (resumePickCode != null && !resumePickCode.isEmpty()) {
            log.info("使用断点续传接口: pick_code={}", resumePickCode);
            initResponse = resumeUpload(fileSize, target, sha1, resumePickCode, targetAccountId);
        } else {
            Map<String, String> initData = new HashMap<>();
            initData.put("file_name", fileName);
            initData.put("file_size", String.valueOf(fileSize));
            initData.put("target", target);
            initData.put("fileid", sha1);

            log.info("上传初始化参数: file_name={}, file_size={}, target={}", fileName, fileSize, initData.get("target"));

            initResponse = baseClient.makeApiRequest("POST", "/open/upload/init", null, initData, false, targetAccountId);
        }

        if (initResponse == null) {
            log.error("初始化上传失败");
            throw new RuntimeException("初始化上传失败");
        }

        log.info("初始化上传响应: {}", initResponse);

        // 检查API返回状态
        if (!initResponse.has("state") || !initResponse.get("state").asBoolean()) {
            String message = initResponse.has("message") ? initResponse.get("message").asText() : "上传失败";
            log.error("上传初始化失败: {}", message);
            throw new RuntimeException("上传失败: " + message);
        }

        if (!initResponse.has("data")) {
            log.error("上传初始化返回数据异常: 无data字段");
            throw new RuntimeException("上传初始化失败: 无data字段");
        }

        JsonNode uploadData = initResponse.get("data");

        // 检查是否秒传 - status=2 表示秒传成功
        if (uploadData.has("status") && uploadData.get("status").asInt() == 2) {
            log.info("文件秒传成功: {}", fileName);
            if (uploadData.has("file_id")) {
                return uploadData.get("file_id").asText();
            }
            if (uploadData.has("pick_code")) {
                return uploadData.get("pick_code").asText();
            }
            return sha1;
        }

        // status=1 非秒传，需要实际上传
        int status = uploadData.has("status") ? uploadData.get("status").asInt() : 0;
        int code = uploadData.has("code") ? uploadData.get("code").asInt() : 0;
        log.info("需要实际上传, status={}, code={}", status, code);

        String pickCode = uploadData.has("pick_code") ? uploadData.get("pick_code").asText() : null;
        String bucket = uploadData.has("bucket") ? uploadData.get("bucket").asText() : null;
        String object = uploadData.has("object") ? uploadData.get("object").asText() : null;
        JsonNode callbackNode = uploadData.has("callback") ? uploadData.get("callback") : null;

        // 检查特殊情况: status=7, code=701 表示文件已存在但SHA1不匹配
        if (status == 7 && (bucket == null || bucket.isEmpty()) && (object == null || object.isEmpty())) {
            log.warn("上传返回特殊状态: status={}, code={}, 可能是文件名冲突或需要重试", status, code);
            throw new RuntimeException("文件上传失败: 服务器返回异常状态(status=" + status + ", code=" + code + ")。可能原因: 1.文件名已存在但内容不同; 2.文件名包含特殊字符。建议先删除云端同名文件后重试。");
        }

        // 检查必要的上传参数
        if (bucket == null || bucket.isEmpty() || object == null || object.isEmpty()) {
            log.error("上传参数不完整: bucket={}, object={}", bucket, object);
            throw new RuntimeException("上传失败: 服务器未返回有效的上传参数(bucket/object为空)");
        }

        // Step 2: 获取上传凭证
        JsonNode tokenResponse = baseClient.makeApiRequest("GET", "/open/upload/get_token", null, null, false, targetAccountId);

        if (tokenResponse == null || !tokenResponse.has("data")) {
            log.error("获取上传凭证失败");
            throw new RuntimeException("获取上传凭证失败");
        }

        JsonNode tokenData = tokenResponse.get("data");
        String endpoint = tokenData.has("endpoint") ? tokenData.get("endpoint").asText() : null;
        String accessKeyId = tokenData.has("AccessKeyId") ? tokenData.get("AccessKeyId").asText() : null;
        String accessKeySecret = tokenData.has("AccessKeySecret") ? tokenData.get("AccessKeySecret").asText() : null;
        String securityToken = tokenData.has("SecurityToken") ? tokenData.get("SecurityToken").asText() : null;

        if (endpoint == null || accessKeyId == null) {
            log.error("上传凭证不完整: {}", tokenData);
            throw new RuntimeException("上传凭证不完整");
        }

        log.info("获取上传凭证成功，开始上传到OSS...");

        // Step 3: 上传到OSS
        String callbackStr = null;
        String callbackVar = null;
        if (callbackNode != null) {
            callbackStr = callbackNode.has("callback") ? callbackNode.get("callback").asText() : null;
            callbackVar = callbackNode.has("callback_var") ? callbackNode.get("callback_var").asText() : null;
        }

        boolean uploadSuccess = uploadToOss(filePath, endpoint, bucket, object,
                accessKeyId, accessKeySecret, securityToken,
                callbackStr, callbackVar, progressCallback, speedLimitKBps);

        if (uploadSuccess) {
            log.info("文件上传成功: {}", fileName);
            return pickCode != null ? pickCode : sha1;
        } else {
            throw new RuntimeException("文件上传失败");
        }
    }

    /**
     * 上传文件（返回详细信息，支持断点续传）
     */
    public UploadResultDTO uploadFileWithDetails(
            Path filePath,
            String targetDirectoryId,
            Consumer<Long> progressCallback,
            Long speedLimitKBps,
            String resumePickCode) throws Exception {

        if (!Files.exists(filePath)) {
            throw new FileNotFoundException("文件不存在: " + filePath);
        }

        String fileName = filePath.getFileName().toString();
        long fileSize = Files.size(filePath);

        // 计算文件SHA1
        String sha1 = calculateSHA1(filePath);
        log.debug("文件SHA1: {}", sha1);

        String target = "U_1_" + (targetDirectoryId != null ? targetDirectoryId : "0");

        // Step 1: 调用初始化或断点续传接口
        JsonNode initResponse;
        if (resumePickCode != null && !resumePickCode.isEmpty()) {
            log.info("使用断点续传接口: pick_code={}", resumePickCode);
            initResponse = resumeUpload(fileSize, target, sha1, resumePickCode);
        } else {
            Map<String, String> initData = new HashMap<>();
            initData.put("file_name", fileName);
            initData.put("file_size", String.valueOf(fileSize));
            initData.put("target", target);
            initData.put("fileid", sha1);

            log.info("上传初始化参数: file_name={}, file_size={}, target={}", fileName, fileSize, target);
            initResponse = baseClient.makeApiRequest("POST", "/open/upload/init", null, initData);
        }

        if (initResponse == null) {
            log.error("初始化上传失败");
            throw new RuntimeException("初始化上传失败");
        }

        log.info("初始化上传响应: {}", initResponse);

        // 检查API返回状态
        if (!initResponse.has("state") || !initResponse.get("state").asBoolean()) {
            String message = initResponse.has("message") ? initResponse.get("message").asText() : "上传失败";
            log.error("上传初始化失败: {}", message);
            throw new RuntimeException("上传失败: " + message);
        }

        if (!initResponse.has("data")) {
            log.error("上传初始化返回数据异常: 无data字段");
            throw new RuntimeException("上传初始化失败: 无data字段");
        }

        JsonNode uploadData = initResponse.get("data");

        // 构建返回结果
        UploadResultDTO.UploadResultDTOBuilder resultBuilder = UploadResultDTO.builder();

        resultBuilder.sha1(sha1);
        resultBuilder.target(target);

        if (uploadData.has("pick_code")) {
            resultBuilder.pickCode(uploadData.get("pick_code").asText());
        }
        if (uploadData.has("file_id")) {
            resultBuilder.fileId(uploadData.get("file_id").asText());
        }
        if (uploadData.has("status")) {
            resultBuilder.status(uploadData.get("status").asInt());
        }
        if (uploadData.has("bucket")) {
            resultBuilder.bucket(uploadData.get("bucket").asText());
        }
        if (uploadData.has("object")) {
            resultBuilder.object(uploadData.get("object").asText());
        }

        UploadResultDTO result = resultBuilder.build();

        // 检查是否秒传
        if (result.isQuickUpload()) {
            log.info("文件秒传成功: {}", fileName);
            return result;
        }

        // 检查是否需要上传到OSS
        if (!result.needsOssUpload()) {
            log.error("上传参数不完整: bucket={}, object={}", result.getBucket(), result.getObject());
            throw new RuntimeException("上传参数不完整");
        }

        // Step 2: 获取上传凭证
        JsonNode tokenResponse = baseClient.makeApiRequest("GET", "/open/upload/get_token", null, null);

        if (tokenResponse == null || !tokenResponse.has("data")) {
            log.error("获取上传凭证失败");
            throw new RuntimeException("获取上传凭证失败");
        }

        JsonNode tokenData = tokenResponse.get("data");
        String endpoint = tokenData.has("endpoint") ? tokenData.get("endpoint").asText() : null;
        String accessKeyId = tokenData.has("AccessKeyId") ? tokenData.get("AccessKeyId").asText() : null;
        String accessKeySecret = tokenData.has("AccessKeySecret") ? tokenData.get("AccessKeySecret").asText() : null;
        String securityToken = tokenData.has("SecurityToken") ? tokenData.get("SecurityToken").asText() : null;

        if (endpoint == null || accessKeyId == null) {
            log.error("上传凭证不完整: {}", tokenData);
            throw new RuntimeException("上传凭证不完整");
        }

        log.info("获取上传凭证成功，开始上传到OSS...");

        // Step 3: 上传到OSS
        String callbackStr = null;
        String callbackVar = null;
        if (uploadData.has("callback")) {
            JsonNode callbackNode = uploadData.get("callback");
            callbackStr = callbackNode.has("callback") ? callbackNode.get("callback").asText() : null;
            callbackVar = callbackNode.has("callback_var") ? callbackNode.get("callback_var").asText() : null;
        }

        boolean uploadSuccess = uploadToOss(filePath, endpoint, result.getBucket(), result.getObject(),
                accessKeyId, accessKeySecret, securityToken,
                callbackStr, callbackVar, progressCallback, speedLimitKBps);

        if (!uploadSuccess) {
            throw new RuntimeException("文件上传到OSS失败");
        }

        log.info("文件上传成功: {}", fileName);
        return result;
    }

    /**
     * 上传到OSS（支持速度限制）- 使用流式传输优化内存占用
     */
    private boolean uploadToOss(Path filePath, String endpoint, String bucket, String object,
                                String accessKeyId, String accessKeySecret, String securityToken,
                                String callback, String callbackVar, Consumer<Long> progressCallback, Long speedLimitKBps) throws Exception {

        long fileSize = Files.size(filePath);

        // 清理endpoint - 移除协议头
        String cleanEndpoint = endpoint;
        if (cleanEndpoint != null) {
            cleanEndpoint = cleanEndpoint.replace("http://", "").replace("https://", "");
            if (cleanEndpoint.endsWith("/")) {
                cleanEndpoint = cleanEndpoint.substring(0, cleanEndpoint.length() - 1);
            }
        }

        // 构建OSS上传URL
        String ossUrl;
        if (bucket != null && !bucket.isEmpty()) {
            ossUrl = String.format("https://%s.%s/%s", bucket, cleanEndpoint, object != null ? object : "");
        } else {
            ossUrl = String.format("https://%s/%s", cleanEndpoint, object != null ? object : "");
        }

        log.info("OSS上传URL: {}, bucket={}, endpoint={}, object={}, 文件大小: {}KB",
                ossUrl, bucket, cleanEndpoint, object, fileSize / 1024);

        String endpointUrl = cleanEndpoint;
        if (endpointUrl != null && !endpointUrl.startsWith("http")) {
            endpointUrl = "https://" + endpointUrl;
        }

        String encodedCallback = null;
        String encodedCallbackVar = null;
        if (callback != null && !callback.isEmpty()) {
            encodedCallback = normalizeAndBase64OssCallback(callback, true);
        }
        if (callbackVar != null && !callbackVar.isEmpty()) {
            encodedCallbackVar = normalizeAndBase64OssCallback(callbackVar, false);
        }

        OSS client = null;
        try (InputStream raw = Files.newInputStream(filePath)) {
            InputStream inputStream = new BufferedInputStream(raw, 64 * 1024);
            if (speedLimitKBps != null && speedLimitKBps > 0) {
                inputStream = new RateLimitedInputStream(inputStream, speedLimitKBps * 1024, progressCallback);
            } else if (progressCallback != null) {
                inputStream = new ProgressTrackingInputStream(inputStream, progressCallback);
            }

            ObjectMetadata metadata = new ObjectMetadata();
            metadata.setContentType("application/octet-stream");
            metadata.setContentLength(fileSize);
            if (encodedCallback != null && !encodedCallback.isEmpty()) {
                metadata.setHeader("x-oss-callback", encodedCallback);
            }
            if (encodedCallbackVar != null && !encodedCallbackVar.isEmpty()) {
                metadata.setHeader("x-oss-callback-var", encodedCallbackVar);
            }

            client = new OSSClientBuilder().build(endpointUrl, accessKeyId, accessKeySecret, securityToken);
            PutObjectRequest request = new PutObjectRequest(bucket, object, inputStream, metadata);
            client.putObject(request);
            log.info("OSS上传成功: {}KB", fileSize / 1024);
            return true;
        } catch (Exception e) {
            log.error("OSS上传失败", e);
            return false;
        } finally {
            if (client != null) {
                try {
                    client.shutdown();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 断点续传接口
     */
    public JsonNode resumeUpload(long fileSize, String target, String fileid, String pickCode) throws Exception {
        return resumeUpload(fileSize, target, fileid, pickCode, null);
    }

    public JsonNode resumeUpload(long fileSize, String target, String fileid, String pickCode,
                                 String targetAccountId) throws Exception {
        log.info("调用断点续传接口: fileSize={}, target={}, fileid={}, pickCode={}",
                fileSize, target, fileid, pickCode);

        Map<String, String> data = new HashMap<>();
        data.put("file_size", String.valueOf(fileSize));
        data.put("target", target);
        data.put("fileid", fileid);
        data.put("pick_code", pickCode);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/upload/resume", null, data, false, targetAccountId);

        if (response != null && response.has("state") && response.get("state").asBoolean()) {
            log.info("断点续传接口调用成功");
            return response;
        }

        log.error("断点续传接口调用失败: {}", response);
        return response;
    }

    /**
     * 计算文件SHA1
     */
    private String calculateSHA1(Path filePath) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        try (InputStream fis = Files.newInputStream(filePath)) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = fis.read(buffer)) != -1) {
                digest.update(buffer, 0, bytesRead);
            }
        }
        byte[] hashBytes = digest.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : hashBytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString().toUpperCase();
    }

    private String normalizeAndBase64OssCallback(String raw, boolean sanitizeCallbackUrl) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return trimmed;

        if (looksLikeBase64Json(trimmed)) {
            return trimmed;
        }

        String json = trimmed;
        if (sanitizeCallbackUrl && json.startsWith("{")) {
            try {
                Map<String, Object> map = objectMapper.readValue(json, Map.class);
                Object urlObj = map.get("callbackUrl");
                if (urlObj instanceof String urlStr) {
                    String cleanedUrl = urlStr.trim().replace("`", "");
                    while (cleanedUrl.endsWith("\\")) {
                        cleanedUrl = cleanedUrl.substring(0, cleanedUrl.length() - 1);
                    }
                    map.put("callbackUrl", cleanedUrl);
                    json = objectMapper.writeValueAsString(map);
                }
            } catch (Exception ignored) {
            }
        }

        return Base64.getEncoder().encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private boolean looksLikeBase64Json(String value) {
        try {
            String trimmed = value.trim();
            if (trimmed.startsWith("{")) return false;
            byte[] decoded = Base64.getDecoder().decode(trimmed);
            String decodedStr = new String(decoded, java.nio.charset.StandardCharsets.UTF_8).trim();
            return decodedStr.startsWith("{") && decodedStr.endsWith("}");
        } catch (Exception e) {
            return false;
        }
    }

    public String buildOssAuthorizationHeader(
            String method,
            String contentType,
            String rfc1123Date,
            String xOssDate,
            String securityToken,
            String encodedCallback,
            String encodedCallbackVar,
            String bucket,
            String object,
            String accessKeyId,
            String accessKeySecret) throws Exception {

        String contentMd5 = "";
        String canonicalizedOssHeaders = buildCanonicalizedOssHeaders(securityToken, encodedCallback, encodedCallbackVar, xOssDate);
        String canonicalizedResource = "/" + bucket + "/" + object;

        String stringToSign = method + "\n"
                + contentMd5 + "\n"
                + contentType + "\n"
                + rfc1123Date + "\n"
                + canonicalizedOssHeaders
                + canonicalizedResource;

        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(accessKeySecret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA1"));
        String signature = Base64.getEncoder().encodeToString(mac.doFinal(stringToSign.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return "OSS " + accessKeyId + ":" + signature;
    }

    private String buildCanonicalizedOssHeaders(String securityToken, String encodedCallback, String encodedCallbackVar, String xOssDate) {
        Map<String, String> headers = new TreeMap<>();
        if (securityToken != null && !securityToken.isEmpty()) {
            headers.put("x-oss-security-token", securityToken.trim());
        }
        if (encodedCallback != null && !encodedCallback.isEmpty()) {
            headers.put("x-oss-callback", encodedCallback);
        }
        if (encodedCallbackVar != null && !encodedCallbackVar.isEmpty()) {
            headers.put("x-oss-callback-var", encodedCallbackVar);
        }
        if (xOssDate != null && !xOssDate.isBlank()) {
            headers.put("x-oss-date", xOssDate.trim());
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            sb.append(e.getKey()).append(":").append(e.getValue()).append("\n");
        }
        return sb.toString();
    }
}
