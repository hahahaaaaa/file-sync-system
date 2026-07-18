package com.synccloud.filesync.service.emby;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.dto.*;
import com.synccloud.filesync.service.EmbyClient;
import com.synccloud.filesync.service.EmbyScrapeQueueService;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Emby 媒体库管理服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbyLibraryService {

    private final EmbyClient embyClient;
    @Lazy
    private final EmbyScrapeQueueService embyScrapeQueueService;
    private final SimpMessagingTemplate messagingTemplate;

    private final ExecutorService unscrapedScanExecutor = Executors.newFixedThreadPool(2);
    private final Map<String, AsyncUnscrapedScanContext> activeScans = new ConcurrentHashMap<>();

    @Data
    @Builder
    private static class AsyncUnscrapedScanContext {
        private String taskId;
        private List<EmbyUnscrapedItemVO> results;
        private AtomicInteger scannedCount;
        private AtomicInteger totalEstimate;
        private volatile String currentItemName;
        private volatile String status;
        private CompletableFuture<List<EmbyUnscrapedItemVO>> future;
    }

    public List<EmbyUserDTO> listUsers(String serverUrl, String apiKey) throws Exception {
        List<JsonNode> nodes = embyClient.listUsers(serverUrl, apiKey);
        List<EmbyUserDTO> out = new ArrayList<>();
        for (JsonNode n : nodes) {
            out.add(EmbyUserDTO.builder()
                    .id(text(n, "Id"))
                    .name(text(n, "Name"))
                    .build());
        }
        return out;
    }

    public List<EmbyLibraryDTO> listLibraries(String serverUrl, String apiKey, String userId) throws Exception {
        List<JsonNode> nodes = embyClient.listViews(serverUrl, apiKey, userId);
        List<EmbyLibraryDTO> out = new ArrayList<>();
        for (JsonNode n : nodes) {
            out.add(EmbyLibraryDTO.builder()
                    .id(text(n, "Id"))
                    .name(text(n, "Name"))
                    .collectionType(text(n, "CollectionType"))
                    .build());
        }
        return out;
    }

    public Page<EmbyNamePathCheckDTO> checkNameInPath(String serverUrl,
                                                      String apiKey,
                                                      String userId,
                                                      String libraryId,
                                                      String includeItemTypes,
                                                      String excludePathContains,
                                                      Boolean onlyMismatch,
                                                      int page,
                                                      int size) throws Exception {
        log.info("[名称路径校验] 开始拉取Emby条目: serverUrl={}, userId={}, libraryId={}, types={}, excludePath={}, onlyMismatch={}",
                serverUrl, userId, libraryId, includeItemTypes, excludePathContains, onlyMismatch);
        List<EmbyItemDTO> items = fetchAllItems(serverUrl, apiKey, userId, libraryId, includeItemTypes, excludePathContains);
        log.info("[名称路径校验] 拉取完成，共 {} 条，开始校验名称与路径", items.size());
        List<EmbyNamePathCheckDTO> out = new ArrayList<>(items.size());
        for (EmbyItemDTO it : items) {
            String name = it.getName() == null ? "" : it.getName();
            String path = it.getPath() == null ? "" : it.getPath();
            String first = "";
            String trimmed = name.trim();
            if (!trimmed.isEmpty()) {
                String[] parts = trimmed.split("\\s+");
                first = parts.length > 0 ? parts[0] : trimmed;
            }
            boolean match = !first.isEmpty() && !path.isEmpty() && path.toLowerCase(Locale.ROOT).contains(first.toLowerCase(Locale.ROOT));
            if (Boolean.TRUE.equals(onlyMismatch) && match) {
                continue;
            }
            out.add(EmbyNamePathCheckDTO.builder()
                    .id(it.getId())
                    .type(it.getType())
                    .name(name)
                    .nameFirstPart(first)
                    .path(path)
                    .match(match)
                    .build());
        }
        PageRequest pr = PageRequest.of(Math.max(0, page), Math.max(1, size));
        int from = (int) pr.getOffset();
        int to = Math.min(from + pr.getPageSize(), out.size());
        List<EmbyNamePathCheckDTO> content = from >= out.size() ? List.of() : out.subList(from, to);
        log.info("[名称路径校验] 完成，共 {} 条记录（onlyMismatch={} 后）", out.size(), onlyMismatch);
        return new PageImpl<>(content, pr, out.size());
    }

    public byte[] exportNamePathCheckCsv(String serverUrl,
                                         String apiKey,
                                         String userId,
                                         String libraryId,
                                         String includeItemTypes,
                                         String excludePathContains,
                                         Boolean onlyMismatch) throws Exception {
        Page<EmbyNamePathCheckDTO> page = checkNameInPath(serverUrl, apiKey, userId, libraryId, includeItemTypes, excludePathContains, onlyMismatch, 0, Integer.MAX_VALUE);
        StringBuilder sb = new StringBuilder();
        sb.append("ID,类型,名称,名称首段,路径,是否匹配,导出时间\n");
        String now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        for (EmbyNamePathCheckDTO r : page.getContent()) {
            sb.append(escapeCsv(r.getId())).append(",");
            sb.append(escapeCsv(r.getType())).append(",");
            sb.append(escapeCsv(r.getName())).append(",");
            sb.append(escapeCsv(r.getNameFirstPart())).append(",");
            sb.append(escapeCsv(r.getPath())).append(",");
            sb.append(r.isMatch() ? "是" : "否").append(",");
            sb.append(now).append("\n");
        }
        String csvWithBom = "\uFEFF" + sb;
        return csvWithBom.getBytes(StandardCharsets.UTF_8);
    }

    public int deleteItems(String serverUrl, String apiKey, List<String> itemIds) throws Exception {
        if (itemIds == null || itemIds.isEmpty()) return 0;
        log.info("删除Emby条目: serverUrl={}, count={}, ids={}", serverUrl, itemIds.size(), itemIds);
        int ok = 0;
        for (String id : itemIds) {
            if (id == null || id.isBlank()) continue;
            embyClient.deleteItem(serverUrl, apiKey, id);
            ok++;
        }
        log.info("删除Emby条目完成: 成功={}/{}", ok, itemIds.size());
        return ok;
    }

    public EmbyItemDTO scrapeWithSearchTerm(String serverUrl,
                                           String apiKey,
                                           String userId,
                                           String itemId,
                                           String searchTerm,
                                           Integer resultIndex) throws Exception {
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalArgumentException("itemId不能为空");
        }
        if (searchTerm == null || searchTerm.isBlank()) {
            throw new IllegalArgumentException("searchTerm不能为空");
        }

        JsonNode item = embyClient.getItem(serverUrl, apiKey, userId, itemId, "Path");
        EmbyItemDTO snapshot = EmbyItemDTO.builder()
                .id(text(item, "Id"))
                .name(text(item, "Name"))
                .path(text(item, "Path"))
                .type(text(item, "Type"))
                .build();
        String itemType = text(item, "Type");
        String type = mapRemoteSearchType(itemType);

        List<JsonNode> results = embyClient.remoteSearch(serverUrl, apiKey, type, searchTerm, itemId);
        if (results.isEmpty()) {
            throw new IllegalArgumentException("未找到刮削结果: " + searchTerm);
        }

        int idx = resultIndex == null ? 0 : Math.max(0, resultIndex);
        if (idx >= results.size()) {
            throw new IllegalArgumentException("刮削结果索引超出范围: " + idx);
        }

        embyClient.applyRemoteSearch(serverUrl, apiKey, itemId, results.get(idx));
        embyClient.refreshItem(serverUrl, apiKey, itemId, false);
        embyClient.getItem(serverUrl, apiKey, userId, itemId, "Path");
        return snapshot;
    }

    public List<EmbyItemDTO> fetchAllItems(String serverUrl,
                                           String apiKey,
                                           String userId,
                                           String libraryId,
                                           String includeItemTypes,
                                           String excludePathContains) throws Exception {
        int startIndex = 0;
        int limit = 1000;
        List<EmbyItemDTO> out = new ArrayList<>();
        while (true) {
            log.debug("[fetchAllItems] 拉取第 {} 批，limit={}, serverUrl={}", startIndex / limit + 1, limit, serverUrl);
            JsonNode node = embyClient.listItems(serverUrl, apiKey, userId, includeItemTypes, true, libraryId, startIndex, limit, "Path,MediaSources,OfficialRating");
            JsonNode items = node != null ? node.get("Items") : null;
            if (items == null || !items.isArray() || items.size() == 0) break;
            for (JsonNode it : items) {
                String name = text(it, "Name");
                String path = text(it, "Path");
                if (excludePathContains != null && !excludePathContains.isBlank() && path != null) {
                    if (path.contains(excludePathContains)) {
                        continue;
                    }
                }

                Long size = null;
                if (it.has("MediaSources") && it.get("MediaSources").isArray()) {
                    for (JsonNode ms : it.get("MediaSources")) {
                        if (ms.has("Size")) {
                            size = ms.get("Size").asLong(0);
                            if (size > 0) break;
                        }
                    }
                }

                out.add(EmbyItemDTO.builder()
                        .id(text(it, "Id"))
                        .name(name)
                        .path(path)
                        .type(text(it, "Type"))
                        .size(size)
                        .officialRating(text(it, "OfficialRating"))
                        .build());
            }
            startIndex += items.size();
            int total = node != null && node.has("TotalRecordCount") ? node.get("TotalRecordCount").asInt(-1) : -1;
            log.debug("[fetchAllItems] 本批获取 {} 条，累计 {} 条，总计 {}", items.size(), out.size(), total);
            if (total >= 0 && startIndex >= total) break;
        }
        log.info("[fetchAllItems] 拉取全部完成，共 {} 条（排除路径过滤后）", out.size());
        return out;
    }

    public Page<EmbyUnscrapedItemVO> getUnscrapedItems(String serverUrl,
                                                        String apiKey,
                                                        String userId,
                                                        String libraryId,
                                                        List<String> conditions,
                                                        int page,
                                                        int pageSize) throws Exception {
        List<EmbyUnscrapedItemVO> allFiltered = new ArrayList<>();

        int startIndex = 0;
        int limit = 100;
        int totalRecords = Integer.MAX_VALUE;

        while (startIndex < totalRecords) {
            JsonNode node = embyClient.listItems(serverUrl, apiKey, userId, "Movie,Series,Episode", true, libraryId, startIndex, limit, "Path");
            JsonNode items = node != null ? node.get("Items") : null;
            totalRecords = node != null && node.has("TotalRecordCount") ? node.get("TotalRecordCount").asInt(Integer.MAX_VALUE) : Integer.MAX_VALUE;

            if (items == null || !items.isArray() || items.size() == 0) break;

            for (JsonNode it : items) {
                String type = text(it, "Type");
                String itemId = text(it, "Id");
                String name = text(it, "Name");
                String path = text(it, "Path");
                if (("Movie".equalsIgnoreCase(type) || "Series".equalsIgnoreCase(type) || "Episode".equalsIgnoreCase(type)) && itemId != null) {
                    List<String> missing = evaluateMissingFields(serverUrl, apiKey, itemId, userId, conditions);
                    if (!missing.isEmpty()) {
                        String searchTerm = extractFileName(path);
                        allFiltered.add(EmbyUnscrapedItemVO.builder()
                                .id(itemId)
                                .name(name)
                                .type(type)
                                .year(null)
                                .missingFields(missing)
                                .searchTerm(searchTerm != null ? searchTerm : name)
                                .status("unscraped")
                                .build());
                    }
                }
            }

            startIndex += items.size();
            if (items.size() < limit) break;
        }

        int finalTotal = allFiltered.size();
        PageRequest pr = PageRequest.of(Math.max(0, page - 1), pageSize);
        int from = (int) pr.getOffset();
        int to = Math.min(from + pageSize, finalTotal);
        List<EmbyUnscrapedItemVO> content = from >= finalTotal ? List.of() : allFiltered.subList(from, to);
        return new PageImpl<>(content, pr, finalTotal);
    }

    public List<String> evaluateMissingFields(String serverUrl, String apiKey, String itemId, String userId, List<String> conditions) throws Exception {
        if (conditions == null || conditions.isEmpty()) return List.of();

        JsonNode meta = embyClient.getItemWithMetadata(serverUrl, apiKey, itemId, userId);
        List<String> missing = new ArrayList<>();

        for (String cond : conditions) {
            switch (cond) {
                case "overview" -> {
                    String overview = text(meta, "Overview");
                    if (overview == null || overview.isBlank()) missing.add("overview");
                }
                case "backdrop" -> {
                    boolean hasBackdrop = meta.has("BackdropImageTags") && meta.get("BackdropImageTags").isArray() && meta.get("BackdropImageTags").size() > 0;
                    if (!hasBackdrop) missing.add("backdrop");
                }
                case "poster" -> {
                    boolean hasPoster = meta.has("ImageTags") && meta.get("ImageTags").has("Primary");
                    if (!hasPoster) missing.add("poster");
                }
                case "subtitle" -> {
                    // 字幕检查需要获取MediaSources，比较耗时，暂不实现
                }
                case "name_is_filename" -> {
                    String name = text(meta, "Name");
                    String path = text(meta, "Path");
                    if (name != null && path != null) {
                        String fileName = extractFileName(path);
                        if (fileName != null && fileName.equalsIgnoreCase(name.trim())) {
                            missing.add("name_is_filename");
                        }
                    }
                }
            }
        }
        return missing;
    }

    public String extractFileName(String path) {
        if (path == null) return null;
        String s = path.replace("\\", "/");
        int idx = s.lastIndexOf('/');
        String name = idx >= 0 ? s.substring(idx + 1) : s;
        idx = name.lastIndexOf('.');
        return idx > 0 ? name.substring(0, idx) : name;
    }

    public List<Long> batchScrape(Long embyAccountId,
                                    String serverUrl,
                                    String apiKey,
                                    String userId,
                                    List<EmbyBatchScrapeRequestDTO.ScrapeItem> items,
                                    String operator) {
        log.info("批量刮削入队: embyAccountId={}, count={}, operator={}", embyAccountId, items != null ? items.size() : 0, operator);
        List<Long> historyIds = new ArrayList<>();
        for (EmbyBatchScrapeRequestDTO.ScrapeItem item : items) {
            if (item.getItemId() == null || item.getItemId().isBlank()) continue;
            if (item.getSearchTerm() == null || item.getSearchTerm().isBlank()) continue;
            var h = embyScrapeQueueService.enqueue(
                    embyAccountId, serverUrl, apiKey, userId,
                    item.getItemId(), item.getSearchTerm(), 0, operator);
            historyIds.add(h.getId());
        }
        log.info("批量刮削入队完成: 已入队={}", historyIds.size());
        return historyIds;
    }

    public int getBatchScrapeSkippedCount(List<EmbyBatchScrapeRequestDTO.ScrapeItem> items) {
        int skipped = 0;
        for (EmbyBatchScrapeRequestDTO.ScrapeItem item : items) {
            if (item.getItemId() == null || item.getItemId().isBlank() || item.getSearchTerm() == null || item.getSearchTerm().isBlank()) {
                skipped++;
            }
        }
        return skipped;
    }

    public String startUnscrapedScan(String serverUrl, String apiKey, String userId,
                                      String libraryId, List<String> conditions) {
        String taskId = UUID.randomUUID().toString();
        log.info("开始异步扫描未刮削条目: taskId={}, serverUrl={}, libraryId={}, conditions={}", taskId, serverUrl, libraryId, conditions);

        AsyncUnscrapedScanContext context = AsyncUnscrapedScanContext.builder()
                .taskId(taskId)
                .results(new ArrayList<>())
                .scannedCount(new AtomicInteger(0))
                .totalEstimate(new AtomicInteger(0))
                .status("SCANNING")
                .future(new CompletableFuture<>())
                .build();

        activeScans.put(taskId, context);

        unscrapedScanExecutor.submit(() -> {
            try {
                int startIndex = 0;
                int limit = 100;

                while (true) {
                    JsonNode node = embyClient.listItems(serverUrl, apiKey, userId,
                            "Movie,Series,Episode", true, libraryId, startIndex, limit, "Path");
                    JsonNode items = node != null ? node.get("Items") : null;

                    if (context.getTotalEstimate().get() == 0 && node != null && node.has("TotalRecordCount")) {
                        context.getTotalEstimate().set(node.get("TotalRecordCount").asInt(Integer.MAX_VALUE));
                    }

                    if (items == null || !items.isArray() || items.size() == 0) break;

                    for (JsonNode it : items) {
                        String type = text(it, "Type");
                        String itemId = text(it, "Id");
                        String name = text(it, "Name");
                        String path = text(it, "Path");

                        context.setCurrentItemName(name);

                        if (("Movie".equalsIgnoreCase(type) || "Series".equalsIgnoreCase(type)
                                || "Episode".equalsIgnoreCase(type)) && itemId != null) {
                            List<String> missing = evaluateMissingFields(serverUrl, apiKey, itemId, userId, conditions);
                            if (!missing.isEmpty()) {
                                String searchTerm = extractFileName(path);
                                synchronized (context.getResults()) {
                                    context.getResults().add(EmbyUnscrapedItemVO.builder()
                                            .id(itemId)
                                            .name(name)
                                            .type(type)
                                            .year(null)
                                            .missingFields(missing)
                                            .searchTerm(searchTerm != null ? searchTerm : name)
                                            .status("unscraped")
                                            .build());
                                }
                            }
                        }

                        context.getScannedCount().incrementAndGet();
                    }

                    if (context.getScannedCount().get() % 50 == 0) {
                        broadcastProgress(context);
                    }

                    startIndex += items.size();
                    if (items.size() < limit) break;
                }

                context.setStatus("COMPLETED");
                log.info("异步扫描未刮削条目完成: taskId={}, found={}", taskId, context.getResults().size());
                broadcastProgress(context);
                context.getFuture().complete(new ArrayList<>(context.getResults()));

            } catch (Exception e) {
                log.error("异步扫描失败: {}", e.getMessage(), e);
                context.setStatus("FAILED");
                broadcastProgress(context);
                context.getFuture().completeExceptionally(e);
            } finally {
                activeScans.remove(taskId);
            }
        });

        return taskId;
    }

    @Scheduled(fixedDelay = 600_000)
    public void cleanupStaleActiveScans() {
        activeScans.entrySet().removeIf(entry -> {
            AsyncUnscrapedScanContext ctx = entry.getValue();
            if (ctx.getFuture() != null && ctx.getFuture().isDone()) {
                log.debug("清理已完成的扫描上下文: taskId={}", entry.getKey());
                return true;
            }
            return false;
        });
    }

    private void broadcastProgress(AsyncUnscrapedScanContext context) {
        int scanned = context.getScannedCount().get();
        int total = context.getTotalEstimate().get();
        double percent = total > 0 ? (scanned * 100.0 / total) : 0;

        EmbyUnscrapedProgressDTO progress = EmbyUnscrapedProgressDTO.builder()
                .taskId(context.getTaskId())
                .scannedCount(scanned)
                .totalEstimate(total)
                .currentItemName(context.getCurrentItemName())
                .status(context.getStatus())
                .progressPercent(percent)
                .results(context.getStatus().equals("COMPLETED") ? context.getResults() : null)
                .build();

        messagingTemplate.convertAndSend("/topic/emby-unscraped-progress", progress);
    }

    public CompletableFuture<List<EmbyUnscrapedItemVO>> getScanResult(String taskId) {
        AsyncUnscrapedScanContext context = activeScans.get(taskId);
        if (context != null) {
            return context.getFuture();
        }
        return CompletableFuture.completedFuture(List.of());
    }

    public String text(JsonNode node, String field) {
        if (node == null || field == null) return null;
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) return null;
        return v.asText();
    }

    private String escapeCsv(String v) {
        if (v == null) return "";
        String escaped = v.replace("\"", "\"\"");
        return "\"" + escaped + "\"";
    }

    private String mapRemoteSearchType(String itemType) {
        if (itemType == null || itemType.isBlank()) return "Movie";
        String t = itemType.trim();
        if ("Movie".equalsIgnoreCase(t)) return "Movie";
        if ("Series".equalsIgnoreCase(t)) return "Series";
        if ("Episode".equalsIgnoreCase(t)) return "Episode";
        if ("MusicVideo".equalsIgnoreCase(t)) return "MusicVideo";
        return "Movie";
    }
}
