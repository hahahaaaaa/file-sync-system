package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.reader.dto.BookInfo;
import com.synccloud.filesync.reader.dto.BookSourceValidationDTO;
import com.synccloud.filesync.reader.dto.BookSourceValidationDTO.Check;
import com.synccloud.filesync.reader.dto.BookSourceValidationDTO.Item;
import com.synccloud.filesync.reader.dto.BookSourceValidationDTO.Report;
import com.synccloud.filesync.reader.dto.ChapterContent;
import com.synccloud.filesync.reader.dto.ChapterRef;
import com.synccloud.filesync.reader.dto.ReaderProgressEvent;
import com.synccloud.filesync.reader.dto.SearchItem;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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

/**
 * 书源校验：静态规则检查（离线）+ 可选在线四阶段探测（搜索 / 详情 / 目录 / 正文）。
 *
 * <p>口径：校验的是**全部书源**，不区分启用状态，也没有 200 条上限；ids 非空时只用于
 * 列表行内的单条校验。在线探测对所有书源一视同仁，未启用的书源同样发出真实请求。
 * 结果写回 crawler_book_source.status 与 last_error。</p>
 *
 * <p>逐条完成即回调 progress，供 SSE 端点渲染真实进度条。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderSourceValidationService {

    /** 在线全量校验的整体预算；超时的书源标记失败并继续给出结论，不无限等待。 */
    private static final long ONLINE_BUDGET_MS = 300_000L;

    private final BookSourceStore store;
    private final OnlineReadService onlineReadService;
    private final JdbcTemplate jdbcTemplate;
    private final ExecutorService pool = Executors.newFixedThreadPool(8, runnable -> {
        Thread thread = new Thread(runnable, "reader-source-validate");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService streamPool = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "reader-source-validate-stream");
        thread.setDaemon(true);
        return thread;
    });

    /** 兼容同步接口（POST /validate），保留 ids 单条校验能力。 */
    public Report validate(BookSourceValidationDTO.ValidateRequest request) {
        BookSourceValidationDTO.ValidateRequest req = request == null
                ? new BookSourceValidationDTO.ValidateRequest() : request;
        String keyword = req.getKeyword() == null || req.getKeyword().isBlank()
                ? "测试" : req.getKeyword().trim();
        List<Long> ids = req.getIds();
        return validate(keyword, req.isOnline(), "full".equalsIgnoreCase(req.getDepth()),
                ids == null || ids.isEmpty() ? List.of() : ids, null);
    }

    /** SSE 端点：异步跑全量校验，逐条推 progress，结束推 result。 */
    public void validateAsync(String keyword, boolean online, String depth,
                              Consumer<ReaderProgressEvent> onProgress,
                              Consumer<Report> onResult,
                              Consumer<String> onError) {
        String term = keyword == null || keyword.isBlank() ? "测试" : keyword.trim();
        boolean full = "full".equalsIgnoreCase(depth);
        streamPool.submit(() -> {
            try {
                onResult.accept(validate(term, online, full, List.of(), onProgress));
            } catch (Exception e) {
                log.warn("书源校验流式执行失败 err={}", e.getMessage());
                onError.accept(shortText(e.getMessage()));
            }
        });
    }

    public Report validate(String keyword, boolean online, boolean full, List<Long> ids,
                           Consumer<ReaderProgressEvent> progress) {
        String term = keyword == null || keyword.isBlank() ? "测试" : keyword.trim();
        List<BookSourceRecord> targets = new ArrayList<>();
        List<Item> missing = new ArrayList<>();
        if (ids == null || ids.isEmpty()) {
            // 全量：不再截断，也不按 enabled / enabled_for_reader 过滤
            List<BookSourceRecord> all = store.listAll();
            targets.addAll(all);
        } else {
            for (Long id : ids) {
                store.findById(id).ifPresentOrElse(targets::add,
                        () -> missing.add(new Item(id, "书源不存在", null, false, false, 0,
                                List.of(new Check("书源记录", false, "书源 id 不存在，可能已被删除")),
                                "书源 id 不存在，可能已被删除")));
            }
        }
        if (targets.isEmpty() && missing.isEmpty()) {
            emit(progress, 0, 0, 0, 0, null, "empty");
            return new Report(0, 0, 0, 0, online, List.of(), "书源库为空，请先导入书源");
        }

        List<Callable<Item>> tasks = targets.stream()
                .map(source -> (Callable<Item>) () -> validateOne(source, term, online, full))
                .toList();
        List<Item> items = new ArrayList<>(missing);
        items.addAll(run(tasks, targets, online, progress));

        int passed = (int) items.stream().filter(Item::ok).count();
        int skipped = (int) items.stream().filter(Item::onlineSkipped).count();
        int failed = items.size() - passed;
        writeStatuses(items);
        String note = online
                ? (full ? "在线四阶段探测已对全部书源执行" : "在线搜索探测已对全部书源执行")
                + "；校验范围不区分启用状态"
                : "当前为离线静态校验，已覆盖全部书源；需真实网络时勾选「在线校验」复跑";
        Report report = new Report(items.size(), passed, failed, skipped, online, items, note);
        log.info("书源校验完成 total={} passed={} failed={} online={} depth={}",
                items.size(), passed, failed, online, full ? "full" : "search");
        return report;
    }

    /** 按完成顺序收结果并实时推进度；离线模式顺序跑也会逐条回调。 */
    private List<Item> run(List<Callable<Item>> tasks, List<BookSourceRecord> targets,
                           boolean online, Consumer<ReaderProgressEvent> progress) {
        int total = targets.size();
        if (!online) {
            List<Item> result = new ArrayList<>();
            int success = 0;
            int failed = 0;
            for (int i = 0; i < tasks.size(); i++) {
                Item item;
                try {
                    item = tasks.get(i).call();
                } catch (Exception e) {
                    item = failedItem(targets.get(i), "校验异常: " + shortText(e.getMessage()));
                }
                result.add(item);
                if (item.ok()) success++; else failed++;
                emit(progress, i + 1, success, failed, total, item.name(), item.ok() ? "ok" : "failed");
            }
            return result;
        }

        CompletionService<Item> completion = new ExecutorCompletionService<>(pool);
        Map<Future<Item>, BookSourceRecord> owners = new HashMap<>();
        for (int i = 0; i < tasks.size(); i++) {
            owners.put(completion.submit(tasks.get(i)), targets.get(i));
        }
        List<Future<Item>> futures = new ArrayList<>(owners.keySet());
        Map<Long, Item> byId = new HashMap<>();
        Set<Future<Item>> received = new HashSet<>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ONLINE_BUDGET_MS);
        int success = 0;
        int failed = 0;

        for (int i = 0; i < futures.size(); i++) {
            long remaining = deadline - System.nanoTime();
            Future<Item> future;
            try {
                future = remaining > 0 ? completion.poll(remaining, TimeUnit.NANOSECONDS) : null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (future == null) break;
            received.add(future);
            BookSourceRecord owner = owners.get(future);
            Item item;
            try {
                item = future.get(1, TimeUnit.SECONDS);
            } catch (Exception e) {
                item = failedItem(owner, "在线校验超时或失败: " + shortText(e.getMessage()));
            }
            byId.put(owner.getId(), item);
            if (item.ok()) success++; else failed++;
            emit(progress, i + 1, success, failed, total, item.name(), item.ok() ? "ok" : "failed");
        }

        for (Future<Item> future : futures) {
            if (!received.contains(future)) future.cancel(true);
        }
        List<Item> ordered = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            BookSourceRecord source = targets.get(i);
            Item item = byId.get(source.getId());
            if (item == null) {
                item = failedItem(source, "在线校验整体预算超时，请缩小范围或稍后重试");
                failed++;
                emit(progress, i + 1, success, failed, total, source.getName(), "timeout");
            }
            ordered.add(item);
        }
        return ordered;
    }

    private Item validateOne(BookSourceRecord source, String keyword, boolean online, boolean full) {
        long start = System.currentTimeMillis();
        List<Check> checks = new ArrayList<>(BookSourceValidator.check(source));
        if (online) {
            // 单一开关口径：校验不看启用状态，所有书源都做同样的在线探测
            onlineChecks(source, keyword, full, checks);
        }
        boolean ok = BookSourceValidator.allOk(checks);
        String message = checks.stream().filter(c -> !c.ok())
                .map(c -> c.stage() + "：" + c.message())
                .findFirst().orElse(ok ? "校验通过" : "校验未通过");
        return new Item(source.getId(), source.getName(), source.getBookSourceGroup(), ok, false,
                System.currentTimeMillis() - start, checks, message);
    }

    private void onlineChecks(BookSourceRecord source, String keyword, boolean full, List<Check> checks) {
        List<SearchItem> found;
        try {
            found = onlineReadService.search(keyword, 1, source.getId());
        } catch (Exception e) {
            checks.add(new Check("在线搜索", false, "搜索失败: " + shortText(e.getMessage())));
            return;
        }
        checks.add(new Check("在线搜索", found != null && !found.isEmpty(),
                found == null || found.isEmpty() ? "无搜索结果" : "返回 " + found.size() + " 条"));
        if (!full || found == null || found.isEmpty()) return;

        SearchItem first = found.get(0);
        String bookUrl = first.getBookUrl();
        String origin = first.getOrigin() == null || first.getOrigin().isBlank()
                ? source.getBookSourceUrl() : first.getOrigin();
        if (bookUrl == null || bookUrl.isBlank()) {
            checks.add(new Check("书籍详情", false, "搜索结果缺少 bookUrl"));
            return;
        }
        BookInfo info;
        try {
            info = onlineReadService.getBookInfo(bookUrl, origin);
        } catch (Exception e) {
            checks.add(new Check("书籍详情", false, "详情失败: " + shortText(e.getMessage())));
            return;
        }
        checks.add(new Check("书籍详情", info != null, info == null ? "详情为空" : "已解析"));

        String tocUrl = info != null && info.getTocUrl() != null && !info.getTocUrl().isBlank()
                ? info.getTocUrl() : bookUrl;
        List<ChapterRef> toc;
        try {
            toc = onlineReadService.getChapterList(tocUrl);
        } catch (Exception e) {
            checks.add(new Check("章节目录", false, "目录失败: " + shortText(e.getMessage())));
            return;
        }
        checks.add(new Check("章节目录", toc != null && !toc.isEmpty(),
                toc == null || toc.isEmpty() ? "目录为空" : "返回 " + toc.size() + " 章"));
        if (toc == null || toc.isEmpty()) return;

        String chapterUrl = toc.stream()
                .filter(c -> c.getUrl() != null && !c.getUrl().isBlank()
                        && !Boolean.TRUE.equals(c.getIsVolume()))
                .map(ChapterRef::getUrl).findFirst().orElse(null);
        if (chapterUrl == null) {
            checks.add(new Check("章节正文", false, "目录中没有可用的章节 URL"));
            return;
        }
        ChapterContent content;
        try {
            content = onlineReadService.getChapterContent(chapterUrl, source.getId());
        } catch (Exception e) {
            checks.add(new Check("章节正文", false, "正文失败: " + shortText(e.getMessage())));
            return;
        }
        boolean hasContent = content != null
                && ((content.getContent() != null && !content.getContent().isBlank())
                || (content.getResourceUrl() != null && !content.getResourceUrl().isBlank()));
        checks.add(new Check("章节正文", hasContent, hasContent ? "首章可读" : "正文为空"));
    }

    /** 批量写回状态，最后一次清缓存，避免逐条 invalidate 拖慢大批量校验。 */
    private void writeStatuses(List<Item> items) {
        List<Object[]> batch = new ArrayList<>();
        for (Item item : items) {
            if (item.id() == null) continue;
            String error = item.ok() ? null : shortText(item.message());
            batch.add(new Object[]{item.ok() ? "OK" : "ERROR", error, item.id()});
        }
        if (batch.isEmpty()) return;
        try {
            jdbcTemplate.batchUpdate(
                    "UPDATE crawler_book_source SET status = ?, last_error = ? WHERE id = ?", batch);
        } catch (Exception e) {
            // 校验结论仍返回给调用方，状态写回失败不掩盖校验结果
            log.warn("书源校验状态写回失败 err={}", e.getMessage());
        }
        store.invalidate();
    }

    private static void emit(Consumer<ReaderProgressEvent> progress, int completed, int success,
                             int failed, int total, String current, String status) {
        if (progress == null) return;
        int percent = total <= 0 ? 100 : Math.min(100, completed * 100 / total);
        try {
            progress.accept(new ReaderProgressEvent(completed, total, success, failed,
                    current, status, percent));
        } catch (Exception e) {
            log.debug("书源校验进度推送失败 err={}", e.getMessage());
        }
    }

    private static Item failedItem(BookSourceRecord source, String message) {
        return new Item(source.getId(), source.getName(), source.getBookSourceGroup(), false, false, 0,
                List.of(new Check("校验执行", false, message)), message);
    }

    private static String shortText(String value) {
        if (value == null) return null;
        return value.length() <= 1024 ? value : value.substring(0, 1024);
    }

    @PreDestroy
    public void shutdown() {
        pool.shutdownNow();
        streamPool.shutdownNow();
    }
}
