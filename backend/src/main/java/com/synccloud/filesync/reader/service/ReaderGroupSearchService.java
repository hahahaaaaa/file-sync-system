package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.reader.dto.BookSourceValidationDTO;
import com.synccloud.filesync.reader.dto.ReaderGroupSearchResult;
import com.synccloud.filesync.reader.dto.ReaderProgressEvent;
import com.synccloud.filesync.reader.dto.ReaderSourceItemsEvent;
import com.synccloud.filesync.reader.dto.SearchItem;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.util.NovelBookKeys;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 按书源分组并发搜索的编排层。
 *
 * <p>单源搜索仍走 OnlineReadService.search；外层独立线程池按「完成顺序」收结果，
 * 每完成一个书源就回调 progress + items（SSE 增量推送），不必等整批跑完。
 * 分组内书源全部参与，不再截断到 24 个；整体预算内未完成的源标 ENGINE_TIMEOUT。</p>
 *
 * <p>不改 OnlineReadService 接口签名，也不碰 reader-engine 内核。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderGroupSearchService {

    private static final int POOL_SIZE = 12;
    private static final long DEFAULT_TIMEOUT_MS = 120_000L;
    private static final long MAX_TIMEOUT_MS = 300_000L;
    private static final String ALL = "all";

    private final BookSourceStore store;
    private final OnlineReadService onlineReadService;

    private final ExecutorService pool = Executors.newFixedThreadPool(POOL_SIZE, runnable -> {
        Thread thread = new Thread(runnable, "reader-group-search-" + System.nanoTime());
        thread.setDaemon(true);
        return thread;
    });

    /** SSE 流式请求单独用守护线程池，避免占用 Tomcat 请求线程等待整批搜索。 */
    private final ExecutorService streamPool = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "reader-group-search-stream");
        thread.setDaemon(true);
        return thread;
    });

    @PreDestroy
    public void shutdown() {
        pool.shutdownNow();
        streamPool.shutdownNow();
    }

    public ReaderGroupSearchResult search(String keyword, int page, String group,
                                          boolean dedupe, long timeoutMs) {
        return search(keyword, page, group, dedupe, timeoutMs, null, null);
    }

    /** 带逐源进度与增量结果回调；两个 consumer 均可为 null。 */
    public ReaderGroupSearchResult search(String keyword, int page, String group,
                                          boolean dedupe, long timeoutMs,
                                          Consumer<ReaderProgressEvent> progress,
                                          Consumer<ReaderSourceItemsEvent> onItems) {
        long started = System.currentTimeMillis();
        String term = keyword == null ? "" : keyword.trim();
        int safePage = Math.max(1, page);
        long budget = Math.min(MAX_TIMEOUT_MS, Math.max(1_000L,
                timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS));

        List<BookSourceRecord> targets = selectSources(group);
        if (targets.isEmpty()) {
            if (progress != null) {
                progress.accept(new ReaderProgressEvent(0, 0, 0, 0, null, "no-source", 100));
            }
            return new ReaderGroupSearchResult(term, safePage, System.currentTimeMillis() - started,
                    0, 0, 0, List.of(), List.of(),
                    List.of(new ReaderGroupSearchResult.SourceError(null, null, null,
                            "UNSUPPORTED", "没有匹配的已启用书源，请先在书源管理里开启书源")));
        }
        log.info("分组并发搜索开始 targets={} group={} keyword={}", targets.size(), group, term);

        List<Callable<Outcome>> tasks = targets.stream()
                .map(source -> (Callable<Outcome>) () -> searchOne(source, term, safePage))
                .toList();

        List<Outcome> outcomes = runTasks(tasks, targets, budget, progress, onItems);
        return aggregate(term, safePage, started, targets, outcomes, dedupe);
    }

    /** SSE 端点：在独立线程里跑，逐个源推进度与结果，最后推完整汇总。 */
    public void searchAsync(String keyword, int page, String group, boolean dedupe, long timeoutMs,
                            Consumer<ReaderProgressEvent> onProgress,
                            Consumer<ReaderSourceItemsEvent> onItems,
                            Consumer<ReaderGroupSearchResult> onResult,
                            Consumer<String> onError) {
        streamPool.submit(() -> {
            try {
                onResult.accept(search(keyword, page, group, dedupe, timeoutMs, onProgress, onItems));
            } catch (Exception e) {
                log.warn("分组搜索流式执行失败 err={}", e.getMessage());
                onError.accept(shortText(e.getMessage()));
            }
        });
    }

    /**
     * 用 CompletionService 按「完成顺序」收取结果：每完成一个源即推 progress 与该源 items，
     * 超时后取消未完成任务并补发进度事件。
     */
    private List<Outcome> runTasks(List<Callable<Outcome>> tasks, List<BookSourceRecord> targets,
                                   long budgetMs, Consumer<ReaderProgressEvent> progress,
                                   Consumer<ReaderSourceItemsEvent> onItems) {
        CompletionService<Outcome> completion = new ExecutorCompletionService<>(pool);
        Map<Future<Outcome>, BookSourceRecord> owners = new HashMap<>();
        for (int i = 0; i < tasks.size(); i++) {
            owners.put(completion.submit(tasks.get(i)), targets.get(i));
        }
        List<Future<Outcome>> futures = new ArrayList<>(owners.keySet());
        Map<Long, Outcome> byId = new HashMap<>();
        Set<Future<Outcome>> received = new HashSet<>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs);
        int total = targets.size();
        int completed = 0;
        int success = 0;
        int failed = 0;

        for (int i = 0; i < futures.size(); i++) {
            long remaining = deadline - System.nanoTime();
            Future<Outcome> future;
            try {
                future = remaining > 0
                        ? completion.poll(remaining, TimeUnit.NANOSECONDS) : null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (future == null) break;
            received.add(future);
            BookSourceRecord owner = owners.get(future);
            Outcome outcome;
            try {
                outcome = future.get(1, TimeUnit.SECONDS);
            } catch (Exception e) {
                outcome = Outcome.failed(owner, "NETWORK", shortText(e.getMessage()));
            }
            byId.put(outcome.source().getId(), outcome);
            completed++;
            if (outcome.ok()) success++; else failed++;
            emit(progress, completed, success, failed, total,
                    outcome.source().getName(), outcome.ok() ? "ok" : outcome.errorCode());
            emitItems(onItems, outcome, completed, success, failed, total);
        }

        for (Future<Outcome> future : futures) {
            if (!received.contains(future)) future.cancel(true);
        }

        List<Outcome> ordered = new ArrayList<>(total);
        for (BookSourceRecord source : targets) {
            Outcome outcome = byId.get(source.getId());
            if (outcome == null) {
                outcome = Outcome.failed(source, "ENGINE_TIMEOUT", "整体搜索预算超时，该书源已跳过");
                completed++;
                failed++;
                emit(progress, completed, success, failed, total,
                        source.getName(), "ENGINE_TIMEOUT");
            }
            ordered.add(outcome);
        }
        return ordered;
    }

    private static void emit(Consumer<ReaderProgressEvent> progress, int completed, int success,
                             int failed, int total, String current, String status) {
        if (progress == null) return;
        int percent = total <= 0 ? 100 : Math.min(100, completed * 100 / total);
        try {
            progress.accept(new ReaderProgressEvent(completed, total, success, failed, current, status, percent));
        } catch (Exception e) {
            log.debug("分组搜索进度推送失败 err={}", e.getMessage());
        }
    }

    private static void emitItems(Consumer<ReaderSourceItemsEvent> onItems, Outcome outcome,
                                  int completed, int success, int failed, int total) {
        if (onItems == null || !outcome.ok() || outcome.items().isEmpty()) return;
        int percent = total <= 0 ? 100 : Math.min(100, completed * 100 / total);
        try {
            onItems.accept(new ReaderSourceItemsEvent(
                    outcome.source().getId(), outcome.source().getName(), groupOf(outcome.source()),
                    completed, total, success, failed, percent, outcome.items()));
        } catch (Exception e) {
            log.debug("分组搜索增量结果推送失败 err={}", e.getMessage());
        }
    }

    /** 逐源隔离：任一源抛错都收敛成 Outcome.failed，不打断整批。 */
    private Outcome searchOne(BookSourceRecord source, String keyword, int page) {
        try {
            List<SearchItem> found = onlineReadService.search(keyword, page, source.getId());
            List<SearchItem> items = found == null ? List.of() : found;
            for (SearchItem item : items) {
                if (item == null) continue;
                item.setBookSourceId(source.getId());
                item.setBookSourceName(source.getName());
                item.setBookSourceGroup(groupOf(source));
                if (item.getOriginName() == null || item.getOriginName().isBlank()) {
                    item.setOriginName(source.getName());
                }
                item.setSourceHitCount(1);
                item.setAltSources(new ArrayList<>(List.of(sourceRef(source, item))));
            }
            return Outcome.ok(source, items);
        } catch (ReaderEngineException e) {
            return Outcome.failed(source, String.valueOf(e.getErrorCode()), e.getMessage());
        } catch (Exception e) {
            log.debug("分组搜索单源失败 id={} err={}", source.getId(), e.getMessage());
            return Outcome.failed(source, "NETWORK", shortText(e.getMessage()));
        }
    }

    /** 一条命中来源，供前端在详情页切换解析书源。 */
    private static Map<String, Object> sourceRef(BookSourceRecord source, SearchItem item) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("bookSourceId", source.getId());
        ref.put("bookSourceName", source.getName());
        ref.put("bookSourceGroup", groupOf(source));
        ref.put("bookUrl", item.getBookUrl());
        ref.put("origin", item.getOrigin());
        ref.put("originName", item.getOriginName());
        ref.put("name", item.getName());
        ref.put("author", item.getAuthor());
        ref.put("coverUrl", item.getCoverUrl());
        return ref;
    }

    private List<BookSourceRecord> selectSources(String group) {
        List<BookSourceRecord> all = store.listEnabledForReader();
        if (all == null || all.isEmpty()) return List.of();
        if (group == null || group.isBlank() || ALL.equalsIgnoreCase(group.trim())) return all;
        Set<String> wanted = Arrays.stream(group.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toSet());
        if (wanted.isEmpty()) return all;
        return all.stream()
                .filter(source -> wanted.contains(groupOf(source)))
                .toList();
    }

    private ReaderGroupSearchResult aggregate(String keyword, int page, long started,
                                              List<BookSourceRecord> targets,
                                              List<Outcome> outcomes, boolean dedupe) {
        List<SearchItem> flat = new ArrayList<>();
        List<ReaderGroupSearchResult.SourceError> errors = new ArrayList<>();
        Map<String, List<SearchItem>> buckets = new LinkedHashMap<>();
        Map<String, Integer> sourceCountByGroup = new LinkedHashMap<>();
        int success = 0;

        for (Outcome outcome : outcomes) {
            String groupName = groupOf(outcome.source());
            sourceCountByGroup.merge(groupName, 1, Integer::sum);
            buckets.computeIfAbsent(groupName, key -> new ArrayList<>());
            if (outcome.ok()) {
                success++;
                flat.addAll(outcome.items());
                buckets.get(groupName).addAll(outcome.items());
            } else {
                errors.add(new ReaderGroupSearchResult.SourceError(
                        outcome.source().getId(), outcome.source().getName(), groupName,
                        outcome.errorCode(), outcome.errorMessage()));
            }
        }

        List<SearchItem> resultItems = sortByRelevance(dedupe ? dedupeItems(flat) : flat, keyword);
        List<ReaderGroupSearchResult.GroupBucket> grouped = buckets.entrySet().stream()
                .map(entry -> new ReaderGroupSearchResult.GroupBucket(
                        entry.getKey(),
                        labelOf(entry.getKey()),
                        sourceCountByGroup.getOrDefault(entry.getKey(), 0),
                        entry.getValue().size(),
                        entry.getValue()))
                .toList();

        return new ReaderGroupSearchResult(keyword, page, System.currentTimeMillis() - started,
                targets.size(), success, errors.size(), resultItems, grouped, errors);
    }

    /** 完全匹配书名排第一，其次前缀匹配、包含匹配；稳定排序保留原书源顺序。 */
    static List<SearchItem> sortByRelevance(List<SearchItem> items, String keyword) {
        String key = normalize(keyword);
        if (key.isEmpty() || items == null || items.size() < 2) return items;
        List<SearchItem> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparingInt(item -> matchRank(item == null ? null : item.getName(), key)));
        return sorted;
    }

    private static int matchRank(String name, String key) {
        String normalized = normalize(name);
        if (normalized.isEmpty()) return 4;
        if (normalized.equals(key)) return 0;
        if (normalized.startsWith(key)) return 1;
        if (normalized.contains(key)) return 2;
        return 3;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /** 按书名+作者归一化去重，保留首次命中、累加命中源数并汇总全部来源供换源。 */
    private List<SearchItem> dedupeItems(List<SearchItem> flat) {
        Map<String, SearchItem> seen = new LinkedHashMap<>();
        List<SearchItem> result = new ArrayList<>();
        for (SearchItem item : flat) {
            if (item == null) continue;
            String key = NovelBookKeys.bookKey(item.getName(), item.getAuthor());
            if (key == null) {
                result.add(item);
                continue;
            }
            SearchItem existing = seen.get(key);
            if (existing == null) {
                seen.put(key, item);
                result.add(item);
                continue;
            }
            int hits = (existing.getSourceHitCount() == null ? 1 : existing.getSourceHitCount()) + 1;
            existing.setSourceHitCount(hits);
            List<Map<String, Object>> merged = existing.getAltSources() == null
                    ? new ArrayList<>() : new ArrayList<>(existing.getAltSources());
            if (item.getAltSources() != null) merged.addAll(item.getAltSources());
            existing.setAltSources(merged);
        }
        return result;
    }

    private static String groupOf(BookSourceRecord source) {
        String group = BookSourceImportService.normalizeGroup(source.getBookSourceGroup());
        return group == null ? BookSourceValidationDTO.UNGROUPED : group;
    }

    private static String labelOf(String group) {
        return BookSourceValidationDTO.UNGROUPED.equals(group) ? "未分组" : group;
    }

    private static String shortText(String value) {
        if (value == null) return "未知错误";
        return value.length() <= 160 ? value : value.substring(0, 160);
    }

    private record Outcome(BookSourceRecord source, List<SearchItem> items,
                           String errorCode, String errorMessage) {
        static Outcome ok(BookSourceRecord source, List<SearchItem> items) {
            return new Outcome(source, items, null, null);
        }

        static Outcome failed(BookSourceRecord source, String code, String message) {
            return new Outcome(source, List.of(), code, message);
        }

        boolean ok() {
            return errorCode == null;
        }
    }
}
