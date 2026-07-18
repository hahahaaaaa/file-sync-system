package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.storage.StorageProvider;
import com.synccloud.filesync.util.RateLimitedInputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class BaiduPanUploadService {
    private static final int DEFAULT_SLICE_SIZE_BYTES = 4 * 1024 * 1024;
    private static final int SLICE_MD5_BYTES = 256 * 1024;

    private final BaiduPanApiClient apiClient;
    private final OAuthService oAuthService;
    private final ObjectMapper objectMapper;

    public void upload(Path localFile, String remotePath, Long uploadSpeedLimitKBps, Long accountId) throws Exception {
        if (localFile == null) throw new IllegalArgumentException("localFile为空");
        if (remotePath == null || remotePath.isBlank()) throw new IllegalArgumentException("remotePath为空");
        if (!Files.exists(localFile)) throw new java.nio.file.NoSuchFileException(localFile.toString());

        long size = Files.size(localFile);
        String normalizedRemotePath = normalizeBaiduPath(remotePath);

        UploadPlan plan = computeUploadPlan(localFile, size);
        PrecreateResult pre = precreate(normalizedRemotePath, size, plan.blockList, plan.contentMd5, plan.sliceMd5, accountId);

        String uploadId = pre.uploadId;
        if (uploadId == null || uploadId.isBlank()) {
            throw new BusinessException("百度网盘预上传失败: uploadid为空");
        }

        String uploadHost = resolveUploadHost(normalizedRemotePath, uploadId, accountId);
        for (int i = 0; i < plan.blockList.size(); i++) {
            uploadPart(uploadHost, normalizedRemotePath, uploadId, i, localFile, (long) i * DEFAULT_SLICE_SIZE_BYTES, sliceLength(size, i), uploadSpeedLimitKBps, accountId);
        }

        createFile(normalizedRemotePath, size, uploadId, plan.blockList, accountId);
    }

    private long sliceLength(long fileSize, int index) {
        long start = (long) index * DEFAULT_SLICE_SIZE_BYTES;
        long remain = fileSize - start;
        return Math.min(DEFAULT_SLICE_SIZE_BYTES, Math.max(0, remain));
    }

    private PrecreateResult precreate(String remotePath, long size, List<String> blockList, String contentMd5, String sliceMd5, Long accountId) throws Exception {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("path", remotePath);
        form.put("size", String.valueOf(size));
        form.put("isdir", "0");
        form.put("autoinit", "1");
        form.put("rtype", "3");
        form.put("block_list", objectMapper.writeValueAsString(blockList));
        if (contentMd5 != null && !contentMd5.isBlank()) form.put("content-md5", contentMd5);
        if (sliceMd5 != null && !sliceMd5.isBlank()) form.put("slice-md5", sliceMd5);

        JsonNode json = apiClient.xpanFilePost("precreate", null, form, accountId);
        String uploadId = json.has("uploadid") ? json.get("uploadid").asText() : null;
        int returnType = json.has("return_type") ? json.get("return_type").asInt(0) : 0;
        return new PrecreateResult(uploadId, returnType);
    }

    private void createFile(String remotePath, long size, String uploadId, List<String> blockList, Long accountId) throws Exception {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("path", remotePath);
        form.put("size", String.valueOf(size));
        form.put("isdir", "0");
        form.put("uploadid", uploadId);
        form.put("rtype", "3");
        form.put("block_list", objectMapper.writeValueAsString(blockList));
        apiClient.xpanFilePost("create", null, form, accountId);
    }

    private String resolveUploadHost(String path, String uploadId, Long accountId) throws Exception {
        try {
            JsonNode json = apiClient.pcsLocateUpload(path, uploadId, accountId);
            if (json != null) {
                JsonNode host = json.has("host") ? json.get("host") : (json.has("host_list") ? json.get("host_list") : null);
                if (host != null && host.isArray() && host.size() > 0) {
                    String h = host.get(0).asText();
                    if (h != null && !h.isBlank()) {
                        return normalizeHost(h.trim());
                    }
                }
                if (json.has("host") && json.get("host").isTextual()) {
                    return normalizeHost(json.get("host").asText().trim());
                }
            }
        } catch (Exception ignored) {
        }
        return "c.pcs.baidu.com";
    }

    private void uploadPart(
            String uploadHost,
            String remotePath,
            String uploadId,
            int partSeq,
            Path localFile,
            long offset,
            long length,
            Long uploadSpeedLimitKBps,
            Long accountId
    ) throws Exception {
        if (length <= 0) return;
        OAuthToken token = getToken(accountId);

        String host = normalizeHost(uploadHost);
        String url = "https://" + host + "/rest/2.0/pcs/superfile2?method=upload"
                + "&access_token=" + URLEncoder.encode(token.getAccessToken(), StandardCharsets.UTF_8)
                + "&type=tmpfile"
                + "&path=" + URLEncoder.encode(remotePath, StandardCharsets.UTF_8)
                + "&uploadid=" + URLEncoder.encode(uploadId, StandardCharsets.UTF_8)
                + "&partseq=" + partSeq;

        String boundary = "----filesync-" + System.currentTimeMillis() + "-" + partSeq;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(600000);
        conn.setRequestProperty("User-Agent", "pan.baidu.com");
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        conn.setRequestProperty("Connection", "keep-alive");

        String fileName = localFile.getFileName().toString();
        String prefix = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n";
        String suffix = "\r\n--" + boundary + "--\r\n";
        byte[] prefixBytes = prefix.getBytes(StandardCharsets.UTF_8);
        byte[] suffixBytes = suffix.getBytes(StandardCharsets.UTF_8);
        long contentLength = prefixBytes.length + length + suffixBytes.length;
        conn.setFixedLengthStreamingMode(contentLength);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(prefixBytes);

            try (FileChannel channel = FileChannel.open(localFile, StandardOpenOption.READ)) {
                channel.position(offset);
                InputStream sliceStream = new FileChannelSliceInputStream(channel, length);
                InputStream buffered = new BufferedInputStream(sliceStream, 64 * 1024);
                InputStream limited = (uploadSpeedLimitKBps != null && uploadSpeedLimitKBps > 0)
                        ? new RateLimitedInputStream(buffered, uploadSpeedLimitKBps * 1024, null)
                        : buffered;
                byte[] buf = new byte[64 * 1024];
                int len;
                while ((len = limited.read(buf)) != -1) {
                    os.write(buf, 0, len);
                }
            }
            os.write(suffixBytes);
            os.flush();
        }

        int code = conn.getResponseCode();
        String body = null;
        try (InputStream is = code == 200 ? conn.getInputStream() : conn.getErrorStream()) {
            if (is != null) {
                body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) {
        }
        if (code != 200) {
            String trimmed = body != null ? body.trim() : "";
            if (trimmed.length() > 800) trimmed = trimmed.substring(0, 800) + "...";
            throw new BusinessException("百度网盘分片上传失败: HTTP " + code + (trimmed.isBlank() ? "" : ("，响应: " + trimmed)));
        }
        if (body != null && !body.isBlank()) {
            JsonNode json = objectMapper.readTree(body);
            if (json.has("errno") && json.get("errno").asInt() != 0) {
                int errno = json.get("errno").asInt();
                String msg = json.has("errmsg") ? json.get("errmsg").asText() : ("errno=" + errno);
                throw new BusinessException("百度网盘分片上传错误: " + msg + " (errno=" + errno + ")");
            }
            if (json.has("error_code") && json.get("error_code").asInt() != 0) {
                int err = json.get("error_code").asInt();
                String msg = json.has("error_msg") ? json.get("error_msg").asText() : ("error_code=" + err);
                throw new BusinessException("百度网盘分片上传错误: " + msg + " (error_code=" + err + ")");
            }
        }
    }

    private OAuthToken getToken(Long accountId) {
        if (accountId != null && accountId > 0) {
            return oAuthService.getToken(String.valueOf(accountId))
                    .orElseThrow(() -> new BusinessException("指定的百度网盘账号不存在: " + accountId));
        }
        return oAuthService.getActiveToken(StorageProvider.BAIDU_PAN)
                .orElseThrow(() -> new BusinessException("没有可用的百度网盘授权账号"));
    }

    private UploadPlan computeUploadPlan(Path file, long size) throws Exception {
        MessageDigest full = MessageDigest.getInstance("MD5");
        MessageDigest slice = MessageDigest.getInstance("MD5");
        List<String> blocks = new ArrayList<>();

        long remainingForSlice = SLICE_MD5_BYTES;
        try (InputStream is = new BufferedInputStream(Files.newInputStream(file), 64 * 1024)) {
            byte[] buf = new byte[64 * 1024];
            byte[] sliceBuf = new byte[DEFAULT_SLICE_SIZE_BYTES];
            int slicePos = 0;
            int read;
            while ((read = is.read(buf)) != -1) {
                full.update(buf, 0, read);
                if (remainingForSlice > 0) {
                    int c = (int) Math.min(remainingForSlice, read);
                    slice.update(buf, 0, c);
                    remainingForSlice -= c;
                }

                int offset = 0;
                while (offset < read) {
                    int can = Math.min(DEFAULT_SLICE_SIZE_BYTES - slicePos, read - offset);
                    System.arraycopy(buf, offset, sliceBuf, slicePos, can);
                    slicePos += can;
                    offset += can;
                    if (slicePos == DEFAULT_SLICE_SIZE_BYTES) {
                        blocks.add(md5Hex(sliceBuf, 0, slicePos));
                        slicePos = 0;
                    }
                }
            }
            if (slicePos > 0) {
                blocks.add(md5Hex(sliceBuf, 0, slicePos));
            }
        }

        String contentMd5 = hex(full.digest());
        String sliceMd5 = hex(slice.digest());
        if (size == 0 && blocks.isEmpty()) {
            blocks.add(md5Hex(new byte[0], 0, 0));
        }
        return new UploadPlan(blocks, contentMd5, sliceMd5);
    }

    private static String md5Hex(byte[] bytes, int off, int len) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        md.update(bytes, off, len);
        return hex(md.digest());
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private String normalizeBaiduPath(String path) {
        String p = path.trim();
        if (!p.startsWith("/")) p = "/" + p;
        if (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    private String normalizeHost(String host) {
        String h = host;
        if (h.startsWith("https://")) h = h.substring("https://".length());
        if (h.startsWith("http://")) h = h.substring("http://".length());
        int slash = h.indexOf('/');
        if (slash > 0) h = h.substring(0, slash);
        return h;
    }

    private record UploadPlan(List<String> blockList, String contentMd5, String sliceMd5) {
    }

    private record PrecreateResult(String uploadId, int returnType) {
    }

    private static class FileChannelSliceInputStream extends InputStream {
        private final FileChannel channel;
        private long remaining;
        private final ByteBuffer one = ByteBuffer.allocate(1);

        private FileChannelSliceInputStream(FileChannel channel, long remaining) {
            this.channel = channel;
            this.remaining = remaining;
        }

        @Override
        public int read() throws java.io.IOException {
            if (remaining <= 0) return -1;
            one.clear();
            int n = channel.read(one);
            if (n <= 0) return -1;
            remaining -= n;
            one.flip();
            return one.get() & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws java.io.IOException {
            if (remaining <= 0) return -1;
            int toRead = (int) Math.min(len, remaining);
            ByteBuffer bb = ByteBuffer.wrap(b, off, toRead);
            int n = channel.read(bb);
            if (n <= 0) return -1;
            remaining -= n;
            return n;
        }
    }
}
