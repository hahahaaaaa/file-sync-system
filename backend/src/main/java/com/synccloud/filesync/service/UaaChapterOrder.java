package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NovelChapterVolumeBackfillRequest.Item;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelChapterRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 调用方在同一事务内先锁作品，再读章节。sourceId 标识章节，sourceSeq 是可变的目录位置。 */
final class UaaChapterOrder {
    private UaaChapterOrder() {}

    private record Move(NovelChapter chapter, int target, boolean followOrder) {}

    static List<NovelChapter> align(NovelChapterRepository repository, List<NovelChapter> rows,
                                    List<Item> catalog, String primarySite, boolean singleSource) {
        Map<String, Integer> positions = new LinkedHashMap<>();
        int last = 0;
        for (Item item : catalog) {
            if (item == null || item.getSourceSeq() == null) continue;
            String id = item.getSourceId();
            int seq = item.getSourceSeq();
            if (id == null || id.isBlank() || seq <= last) {
                throw new BusinessException("UAA 目录来源或顺序无效");
            }
            last = seq;
            positions.putIfAbsent(id.trim(), seq);
        }
        if (positions.isEmpty()) return List.of();

        // 目录中的空位也要预留给待抓章节。拆分子章、已下架章等仍保留原记录。
        var reserved = new java.util.HashSet<>(positions.values());
        int tail = last;
        var moves = new ArrayList<Move>();
        var displaced = new ArrayList<NovelChapter>();
        for (NovelChapter row : rows) {
            if (!"uaa".equals(row.getSourceSite() == null ? primarySite : row.getSourceSite())) continue;
            Integer old = row.getSourceSeq();
            if (old != null) tail = Math.max(tail, old);
            Integer target = positions.remove(row.getSourceId());
            if (target != null) {
                boolean follow = singleSource && followsSource(row);
                if (!target.equals(old) || row.getSourceSite() == null || (follow && !target.equals(row.getSequenceNo()))) {
                    moves.add(new Move(row, target, follow));
                }
            } else if (old != null && reserved.contains(old) && row.getSourceSite() != null) {
                displaced.add(row);
            }
        }
        displaced.sort(Comparator.comparing(NovelChapter::getSourceSeq));
        for (NovelChapter row : displaced) {
            tail = Math.incrementExact(tail);
            moves.add(new Move(row, tail, singleSource && followsSource(row)));
        }
        if (moves.isEmpty()) return List.of();

        // PostgreSQL 唯一索引立即检查。先统一释放旧位置并真正落 SQL，再写新位置，
        // 否则即使最终序号唯一，Hibernate 更新 A/B 互换的第一行也会失败。
        for (Move move : moves) move.chapter().setSourceSeq(null);
        repository.flush();
        for (Move move : moves) {
            NovelChapter row = move.chapter();
            row.setSourceSite("uaa");
            row.setSourceSeq(move.target());
            if (move.followOrder()) row.setSequenceNo(move.target());
        }
        return moves.stream().map(Move::chapter).toList();
    }

    private static boolean followsSource(NovelChapter row) {
        return row.getMergedIntoId() == null && !"collection".equals(row.getChapterRole())
                && (row.getSourceId() == null || !row.getSourceId().startsWith("split:"))
                && (row.getSequenceNo() == null || row.getSequenceNo().equals(row.getSourceSeq())
                    || row.getSequenceNo().equals(row.getChapterNo()));
    }

    /** 回填失败或之后又有插入时仍需避让。先释放目标位置，防止 Hibernate 先 INSERT 再 UPDATE。 */
    static void reserve(NovelChapterRepository repository, NovelChapter incoming, int target) {
        Long articleId = incoming.getArticleId();
        var owner = repository.findByArticleIdAndSourceSiteAndSourceSeq(articleId, "uaa", target).orElse(null);
        boolean follow = followsSource(incoming);
        if (owner != null && owner != incoming && !owner.getId().equals(incoming.getId())) {
            Integer previous = incoming.getSourceSeq();
            int next;
            if ("uaa".equals(incoming.getSourceSite()) && previous != null && previous > 0 && previous != target) {
                // 已入库章节换位时保留旧位置，避免每次重试都把另一章推到末尾。
                incoming.setSourceSeq(null);
                repository.flush();
                next = previous;
            } else {
                next = Math.incrementExact(repository.maxSourceSeq(articleId, "uaa"));
            }
            if (followsSource(owner)) owner.setSequenceNo(next);
            owner.setSourceSeq(next);
            repository.flush();
        }
        if (follow) incoming.setSequenceNo(target);
    }
}
