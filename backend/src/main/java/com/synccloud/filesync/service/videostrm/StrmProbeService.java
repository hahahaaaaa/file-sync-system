package com.synccloud.filesync.service.videostrm;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.entity.VideoStrmMapping;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.model.videostrm.*;
import com.synccloud.filesync.repository.VideoStrmMappingRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.VideoStrmProbeProgressService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class StrmProbeService {
    private static final int DEFAULT_PROBE_THREADS = 2;
    private static final int MAX_PROBE_THREADS = 4;
    private static final int DEFAULT_PROBE_TIMEOUT_SECONDS = 6;
    private static final int MIN_PROBE_SAMPLE_BYTES = 256;
    private static final int DEFAULT_PROBE_SAMPLE_BYTES = 2048;
    private static final int MAX_PROBE_SAMPLE_BYTES = 8192;
    private static final int MAX_PROBE_REDIRECTS = 5;

    private final Cloud115ApiClient apiClient;
    private final VideoStrmMappingRepository mappingRepository;
    private final VideoStrmTaskRepository taskRepository;
    private final StrmHistoryService historyService;
    private final VideoStrmProperties properties;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final StrmScanner strmScanner;

    public ProbeSummary probeAndRepair(Long taskId, String operator) {
        VideoStrmTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + taskId));

        long startMs = System.currentTimeMillis();
        int page = 0;
        int size = 200;
        ProbeSummary summary = new ProbeSummary();
        try {
            while (true) {
                var p = mappingRepository.findByTaskIdAndStatus(taskId, VideoStrmMapping.Status.ACTIVE, PageRequest.of(page, size));
                if (p.isEmpty()) break;
                for (VideoStrmMapping m : p.getContent()) {
                    probeOne(task, m, operator, summary);
                }
                if (!p.hasNext()) break;
                page++;
            }
            com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus st = summary.failed > 0
                    ? com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED
                    : com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS;
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.PROBE, st,
                    task.getTaskName(),
                    null,
                    null,
                    null,
                    System.currentTimeMillis() - startMs,
                    "checked=" + summary.checked + ", ok=" + summary.ok + ", refreshed=" + summary.refreshed + ", failed=" + summary.failed,
                    null);
        } catch (Exception e) {
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.PROBE,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED,
                    task.getTaskName(),
                    null,
                    null,
                    null,
                    System.currentTimeMillis() - startMs,
                    "probe failed: " + (e.getMessage() == null ? "" : e.getMessage()),
                    null);
            throw e;
        }
        return summary;
    }

    public ProbeTwoPhaseSummary probeThenRefreshTwoPhase(Long taskId, String operator, int refreshConcurrency,
                                                         VideoStrmProbeProgressService probeProgressService) {
        VideoStrmTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + taskId));

        if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.ACCOUNT_ISSUE_PAUSE,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SKIPPED,
                    task.getTaskName(), null, null, null, 0L,
                    historyService.buildAccountIssueMessage(null, null),
                    null);
            probeProgressService.fail(taskId, "115账号异常：请在手机App完成验证/激活后继续");
            ProbeTwoPhaseSummary s = new ProbeTwoPhaseSummary();
            return s;
        }

        long startMs = System.currentTimeMillis();
        int probeThreads = effectiveProbeThreads();
        int refreshThreads = Math.max(1, refreshConcurrency);

        List<ProbeTarget> targets = new ArrayList<>();
        int page = 0;
        int size = 500;
        while (true) {
            probeProgressService.awaitIfPaused(taskId);
            var p = mappingRepository.findByTaskIdAndStatus(taskId, VideoStrmMapping.Status.ACTIVE, PageRequest.of(page, size));
            if (p.isEmpty()) break;
            for (VideoStrmMapping m : p.getContent()) {
                probeProgressService.awaitIfPaused(taskId);
                if (m == null || m.getId() == null) continue;
                targets.add(new ProbeTarget(m.getId(), m.getPickCode(), m.getVideoName(), m.getStrmPath(), m.getSha1()));
            }
            if (!p.hasNext()) break;
            page++;
        }

        ProbeTwoPhaseSummary summary = new ProbeTwoPhaseSummary();
        summary.probeThreads = probeThreads;
        summary.refreshThreads = refreshThreads;
        summary.probeTotal = targets.size();

        List<Long> toRefresh = new ArrayList<>();

        ExecutorService probePool = null;
        ExecutorService refreshPool = null;
        try {
            probeProgressService.start(taskId, task.getTaskName(), "PROBING", targets.size(), probeThreads, refreshThreads);

            probePool = Executors.newFixedThreadPool(probeThreads);
            ExecutorCompletionService<ProbeOutcome> probeCs = new ExecutorCompletionService<>(probePool);
            int submitted = 0;
            for (ProbeTarget t : targets) {
                probeProgressService.awaitIfPaused(taskId);
                if (t == null || t.mappingId() == null) continue;
                probeCs.submit(() -> probeOnly(t, taskId, probeProgressService));
                submitted++;
            }

            for (int i = 0; i < submitted; i++) {
                probeProgressService.awaitIfPaused(taskId);
                ProbeOutcome out = probeCs.take().get();
                summary.probeDone++;
                if (out.playable()) {
                    summary.probePlayable++;
                    probeProgressService.incProbePlayable(taskId);
                } else {
                    summary.probeUnplayable++;
                    probeProgressService.incProbeUnplayable(taskId);
                    if (out.needsRefresh() && out.mappingId() != null) {
                        toRefresh.add(out.mappingId());
                    }
                }
                probeProgressService.incProcessed(taskId);
            }
            probePool.shutdown();
            probePool = null;

            summary.refreshTotal = toRefresh.size();
            probeProgressService.markPhase(taskId, "REFRESHING_URL", summary.refreshTotal);

            refreshPool = Executors.newFixedThreadPool(refreshThreads);
            ExecutorCompletionService<RefreshOutcome> refreshCs = new ExecutorCompletionService<>(refreshPool);
            int refreshSubmitted = 0;
            for (Long mid : toRefresh) {
                probeProgressService.awaitIfPaused(taskId);
                refreshCs.submit(() -> refreshOne(task, mid, operator, taskId, probeProgressService));
                refreshSubmitted++;
            }

            for (int i = 0; i < refreshSubmitted; i++) {
                probeProgressService.awaitIfPaused(taskId);
                RefreshOutcome out = refreshCs.take().get();
                summary.refreshDone++;
                if (out.success()) {
                    summary.refreshOk++;
                    probeProgressService.incRefreshOk(taskId);
                } else {
                    summary.refreshFailed++;
                    probeProgressService.incRefreshFailed(taskId);
                }
                probeProgressService.incProcessed(taskId);
            }
            refreshPool.shutdown();
            refreshPool = null;

            com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus st = summary.refreshFailed > 0
                    ? com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED
                    : com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS;
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.PROBE, st,
                    task.getTaskName(),
                    null,
                    null,
                    null,
                    System.currentTimeMillis() - startMs,
                    "probeThreads=" + probeThreads
                            + ", refreshThreads=" + refreshThreads
                            + ", probeDone=" + summary.probeDone
                            + ", playable=" + summary.probePlayable
                            + ", unplayable=" + summary.probeUnplayable
                            + ", refreshDone=" + summary.refreshDone
                            + ", refreshOk=" + summary.refreshOk
                            + ", refreshFailed=" + summary.refreshFailed,
                    null);
            probeProgressService.complete(taskId);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            probeProgressService.fail(taskId, e.getMessage());
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.PROBE,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED,
                    task.getTaskName(),
                    null,
                    null,
                    null,
                    System.currentTimeMillis() - startMs,
                    "probe failed: " + (e.getMessage() == null ? "" : e.getMessage()),
                    null);
            throw new RuntimeException(e);
        } finally {
            shutdownNow(probePool);
            shutdownNow(refreshPool);
        }
        return summary;
    }

    private ProbeOutcome probeOnly(ProbeTarget t, Long taskId, VideoStrmProbeProgressService probeProgressService) {
        String fileName = t.videoName() == null || t.videoName().isBlank() ? String.valueOf(t.mappingId()) : t.videoName();
        probeProgressService.setCurrentFile(taskId, fileName);
        try {
            probeProgressService.awaitIfPaused(taskId);
            if (t.strmPath() == null || t.strmPath().isBlank()) return new ProbeOutcome(t.mappingId(), fileName, false, false);
            Path p = Paths.get(t.strmPath());
            if (!Files.exists(p)) return new ProbeOutcome(t.mappingId(), fileName, false, true);
            String url = readFirstNonBlankLine(p);
            if (url == null || url.isBlank()) return new ProbeOutcome(t.mappingId(), fileName, false, true);
            String normalizedUrl = normalizeStrmUrl(url);
            if (normalizedUrl == null || normalizedUrl.isBlank()) return new ProbeOutcome(t.mappingId(), fileName, false, true);
            if (!Objects.equals(url, normalizedUrl)) {
                try {
                    probeProgressService.awaitIfPaused(taskId);
                    Files.writeString(p, normalizedUrl + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                } catch (Exception ignored) {
                }
            }
            probeProgressService.awaitIfPaused(taskId);
            boolean ok = isPlayable(normalizedUrl);
            return new ProbeOutcome(t.mappingId(), fileName, ok, !ok);
        } catch (Exception e) {
            return new ProbeOutcome(t.mappingId(), fileName, false, true);
        }
    }

    private RefreshOutcome refreshOne(VideoStrmTask task, Long mappingId, String operator, Long taskId,
                                      VideoStrmProbeProgressService probeProgressService) {
        long startMs = System.currentTimeMillis();
        VideoStrmMapping mapping = null;
        try {
            probeProgressService.awaitIfPaused(taskId);
            mapping = mappingRepository.findById(mappingId).orElse(null);
            if (mapping == null) {
                return new RefreshOutcome(String.valueOf(mappingId), false);
            }
            String fileName = mapping.getVideoName() == null || mapping.getVideoName().isBlank() ? String.valueOf(mappingId) : mapping.getVideoName();
            probeProgressService.setCurrentFile(taskId, fileName);

            String strmPath = mapping.getStrmPath();
            if (strmPath == null || strmPath.isBlank()) {
                return new RefreshOutcome(fileName, false);
            }
            Path p = Paths.get(strmPath);
            if (p.getParent() != null) {
                Files.createDirectories(p.toAbsolutePath().normalize().getParent());
            }

            probeProgressService.awaitIfPaused(taskId);
            String playUrl = fetchPlayUrl(mapping.getPickCode(), strmScanner.getTargetAccountId(task));
            probeProgressService.awaitIfPaused(taskId);
            Files.writeString(p, playUrl + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

            mapping.setLastPlayUrlHash(sha1Hex(playUrl));
            mapping.setLastGeneratedAt(LocalDateTime.now());
            mapping.setLastError(null);
            mappingRepository.save(mapping);

            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.REFRESH_URL,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS,
                    mapping.getVideoName(), strmPath, null, null, System.currentTimeMillis() - startMs, "probe: refreshed", mapping.getSha1());
            return new RefreshOutcome(fileName, true);
        } catch (Exception e) {
            try {
                if (mapping != null) {
                    mapping.setLastError("probe refresh failed: " + e.getMessage());
                    mappingRepository.save(mapping);
                }
            } catch (Exception ignored) {
            }
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.REFRESH_URL,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED,
                    mapping != null ? mapping.getVideoName() : String.valueOf(mappingId),
                    mapping != null ? mapping.getStrmPath() : null,
                    null,
                    null,
                    System.currentTimeMillis() - startMs,
                    "probe refresh failed: " + e.getMessage(),
                    mapping != null ? mapping.getSha1() : null);
            return new RefreshOutcome(mapping != null ? mapping.getVideoName() : String.valueOf(mappingId), false);
        }
    }

    private void probeOne(VideoStrmTask task, VideoStrmMapping mapping, String operator, ProbeSummary summary) {
        String strmPath = mapping.getStrmPath();
        if (strmPath == null || strmPath.isBlank()) return;
        Path p = Paths.get(strmPath);
        if (!Files.exists(p)) return;

        String url = readFirstNonBlankLine(p);
        if (url == null || url.isBlank()) return;
        String normalizedUrl = normalizeStrmUrl(url);
        if (normalizedUrl == null || normalizedUrl.isBlank()) return;
        if (!Objects.equals(url, normalizedUrl)) {
            try {
                Files.writeString(p, normalizedUrl + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            } catch (Exception ignored) {
            }
        }

        long startMs = System.currentTimeMillis();
        boolean ok = isPlayable(normalizedUrl);
        summary.checked++;
        if (ok) {
            summary.ok++;
            return;
        }

        try {
            String playUrl = fetchPlayUrl(mapping.getPickCode(), strmScanner.getTargetAccountId(task));
            if (playUrl == null || playUrl.isBlank()) {
                throw new RuntimeException("未获取到播放地址");
            }
            String normalizedPlayUrl = normalizeStrmUrl(playUrl);
            if (normalizedPlayUrl == null || normalizedPlayUrl.isBlank()) {
                throw new RuntimeException("播放地址无效");
            }
            Files.writeString(p, normalizedPlayUrl + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

            mapping.setLastPlayUrlHash(sha1Hex(normalizedPlayUrl));
            mapping.setLastGeneratedAt(LocalDateTime.now());
            mapping.setLastError(null);
            mappingRepository.save(mapping);

            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.REFRESH_URL,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS,
                    mapping.getVideoName(), strmPath, null, null, System.currentTimeMillis() - startMs, "probe: unplayable, refreshed", mapping.getSha1());
            summary.refreshed++;
        } catch (Exception e) {
            mapping.setLastError("probe refresh failed: " + e.getMessage());
            mappingRepository.save(mapping);
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.REFRESH_URL,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED,
                    mapping.getVideoName(), strmPath, null, null, System.currentTimeMillis() - startMs, "probe refresh failed: " + e.getMessage(), mapping.getSha1());
            summary.failed++;
        }
    }

    private String readFirstNonBlankLine(Path path) {
        try (var br = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (!t.isEmpty()) return t;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    public String normalizeStrmUrl(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        t = t.replaceAll("\\s+", "");
        if (t.isEmpty()) return t;

        if ((t.startsWith("\"") && t.endsWith("\"")) ||
                (t.startsWith("'") && t.endsWith("'")) ||
                (t.startsWith("`") && t.endsWith("`"))) {
            t = t.substring(1, t.length() - 1).trim();
        }
        while (t.startsWith("`") || t.startsWith("\"") || t.startsWith("'")) {
            t = t.substring(1).trim();
        }
        while (t.endsWith("`") || t.endsWith("\"") || t.endsWith("'")) {
            t = t.substring(0, t.length() - 1).trim();
        }
        return t;
    }

    private boolean isCaptchaUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(java.util.Locale.ROOT);
        return u.contains("captcha.api.115.com") || u.contains("security_code") || u.contains("ac=security_code");
    }

    private boolean isPlayable(String url) {
        try {
            if (url == null || url.isBlank()) return false;
            if (!(url.startsWith("http://") || url.startsWith("https://"))) return false;
            if (isCaptchaUrl(url)) return false;

            int sampleBytes = effectiveProbeSampleBytes();
            ProbeHttpResponse res = fetchProbeSample(url, sampleBytes, effectiveProbeTimeout());
            int code = res.statusCode();
            if (code != 200 && code != 206) return false;

            String contentType = res.contentType() == null ? "" : res.contentType();
            String ct = contentType.toLowerCase(java.util.Locale.ROOT);
            if (ct.contains("text/html") || ct.contains("application/json") || ct.startsWith("image/")) {
                return false;
            }

            byte[] sample = res.body() == null ? new byte[0] : res.body();
            String body = new String(sample, StandardCharsets.UTF_8);
            if (url.contains("m3u8")) {
                String trimmed = body.stripLeading();
                return trimmed.startsWith("#EXTM3U");
            }

            String trimmed = body.stripLeading();
            if (trimmed.startsWith("<") || trimmed.startsWith("{") || trimmed.startsWith("[")) {
                return false;
            }
            String lower = trimmed.length() > 2048 ? trimmed.substring(0, 2048).toLowerCase(java.util.Locale.ROOT) : trimmed.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("captcha") || lower.contains("security_code") || lower.contains("verify")) {
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private ProbeHttpResponse fetchProbeSample(String rawUrl, int sampleBytes, Duration timeout) throws Exception {
        URI uri = URI.create(rawUrl);
        int timeoutMs = safeTimeoutMillis(timeout);

        for (int redirectCount = 0; redirectCount <= MAX_PROBE_REDIRECTS; redirectCount++) {
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setUseCaches(false);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/vnd.apple.mpegurl,application/x-mpegURL,text/plain,*/*");
            connection.setRequestProperty("Range", "bytes=0-" + (sampleBytes - 1));
            connection.setRequestProperty("Connection", "close");
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");

            try {
                int status = connection.getResponseCode();
                if (isRedirect(status)) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.isBlank()) {
                        return new ProbeHttpResponse(status, null, new byte[0]);
                    }
                    uri = uri.resolve(location.trim());
                    continue;
                }

                String contentType = connection.getHeaderField("Content-Type");
                byte[] body = new byte[0];
                if (status == HttpURLConnection.HTTP_OK || status == HttpURLConnection.HTTP_PARTIAL) {
                    try (InputStream in = connection.getInputStream()) {
                        body = readAtMost(in, sampleBytes);
                    }
                } else {
                    closeQuietly(connection.getErrorStream());
                }
                return new ProbeHttpResponse(status, contentType, body);
            } finally {
                connection.disconnect();
            }
        }

        return new ProbeHttpResponse(-1, null, new byte[0]);
    }

    private int safeTimeoutMillis(Duration timeout) {
        long millis = timeout == null ? Duration.ofSeconds(DEFAULT_PROBE_TIMEOUT_SECONDS).toMillis() : timeout.toMillis();
        if (millis <= 0) {
            millis = Duration.ofSeconds(DEFAULT_PROBE_TIMEOUT_SECONDS).toMillis();
        }
        return (int) Math.min(Integer.MAX_VALUE, millis);
    }

    private boolean isRedirect(int status) {
        return status == HttpURLConnection.HTTP_MOVED_PERM
                || status == HttpURLConnection.HTTP_MOVED_TEMP
                || status == HttpURLConnection.HTTP_SEE_OTHER
                || status == 307
                || status == 308;
    }

    private byte[] readAtMost(InputStream in, int maxBytes) throws Exception {
        if (in == null || maxBytes <= 0) {
            return new byte[0];
        }
        byte[] buffer = new byte[maxBytes];
        int offset = 0;
        while (offset < maxBytes) {
            int read = in.read(buffer, offset, maxBytes - offset);
            if (read < 0) break;
            if (read == 0) break;
            offset += read;
        }
        return Arrays.copyOf(buffer, offset);
    }

    private void closeQuietly(InputStream in) {
        if (in == null) return;
        try {
            in.close();
        } catch (Exception ignored) {
        }
    }

    private int effectiveProbeThreads() {
        int threads = properties != null && properties.getProbe() != null
                ? properties.getProbe().getThreads()
                : DEFAULT_PROBE_THREADS;
        if (threads <= 0) threads = DEFAULT_PROBE_THREADS;
        return Math.min(Math.max(1, threads), MAX_PROBE_THREADS);
    }

    private Duration effectiveProbeTimeout() {
        int seconds = properties != null && properties.getProbe() != null
                ? properties.getProbe().getTimeoutSeconds()
                : DEFAULT_PROBE_TIMEOUT_SECONDS;
        if (seconds <= 0) seconds = DEFAULT_PROBE_TIMEOUT_SECONDS;
        return Duration.ofSeconds(Math.min(Math.max(2, seconds), 30));
    }

    private int effectiveProbeSampleBytes() {
        int sampleBytes = properties != null && properties.getProbe() != null
                ? properties.getProbe().getSampleBytes()
                : DEFAULT_PROBE_SAMPLE_BYTES;
        if (sampleBytes <= 0) sampleBytes = DEFAULT_PROBE_SAMPLE_BYTES;
        return Math.min(Math.max(MIN_PROBE_SAMPLE_BYTES, sampleBytes), MAX_PROBE_SAMPLE_BYTES);
    }

    private void shutdownNow(ExecutorService executor) {
        if (executor != null && !executor.isShutdown()) {
            executor.shutdownNow();
        }
    }

    public String fetchPlayUrl(String pickCode, String targetAccountId) throws Exception {
        JsonNode res = apiClient.getVideoPlay(pickCode, targetAccountId);
        String raw = extractPlayUrl(res);
        String normalized = normalizeStrmUrl(raw);
        if (normalized == null || normalized.isBlank()) {
            throw new RuntimeException("未获取到有效播放地址");
        }
        if (isCaptchaUrl(normalized)) {
            throw new RuntimeException("115返回验证码链接，无法播放");
        }
        if (!(normalized.startsWith("http://") || normalized.startsWith("https://"))) {
            throw new RuntimeException("播放地址协议无效");
        }
        return normalized;
    }

    private String extractPlayUrl(JsonNode res) {
        if (res == null) return null;
        JsonNode data = res.path("data");
        JsonNode videoUrlNode = data.path("video_url");
        if (videoUrlNode.isArray() && videoUrlNode.size() > 0) {
            JsonNode first = videoUrlNode.get(0);
            if (first.isTextual()) return first.asText();
            if (first.has("url") && first.get("url").isTextual()) return first.get("url").asText();
            if (first.has("play_url") && first.get("play_url").isTextual()) return first.get("play_url").asText();
            if (first.has("m3u8") && first.get("m3u8").isTextual()) return first.get("m3u8").asText();
        }
        if (data.has("url") && data.get("url").isTextual()) return data.get("url").asText();
        if (data.has("play_url") && data.get("play_url").isTextual()) return data.get("play_url").asText();
        return null;
    }

    private String sha1Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] bytes = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private record ProbeHttpResponse(int statusCode, String contentType, byte[] body) {
    }
}
