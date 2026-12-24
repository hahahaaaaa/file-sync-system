package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelChapterRepository;
import java.util.HashSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChapterDuplicateService {

    private final NovelChapterRepository chapterRepository;
    private final ChapterMatcher chapterMatcher;
    private final ReadingOrderService readingOrderService;
    private final NovelWordCountService wordCountService;
    private final ChapterPurgeService chapterPurgeService;
    private final JdbcTemplate jdbc;

    /** 一个重复分组。 */
    public record Group(String groupId, String reason, Long keepId, String keepTitle, String keepSite,
                        String keepReason, double dice, List<Map<String, Object>> duplicates) {
    }

    /** 合并结果。 */
    public record MergeResult(int matched, int merged, boolean dryRun, boolean hardDeleted,
                              int deleted, List<Map<String, Object>> details) {
    }

    /** 只读扫描：不落库。 */
    public List<Group> scan(Long articleId) {
        List<NovelChapter> chapters = new ArrayList<>();
        for (NovelChapter chapter : chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId)) {
            if (chapter.getMergedIntoId() == null) {
                chapters.add(chapter);
            }
        }
        List<Group> groups = new ArrayList<>();

        // 档 1：content_hash
        Map<String, List<NovelChapter>> byHash = new LinkedHashMap<>();
        for (NovelChapter chapter : chapters) {
            if (eligible(chapter) && chapter.getContentHash() != null && !chapter.getContentHash().isBlank()) {
                byHash.computeIfAbsent(chapter.getContentHash(), key -> new ArrayList<>()).add(chapter);
            }
        }
        byHash.forEach((hash, list) -> {
            // 多个 UAA 章与 Pixiv 同分时不得把 UAA 章互删。交给下方双向匹配决定归属。
            if (list.stream().anyMatch(c -> "uaa".equals(c.getSourceSite()))
                    && list.stream().anyMatch(c -> "pixiv".equals(c.getSourceSite()))) return;
            addGroup(groups, "hash:" + hash.substring(0, Math.min(12, hash.length())), "content_hash", list, 1.0);
        });

        // 档 2：标题键（同源内查重，跨源粒度不同所以单独一档）
        Map<String, List<NovelChapter>> byKey = new LinkedHashMap<>();
        for (NovelChapter chapter : chapters) {
            String key = ChapterMatcher.titleKey(chapter.getTitle());
            if (key != null) {
                byKey.computeIfAbsent(key, k -> new ArrayList<>()).add(chapter);
            }
        }


        // 档 3：合集章（"1-6章""第54章，第55章" 这种把多章并成一行的）——单章间判重覆盖不到它们，
        // 单独列出来让前端提示「切分合集」，否则用户会觉得「明明合并过却没被检测出来」。
        for (NovelChapter chapter : chapters) {
            if (!looksLikeCollection(chapter)) {
                continue;
            }
            groups.add(new Group("collection:" + chapter.getId(), "collection_span",
                    chapter.getId(), chapter.getTitle(), chapter.getSourceSite(),
                    "合集章，需要切分后与单章对齐", 0.0, List.of()));
        }

        // 档 4：正文相似度（跨源）
        for (ChapterMatcher.Match match : chapterMatcher.matchArticle(articleId)) {
            if (!eligible(match.keep()) || !eligible(match.dup())) continue;
            groups.add(matchGroup(match));
        }
        var confirmed = new HashSet<Long>();
        for (Group group : groups) {
            for (var item : group.duplicates()) confirmed.add((Long) item.get("id"));
        }
        byKey.forEach((key, list) -> {
            list.removeIf(c -> confirmed.contains(c.getId()));
            addGroup(groups, "key:" + key, "title_key", list, 0.0);
        });
        return groups;
    }

    private Group matchGroup(ChapterMatcher.Match match) {
        var keep = match.keep();
        var dup = match.dup();
        var item = brief(dup);
        item.put("dice", round(match.dice()));
        item.put("coverage", round(match.coverage()));
        return new Group("dice:" + keep.getId() + "-" + dup.getId(), match.reason(),
                keep.getId(), keep.getTitle(), keep.getSourceSite(), keepReason(keep, dup),
                round(match.dice()), List.of(item));
    }

    private boolean eligible(NovelChapter c) {
        return "READY".equals(c.getContentState()) && c.getMergedIntoId() == null
                && !"comic".equals(c.getContentType()) && !"collection".equals(c.getChapterRole())
                && (c.getSourceId() == null || !c.getSourceId().startsWith("split:"));
    }

    private static final String BOTH = """
            EXISTS (SELECT 1 FROM novel_chapter c WHERE c.article_id=a.id
                AND c.source_site='uaa' AND c.content_state='READY' AND c.merged_into_id IS NULL)
            AND EXISTS (SELECT 1 FROM novel_chapter c WHERE c.article_id=a.id
                AND c.source_site='pixiv' AND c.content_state='READY' AND c.merged_into_id IS NULL)
            """;

    public List<Map<String, Object>> candidates(long afterId, int limit) {
        return jdbc.queryForList("SELECT a.id, a.title, a.author, a.book_key AS \"bookKey\" FROM novel_article a WHERE a.id > ? AND "
                + BOTH + " ORDER BY a.id LIMIT ?", afterId, Math.max(1, Math.min(100, limit)));
    }

    @Transactional
    public void afterSave(Long id) {
        chapterRepository.flush();
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM novel_article a WHERE a.id=? AND "
                + BOTH + ")", Boolean.class, id))) {
            process(id, null, false, true);
        }
    }

    @Transactional
    public MergeResult process(Long articleId, List<Long[]> pairs, boolean dryRun, boolean crossOnly) {
        if (!dryRun) {
            wordCountService.lock(articleId);
            chapterRepository.flush();
        }
        if (crossOnly && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM novel_article a JOIN novel_dedupe_ignore i ON i.book_key=a.book_key
                    WHERE a.id=?)
                """, Boolean.class, articleId))) {
            if (pairs != null) throw new BusinessException("作品已加入排重白名单，请重新扫描");
            return new MergeResult(0, 0, dryRun, true, 0, List.of());
        }
        Map<Long, Long> requested = new LinkedHashMap<>();
        if (pairs != null) {
            for (Long[] pair : pairs) requested.putIfAbsent(pair[1], pair[0]);
        }
        Map<Long, Long> targets = new LinkedHashMap<>();
        List<Map<String, Object>> details = new ArrayList<>();
        List<Group> groups;
        if (crossOnly) {
            var rows = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId).stream()
                    .filter(this::eligible).filter(c -> c.getSourceId() != null && !c.getSourceId().isBlank()).toList();
            var uaa = rows.stream().filter(c -> "uaa".equals(c.getSourceSite()))
                    .sorted(java.util.Comparator.comparing(NovelChapter::getSourceSeq,
                            java.util.Comparator.nullsLast(Integer::compareTo)).thenComparing(NovelChapter::getId)).toList();
            var pixiv = rows.stream().filter(c -> "pixiv".equals(c.getSourceSite())).toList();
            groups = chapterMatcher.matchPair(uaa, pixiv).stream().map(this::matchGroup).toList();
        } else {
            groups = scan(articleId);
        }
        for (Group group : groups) {
            if (!"content_dice".equals(group.reason()) && !"title_coverage".equals(group.reason())
                    && !"content_hash".equals(group.reason())) continue;
            for (var dup : group.duplicates()) {
                Long id = (Long) dup.get("id");
                if (pairs != null && !group.keepId().equals(requested.get(id))) continue;
                if (targets.containsKey(id) || targets.containsKey(group.keepId()) || targets.containsValue(id)) continue;
                targets.put(id, group.keepId());
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("keepId", group.keepId());
                detail.put("duplicateId", id);
                detail.put("keepTitle", group.keepTitle());
                detail.put("duplicateTitle", dup.get("title"));
                detail.put("dice", group.dice());
                detail.put("reason", group.reason());
                detail.put("coverage", dup.get("coverage"));
                detail.put("duplicateWords", dup.get("words"));
                detail.put("keepWords", chapterRepository.findById(group.keepId()).orElseThrow().getWordCount());
                details.add(detail);
            }
        }
        if (pairs != null && !targets.equals(requested)) throw new BusinessException("重复章节或优先级已变化，请重新检测");
        int deleted = 0;
        if (!dryRun && !targets.isEmpty()) {
            deleted = chapterPurgeService.purge(articleId, targets, pairs != null);
            readingOrderService.rebuild(articleId);
            wordCountService.recalc(articleId);
            log.info("章节去重 article={} deleted={}", articleId, deleted);
        }
        return new MergeResult(targets.size(), targets.size(), dryRun, true, deleted, details);
    }

    // ------------------------------------------------------------ 内部

    private void addGroup(List<Group> groups, String groupId, String reason,
                          List<NovelChapter> list, double dice) {
        if (list.size() < 2) {
            return;
        }
        NovelChapter keep = pickKeep(list);
        List<Map<String, Object>> duplicates = new ArrayList<>();
        for (NovelChapter chapter : list) {
            if (!chapter.getId().equals(keep.getId())) {
                duplicates.add(brief(chapter));
            }
        }
        groups.add(new Group(groupId, reason, keep.getId(), keep.getTitle(), keep.getSourceSite(),
                keepReason(keep, keep), dice, duplicates));
    }

    /** 保留建议：READY 优先 → UAA 优先 → 字数多优先。 */
    private NovelChapter pickKeep(List<NovelChapter> list) {
        NovelChapter best = list.get(0);
        for (NovelChapter candidate : list) {
            if (better(candidate, best)) {
                best = candidate;
            }
        }
        return best;
    }

    private boolean better(NovelChapter candidate, NovelChapter current) {
        boolean candidateReady = "READY".equalsIgnoreCase(candidate.getContentState());
        boolean currentReady = "READY".equalsIgnoreCase(current.getContentState());
        if (candidateReady != currentReady) {
            return candidateReady;
        }
        if ("uaa".equals(candidate.getSourceSite()) != "uaa".equals(current.getSourceSite())) {
            return "uaa".equals(candidate.getSourceSite());
        }
        long candidateWords = candidate.getWordCount() == null ? 0 : candidate.getWordCount();
        long currentWords = current.getWordCount() == null ? 0 : current.getWordCount();
        if (candidateWords != currentWords) {
            return candidateWords > currentWords;
        }
        return ChapterMatcher.sitePriority(candidate.getSourceSite())
                < ChapterMatcher.sitePriority(current.getSourceSite());
    }

    private String keepReason(NovelChapter keep, NovelChapter other) {
        if ("uaa".equals(keep.getSourceSite())) return "UAA 优先";
        boolean ready = "READY".equalsIgnoreCase(keep.getContentState());
        long keepWords = keep.getWordCount() == null ? 0 : keep.getWordCount();
        long otherWords = other.getWordCount() == null ? 0 : other.getWordCount();
        if (ready && !"READY".equalsIgnoreCase(other.getContentState())) {
            return "正文已就绪";
        }
        if (keepWords > otherWords) {
            return "正文更完整（" + keepWords + " 字）";
        }
        if (ChapterMatcher.sitePriority(keep.getSourceSite())
                < ChapterMatcher.sitePriority(other.getSourceSite())) {
            return "主来源优先";
        }
        return "先入库优先";
    }

    /** 合集章判定：显式 chapterRole=collection，或标题本身是章号区间（1-6章 / 第54章，第55章）。 */
    private boolean looksLikeCollection(NovelChapter chapter) {
        if ("collection".equalsIgnoreCase(chapter.getChapterRole())) {
            return true;
        }
        String title = chapter.getTitle() == null ? "" : chapter.getTitle().trim();
        if (title.isEmpty()) {
            return false;
        }
        boolean span = title.matches("^\\s*第?\\s*\\d+\\s*[-~～—至]\\s*\\d+\\s*章?.*$");
        boolean list = title.matches("^\\s*第?\\s*\\d+\\s*章?\\s*[，,、]\\s*第?\\s*\\d+\\s*章?.*$");
        return span || list;
    }

    private Map<String, Object> brief(NovelChapter chapter) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", chapter.getId());
        item.put("title", chapter.getTitle());
        item.put("words", chapter.getWordCount());
        item.put("sourceSite", chapter.getSourceSite());
        item.put("sourceSeq", chapter.getSourceSeq());
        item.put("contentState", chapter.getContentState());
        return item;
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
