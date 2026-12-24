package com.synccloud.filesync.service;

import com.synccloud.filesync.repository.NovelArticleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 存量重复整改批量执行（§B4.5）。
 *
 * <p>每组一个事务（{@link NovelDedupeService#mergeGroupNewTx}），单组失败只回滚该组并记入
 * failures，不影响其它组。默认 dry-run；只有 {@code confirm=true} 才真正删除数据。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NovelDedupeBatchService {
    /** 未显式指定 bookKeys 时，单次 confirm 执行的上限。 */
    public static final int MAX_AUTO_CONFIRM_GROUPS = 200;

    private final NovelDedupeService dedupeService;
    private final NovelArticleRepository articleRepository;

    /**
     * 批量合并。
     *
     * @param bookKeys 指定组；为空表示按扫描结果（L2 先、L1 后）自动选取
     * @param limit    本次最多处理多少组（建议 50）
     * @param dryRun   true 只返回预览
     */
    public Map<String, Object> batch(List<String> bookKeys, int limit, boolean dryRun) {
        return batch(bookKeys, limit, dryRun, null);
    }

    public Map<String, Object> batch(List<String> bookKeys, int limit, boolean dryRun, Map<?, ?> previewIds) {
        // 误操作保护：不带 bookKeys 的 confirm 执行会一次性删掉大量重复行，必须分批。
        if (!dryRun && (bookKeys == null || bookKeys.isEmpty()) && limit > MAX_AUTO_CONFIRM_GROUPS) {
            throw new IllegalArgumentException("confirm=true 且未指定 bookKeys 时一次最多处理 "
                    + MAX_AUTO_CONFIRM_GROUPS + " 组，请分批执行（limit<= " + MAX_AUTO_CONFIRM_GROUPS
                    + "）或在 bookKeys 中明确列出要合并的组");
        }
        List<String> targets = resolveTargets(bookKeys, limit);
        List<Map<String, Object>> groups = new ArrayList<>();
        List<Map<String, Object>> failures = new ArrayList<>();
        int moved = 0;
        int replaced = 0;
        int dropped = 0;

        for (String bookKey : targets) {
            try {
                List<NovelDedupeService.MergeResult> results = !dryRun && previewIds != null
                        ? dedupeService.mergeReviewed(bookKey, String.valueOf(previewIds.get(bookKey)))
                        : dedupeService.mergeGroupNewTx(bookKey, dryRun);
                for (NovelDedupeService.MergeResult result : results) {
                    moved += result.chaptersMoved();
                    replaced += result.chaptersReplaced();
                    dropped += result.chaptersDropped();
                }
                Map<String, Object> group = new LinkedHashMap<>();
                group.put("bookKey", bookKey);
                group.put("results", results);
                if (dryRun) group.put("previewId", NovelDedupeService.previewId(results));
                groups.add(group);
            } catch (Exception e) {
                // 单组失败只回滚这一组（REQUIRES_NEW），继续处理后面的组。
                log.warn("合并重复组失败 bookKey={} err={}", bookKey, e.getMessage(), e);
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("bookKey", bookKey);
                failure.put("error", e.getMessage());
                failures.add(failure);
            }
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("dryRun", dryRun);
        report.put("requested", targets.size());
        report.put("succeeded", groups.size());
        report.put("failed", failures.size());
        report.put("chaptersMoved", moved);
        report.put("chaptersReplaced", replaced);
        report.put("chaptersDropped", dropped);
        report.put("groups", groups);
        report.put("failures", failures);
        report.put("finishedAt", LocalDateTime.now());
        if (!failures.isEmpty()) {
            report.put("warning", "存在失败组：已单独回滚，请查看 failures 后重试这些 bookKey");
        }
        return report;
    }

    private List<String> resolveTargets(List<String> bookKeys, int limit) {
        int max = limit <= 0 ? 50 : Math.min(limit, 500);
        if (bookKeys != null && !bookKeys.isEmpty()) {
            return bookKeys.stream().filter(key -> key != null && !key.isBlank()).distinct().limit(max).toList();
        }
        List<String> all = articleRepository.findDuplicateBookKeys();
        List<String> ordered = new ArrayList<>();
        // 先 L2（同站），再 L1（跨站）：用一次查询结果判断站点数，避免重复扫描。
        for (String key : all) {
            if (dedupeService.isIgnored(key)) {
                continue;
            }
            boolean sameSite = articleRepository.findByBookKeyOrderByIdAsc(key).stream()
                    .map(article -> article.getSiteCode())
                    .distinct()
                    .count() == 1;
            if (sameSite) {
                ordered.add(key);
            }
        }
        for (String key : all) {
            if (dedupeService.isIgnored(key) || ordered.contains(key)) {
                continue;
            }
            ordered.add(key);
        }
        return ordered.stream().limit(max).toList();
    }
}
