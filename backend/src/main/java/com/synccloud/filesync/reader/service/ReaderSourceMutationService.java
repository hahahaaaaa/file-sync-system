package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.reader.dto.BookSourceAdminDTO;
import com.synccloud.filesync.reader.dto.BookSourceAdminDTO.DeleteReport;
import com.synccloud.filesync.reader.dto.BookSourceAdminDTO.DeleteRequest;
import com.synccloud.filesync.reader.dto.BookSourceAdminDTO.Group;
import com.synccloud.filesync.reader.dto.BookSourceAdminDTO.GroupDeleteReport;
import com.synccloud.filesync.reader.dto.BookSourceAdminDTO.GroupDeleteRequest;
import com.synccloud.filesync.reader.dto.BookSourceAdminDTO.Skipped;
import com.synccloud.filesync.reader.dto.BookSourceValidationDTO;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 书源分组管理与删除。
 *
 * 书源只被两处逻辑引用：novel_online_shelf.book_source_id（书架）与
 * novel_article.source_id（site_code='rule' 时存 bookSourceUrl）。
 * 默认拒绝删除被引用书源；force=true 时清理书架行，小说本身保留
 * （只是不能再按该书源更新正文），避免误删已入库的正文与阅读进度。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderSourceMutationService {

    private final BookSourceStore store;
    private final JdbcTemplate jdbcTemplate;

    public List<Group> groups() {
        Map<String, long[]> agg = new LinkedHashMap<>();
        for (BookSourceRecord r : store.listAll()) {
            String key = groupKey(r.getBookSourceGroup());
            long[] counters = agg.computeIfAbsent(key, k -> new long[3]);
            counters[0]++;
            if (Boolean.TRUE.equals(r.getEnabled())) counters[1]++;
            if ("ERROR".equalsIgnoreCase(r.getStatus())) counters[2]++;
        }
        List<Group> result = new ArrayList<>();
        agg.forEach((key, c) -> result.add(new Group(key,
                BookSourceValidationDTO.UNGROUPED.equals(key) ? "未分组" : key,
                c[0], c[1], c[2])));
        result.sort(Comparator
                .comparing((Group g) -> BookSourceValidationDTO.UNGROUPED.equals(g.name()) ? 1 : 0)
                .thenComparing(Group::name));
        return result;
    }

    @Transactional
    public DeleteReport delete(DeleteRequest request) {
        List<Long> ids = distinctIds(request == null ? null : request.getIds());
        if (ids.isEmpty()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "请先选择要删除的书源");
        }
        return deleteInternal(ids, request.isForce());
    }

    @Transactional
    public GroupDeleteReport deleteGroups(GroupDeleteRequest request) {
        if (request == null || request.getNames() == null || request.getNames().isEmpty()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "请先选择要删除的分组");
        }
        List<String> names = request.getNames().stream()
                .filter(Objects::nonNull).distinct().toList();
        boolean detach = "detach".equalsIgnoreCase(request.getMode());
        String mode = detach ? "detach" : "all";

        List<BookSourceRecord> matched = store.listAll().stream()
                .filter(r -> names.stream().anyMatch(name -> matchesGroup(r, name)))
                .toList();
        List<Skipped> skipped = List.of();
        int deleted = 0;
        int detached = 0;
        int shelfRows = 0;
        if (!matched.isEmpty()) {
            List<Long> ids = matched.stream().map(BookSourceRecord::getId).toList();
            if (detach) {
                List<Object[]> batch = ids.stream()
                        .map(id -> new Object[]{id})
                        .toList();
                jdbcTemplate.batchUpdate(
                        "UPDATE crawler_book_source SET book_source_group = NULL WHERE id = ?", batch);
                detached = ids.size();
                store.invalidate();
            } else {
                DeleteReport report = deleteInternal(ids, request.isForce());
                deleted = report.deleted();
                shelfRows = report.shelfRowsRemoved();
                skipped = report.skipped();
            }
        }
        String note = detach
                ? "已清空分组标记，书源保留（可用导入重新归类）"
                : "已入库小说与阅读进度保留；被引用书源默认跳过，如需一并清理请勾选强制删除";
        log.info("书源分组删除 names={} mode={} matched={} deleted={} detached={} skipped={}",
                names, mode, matched.size(), deleted, detached, skipped.size());
        return new GroupDeleteReport(names, mode, matched.size(), deleted, detached, shelfRows, skipped, note);
    }

    private DeleteReport deleteInternal(List<Long> ids, boolean force) {
        List<Skipped> skipped = new ArrayList<>();
        List<Object[]> deletes = new ArrayList<>();
        int shelfRows = 0;
        for (Long id : ids) {
            BookSourceRecord record = store.findById(id).orElse(null);
            if (record == null) {
                skipped.add(new Skipped(id, "书源不存在", "书源 id 不存在，可能已被删除"));
                continue;
            }
            int shelfCount = count("SELECT COUNT(*) FROM novel_online_shelf WHERE book_source_id = ?", id);
            int articleCount = count(
                    "SELECT COUNT(*) FROM novel_article WHERE site_code = 'rule' AND source_id = ?",
                    record.getBookSourceUrl());
            String reason = referenceSkipReason(shelfCount, articleCount);
            if (reason != null && !force) {
                skipped.add(new Skipped(id, record.getName(), reason));
                continue;
            }
            if (shelfCount > 0) {
                shelfRows += jdbcTemplate.update(
                        "DELETE FROM novel_online_shelf WHERE book_source_id = ?", id);
            }
            deletes.add(new Object[]{id});
        }
        if (!deletes.isEmpty()) {
            jdbcTemplate.batchUpdate("DELETE FROM crawler_book_source WHERE id = ?", deletes);
        }
        store.invalidate();
        String note = force
                ? "强制删除已清理书架引用；已入库小说与阅读进度保留，但不再能按该书源更新正文"
                : "被书架或小说引用的书源已跳过；已入库小说与阅读进度不会受影响";
        return new DeleteReport(ids.size(), deletes.size(), shelfRows, skipped, note);
    }

    /** 依赖判定（纯函数，便于单测）：无引用返回 null，有引用返回跳过原因。 */
    public static String referenceSkipReason(int shelfCount, int articleCount) {
        if (shelfCount <= 0 && articleCount <= 0) return null;
        return "被 " + shelfCount + " 条书架记录 / " + articleCount
                + " 本小说引用，勾选强制删除后可清理";
    }

    private int count(String sql, Object arg) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class, arg);
        return value == null ? 0 : value;
    }

    private static List<Long> distinctIds(List<Long> ids) {
        if (ids == null) return List.of();
        return new ArrayList<>(new LinkedHashSet<>(ids.stream()
                .filter(Objects::nonNull).toList()));
    }

    private static String groupKey(String group) {
        String normalized = BookSourceImportService.normalizeGroup(group);
        return normalized == null ? BookSourceValidationDTO.UNGROUPED : normalized;
    }

    /** 分组名比较：__UNGROUPED__ 等价于 NULL（未分组）。 */
    private static boolean matchesGroup(BookSourceRecord record, String name) {
        String target = BookSourceValidationDTO.UNGROUPED.equals(name)
                ? null : BookSourceImportService.normalizeGroup(name);
        return Objects.equals(target, BookSourceImportService.normalizeGroup(record.getBookSourceGroup()));
    }
}
