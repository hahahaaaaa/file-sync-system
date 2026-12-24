package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelContentSegment;
import com.synccloud.filesync.entity.NovelDedupeIgnore;
import com.synccloud.filesync.entity.NovelMergeLog;
import com.synccloud.filesync.entity.NovelReadingProgress;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.repository.NovelArticleFavoriteRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelArticleTagRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import com.synccloud.filesync.repository.NovelDedupeIgnoreRepository;
import com.synccloud.filesync.repository.NovelMergeLogRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import com.synccloud.filesync.util.NovelBookKeys;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import com.synccloud.filesync.media.MediaGarbageCollectService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 按书排重与按章合并（§B3.5、§B3.6）。
 *
 * <p>核心约定：</p>
 * <ul>
 *   <li>书身份由 {@link NovelBookKeys#bookKey(String, String)} 计算；作者为空不参与合并。</li>
 *   <li>章节「移入」只做 {@code update novel_chapter set article_id=...}，同时更新分段表的
 *       article_id；绝不复制章节行——超 2MB 章节正文只在 novel_content_segment。</li>
 *   <li>每次合并写一条 novel_merge_log，只记元数据。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NovelDedupeService {
    /** 整本跳过的覆盖率阈值。 */
    public static final double SKIP_COVERAGE = 0.8;
    /** 低于该覆盖率视为疑似同名不同书（L4），不自动合并。 */
    public static final double MERGE_MIN_COVERAGE = 0.3;
    private static final double WORD_TOLERANCE = 0.1;

    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final NovelContentSegmentRepository segmentRepository;
    private final NovelArticleFavoriteRepository favoriteRepository;
    private final NovelReadingProgressRepository progressRepository;
    private final NovelArticleTagRepository articleTagRepository;
    private final NovelMergeLogRepository mergeLogRepository;
    private final NovelDedupeIgnoreRepository ignoreRepository;
    private final CrawlerSiteRepository siteRepository;
    private final ObjectMapper objectMapper;
    private final com.synccloud.filesync.service.novel.ChapterMatcher chapterMatcher;
    private final MediaGarbageCollectService mediaCleanup;

    @PersistenceContext
    private EntityManager entityManager;

    /** 仅首次认领新来源时串行化同书创建，事务提交自动释放，不跨网络下载持锁。 */
    void lockNewBook(String key) {
        entityManager.createNativeQuery("SELECT 1 FROM pg_advisory_xact_lock(4417, hashtext(:key))")
                .setParameter("key", key).getSingleResult();
    }

    /** 进入保存流程的章节（只用于匹配，不含正文）。 */
    public record IncomingChapter(Integer chapterNo, String title, String contentHash) {
    }

    /** 整本跳过判定结果。 */
    public record SkipDecision(boolean skip, Long matchedArticleId, double coverage, String reason) {
        static SkipDecision keep() {
            return new SkipDecision(false, null, 0, null);
        }
    }

    /** 合并预览/执行结果。 */
    public record MergeResult(Long canonicalId, Long mergedId, String bookKey, int chaptersMoved,
                              int chaptersReplaced, int chaptersDropped, boolean dryRun,
                              List<Map<String, Object>> droppedChapters, boolean blocked, String blockedReason,
                              int favoritesAffected, int progressAffected, Double coverage, String chapterVersion) {
        public MergeResult(Long canonicalId, Long mergedId, String bookKey, int chaptersMoved,
                           int chaptersReplaced, int chaptersDropped, boolean dryRun,
                           List<Map<String, Object>> droppedChapters, boolean blocked, String blockedReason,
                           int favoritesAffected, int progressAffected) {
            this(canonicalId, mergedId, bookKey, chaptersMoved, chaptersReplaced, chaptersDropped, dryRun,
                    droppedChapters, blocked, blockedReason, favoritesAffected, progressAffected, null, null);
        }

        MergeResult reviewed(ChapterPlan plan) {
            return new MergeResult(canonicalId, mergedId, bookKey, chaptersMoved, chaptersReplaced,
                    chaptersDropped, dryRun, droppedChapters, blocked, blockedReason, favoritesAffected,
                    progressAffected, plan.coverage(), plan.version());
        }
    }

    public record ChapterSide(Long id, String title, Long words, String hash) {}
    public record Comparison(ChapterSide main, ChapterSide copy, String action, String reason, Double dice) {}
    public record ComparisonPage(int total, List<Comparison> rows) {}

    private record ChapterPlan(List<NovelChapter> canonicalChapters, List<NovelChapter> dupChapters,
                               Map<String, NovelChapter> canonicalBySource, boolean cross,
                               Map<Long, NovelChapter> confirmed, Map<Long, NovelChapter> redirects,
                               List<NovelChapter> toMove, Map<Long, NovelChapter> replacements,
                               List<Map<String, Object>> dropped, double coverage, List<Comparison> rows) {
        String version() {
            return java.util.UUID.nameUUIDFromBytes(rows.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        }
    }

    private static ChapterSide side(NovelChapter chapter) {
        return new ChapterSide(chapter.getId(), chapter.getTitle(), chapter.getWordCount(), chapter.getContentHash());
    }

    /** 书的统计信息（主记录选择依据）。 */
    public record ArticleStat(NovelArticle article, int chapters, long words, int priority) {
    }

    // ---------------------------------------------------------------- 判定

    /**
     * 书级排重：其它站点已有同书且覆盖率 ≥80%，且本站优先级不低于对方时整本跳过。
     * 本站优先级更高时不跳过——抓取后按章择优，更完整的章节替换主记录里的章节。
     */
    public SkipDecision decideSkip(String bookKey, String siteCode, List<IncomingChapter> incoming) {
        if (bookKey == null || bookKey.isBlank() || incoming == null || incoming.isEmpty() || siteCode == null) {
            return SkipDecision.keep();
        }
        if (isIgnored(bookKey)) {
            return SkipDecision.keep();
        }
        List<NovelArticle> candidates = articleRepository.findByBookKeyAndIdNotOrderByIdAsc(bookKey, -1L);
        if (candidates.isEmpty()) {
            return SkipDecision.keep();
        }
        int ourPriority = priorityOf(siteCode);
        for (NovelArticle candidate : candidates) {
            if (siteCode.equalsIgnoreCase(candidate.getSiteCode())) {
                continue;
            }
            List<NovelChapter> existing = chapterRepository.findByArticleIdOrderByChapterNoAsc(candidate.getId());
            double coverage = coverage(incoming, existing);
            if (coverage >= SKIP_COVERAGE && ourPriority >= priorityOf(candidate.getSiteCode())) {
                return new SkipDecision(true, candidate.getId(), coverage,
                        String.format("跨站已有，覆盖率 %.0f%%", coverage * 100));
            }
        }
        return SkipDecision.keep();
    }

    /** 覆盖率：本次章节中能在已有章节里匹配上的比例。 */
    public static double coverage(List<IncomingChapter> incoming, List<NovelChapter> existing) {
        if (incoming == null || incoming.isEmpty()) {
            return 0;
        }
        Map<String, Boolean> keys = chapterKeys(existing);
        int matched = 0;
        for (IncomingChapter chapter : incoming) {
            if (matches(keys, chapter)) {
                matched++;
            }
        }
        return (double) matched / incoming.size();
    }

    private static Map<String, Boolean> chapterKeys(List<NovelChapter> chapters) {
        Map<String, Boolean> keys = new HashMap<>();
        for (NovelChapter chapter : chapters) {
            if (chapter.getContentHash() != null && !chapter.getContentHash().isBlank()) {
                keys.put("hash:" + chapter.getContentHash(), true);
            }
            String key = NovelBookKeys.chapterKey(chapter.getTitle(), chapter.getChapterNo());
            if (key != null) {
                keys.put("key:" + key, true);
            }
        }
        return keys;
    }

    private static boolean matches(Map<String, Boolean> keys, IncomingChapter chapter) {
        if (keys.isEmpty() || chapter == null) {
            return false;
        }
        if (chapter.contentHash() != null && !chapter.contentHash().isBlank()
                && keys.containsKey("hash:" + chapter.contentHash())) {
            return true;
        }
        String key = NovelBookKeys.chapterKey(chapter.title(), chapter.chapterNo());
        return key != null && keys.containsKey("key:" + key);
    }

    // ---------------------------------------------------------------- 合并

    /**
     * 保存完成后调用：把同 book_key 的其它来源合并进主记录（合并后删除其它行）。
     * 返回最终保留的文章。
     */
    @Transactional
    public NovelArticle mergeAfterSave(NovelArticle saved) {
        if (saved == null || saved.getBookKey() == null || saved.getBookKey().isBlank() || isIgnored(saved.getBookKey())) {
            return saved;
        }
        List<NovelArticle> others = articleRepository.findByBookKeyAndIdNotOrderByIdAsc(saved.getBookKey(), saved.getId());
        // UAA/Pixiv 新来源在写入前已经绑定。剩余独立记录可能是关闭跨站去重、
        // 多候选或存量不同版本，不能由旧的章号覆盖率逻辑在收尾时直接删除。
        if ("uaa".equals(saved.getSiteCode()) || "pixiv".equals(saved.getSiteCode())) {
            others = others.stream().filter(other -> saved.getSiteCode().equals(other.getSiteCode())
                    || !("uaa".equals(other.getSiteCode()) || "pixiv".equals(other.getSiteCode()))).toList();
        }
        if (others.isEmpty()) {
            return saved;
        }
        List<ArticleStat> group = new ArrayList<>();
        group.add(statOf(saved));
        others.forEach(item -> group.add(statOf(item)));
        ArticleStat canonical = chooseCanonical(group);
        for (ArticleStat stat : group) {
            if (Objects.equals(stat.article().getId(), canonical.article().getId())) {
                continue;
            }
            MergeResult result = mergeArticleInto(canonical.article().getId(), stat.article().getId(), false);
            if (result.blocked()) {
                log.warn("跳过疑似同名不同书的合并 canonical={} dup={} reason={}",
                        canonical.article().getId(), stat.article().getId(), result.blockedReason());
            }
        }
        return articleRepository.findById(canonical.article().getId()).orElse(canonical.article());
    }

    /** 主记录：章节数最多 → 总字数最多 → 站点优先级更小 → id 最小。 */
    public static ArticleStat chooseCanonical(List<ArticleStat> stats) {
        boolean hasUaa = stats.stream().anyMatch(s -> "uaa".equals(s.article().getSiteCode()));
        return stats.stream()
                .filter(s -> !hasUaa || !"pixiv".equals(s.article().getSiteCode()))
                .max(Comparator
                        .comparingInt(ArticleStat::chapters)
                        .thenComparingLong(ArticleStat::words)
                        .thenComparing(ArticleStat::priority, Comparator.reverseOrder())
                        .thenComparing(stat -> stat.article().getId(), Comparator.reverseOrder()))
                .orElseThrow();
    }

    public ArticleStat statOf(NovelArticle article) {
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(article.getId());
        long words = chapters.stream()
                .map(NovelChapter::getWordCount)
                .filter(Objects::nonNull)
                .mapToLong(Long::longValue)
                .sum();
        if (words == 0 && article.getWordCount() != null) {
            words = article.getWordCount();
        }
        return new ArticleStat(article, chapters.size(), words, priorityOf(article.getSiteCode()));
    }

    /**
     * 把 dup 按章合并进 canonical；dryRun=true 只返回预览。
     *
     * <p>覆盖度低于 {@link #MERGE_MIN_COVERAGE} 时判定为疑似同名不同书，返回 blocked，不执行。</p>
     */
    @Transactional
    public MergeResult mergeArticleInto(Long canonicalId, Long dupId, boolean dryRun) {
        NovelArticle canonical = articleRepository.findById(canonicalId).orElseThrow();
        NovelArticle dup = articleRepository.findById(dupId).orElseThrow();
        ChapterPlan plan = planChapters(canonical, dup);
        return applyPlan(canonical, dup, plan, dryRun).reviewed(plan);
    }

    @Transactional(readOnly = true)
    public ComparisonPage compare(Long mainId, Long copyId, String version, int page, boolean onlyUnique) {
        NovelArticle main = articleRepository.findById(mainId).orElseThrow();
        NovelArticle copy = articleRepository.findById(copyId).orElseThrow();
        if (mainId.equals(copyId) || main.getBookKey() == null || !main.getBookKey().equals(copy.getBookKey())
                || isIgnored(main.getBookKey())) {
            throw new IllegalArgumentException("作品组已变化，请重新扫描");
        }
        ChapterPlan plan = planChapters(main, copy);
        if (!plan.version().equals(version)) throw new IllegalStateException("章节已变化，请重新扫描");
        List<Comparison> rows = onlyUnique ? plan.rows().stream()
                .filter(r -> r.main() == null || r.copy() == null).toList() : plan.rows();
        return new ComparisonPage(rows.size(), rows.stream().skip(Math.max(0L, page - 1L) * 30).limit(30).toList());
    }

    @Transactional(readOnly = true)
    public String excerpt(Long articleId, Long chapterId) {
        return chapterRepository.dedupeExcerpt(articleId, chapterId).orElse("");
    }

    private ChapterPlan planChapters(NovelArticle canonical, NovelArticle dup) {
        List<NovelChapter> canonicalChapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(canonical.getId());
        List<NovelChapter> dupChapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(dup.getId());

        Map<String, NovelChapter> canonicalByKey = indexChapters(canonicalChapters);
        Map<String, NovelChapter> canonicalBySource = new HashMap<>();
        for (NovelChapter chapter : canonicalChapters) {
            if (chapter.getSourceId() != null) {
                canonicalBySource.put(chapter.getSourceId(), chapter);
            }
        }

        boolean cross = "uaa".equals(canonical.getSiteCode()) && "pixiv".equals(dup.getSiteCode());
        Map<Long, com.synccloud.filesync.service.novel.ChapterMatcher.Match> matches = new HashMap<>();
        Map<Long, NovelChapter> confirmed = new HashMap<>();
        if (cross) {
            var uaa = canonicalChapters.stream().filter(c -> "uaa".equals(c.getSourceSite())
                    && "READY".equals(c.getContentState())).toList();
            var pixiv = dupChapters.stream().filter(c -> "pixiv".equals(c.getSourceSite())
                    && "READY".equals(c.getContentState())).toList();
            chapterMatcher.matchPair(uaa, pixiv).forEach(m -> {
                confirmed.put(m.dup().getId(), m.keep());
                matches.put(m.dup().getId(), m);
            });
        }
        Map<Long, NovelChapter> redirects = new HashMap<>();
        List<NovelChapter> toMove = new ArrayList<>();
        Map<Long, NovelChapter> replacements = new LinkedHashMap<>(); // dupChapterId -> canonicalChapter
        List<Map<String, Object>> dropped = new ArrayList<>();
        List<Comparison> rows = new ArrayList<>();
        var paired = new java.util.HashSet<Long>();
        for (NovelChapter dupChapter : dupChapters) {
            NovelChapter matched = cross ? confirmed.get(dupChapter.getId())
                    : matchChapter(canonicalByKey, canonicalBySource, dupChapter);
            if (matched == null) {
                rows.add(new Comparison(null, side(dupChapter), "MOVE", null, null));
                toMove.add(dupChapter);
                continue;
            }
            paired.add(matched.getId());
            boolean replace = !cross && shouldReplace(canonical, matched, dup, dupChapter);
            var match = matches.get(dupChapter.getId());
            boolean hash = matched.getContentHash() != null && matched.getContentHash().equals(dupChapter.getContentHash());
            String reason = match != null ? match.reason() : hash ? "content_hash"
                    : Objects.equals(matched, canonicalByKey.get("key:" + NovelBookKeys.chapterKey(
                            dupChapter.getTitle(), dupChapter.getChapterNo()))) ? "chapter_key" : "source_id";
            rows.add(new Comparison(side(matched), side(dupChapter), replace ? "REPLACE" : "DROP",
                    reason, match == null ? null : match.dice()));
            if (replace) {
                redirects.put(matched.getId(), dupChapter);
                replacements.put(dupChapter.getId(), matched);
                toMove.add(dupChapter);
            } else {
                redirects.put(dupChapter.getId(), matched);
                dropped.add(chapterBrief(dupChapter));
            }
        }

        double dupCoverage = dupChapters.isEmpty() ? 0
                : (double) (dupChapters.size() - toMove.size() + replacements.size()) / dupChapters.size();
        for (NovelChapter chapter : canonicalChapters) {
            if (!paired.contains(chapter.getId())) rows.add(new Comparison(side(chapter), null, "KEEP", null, null));
        }
        return new ChapterPlan(canonicalChapters, dupChapters, canonicalBySource, cross, confirmed, redirects,
                toMove, replacements, dropped, dupCoverage, rows);
    }

    private MergeResult applyPlan(NovelArticle canonical, NovelArticle dup, ChapterPlan plan, boolean dryRun) {
        Long canonicalId = canonical.getId();
        Long dupId = dup.getId();
        var canonicalChapters = plan.canonicalChapters();
        var dupChapters = plan.dupChapters();
        var canonicalBySource = plan.canonicalBySource();
        var redirects = plan.redirects();
        var replacements = plan.replacements();
        var toMove = plan.toMove();
        var dropped = plan.dropped();
        var confirmed = plan.confirmed();
        boolean cross = plan.cross();
        double dupCoverage = plan.coverage();
        if ("pixiv".equals(canonical.getSiteCode()) && "uaa".equals(dup.getSiteCode())) {
            return blocked(canonical, dup, dryRun, "跨站排重应选择 UAA 作为主记录");
        }
        if (Objects.equals(canonicalId, dupId) || NovelArticle.CONTENT_COMIC.equals(canonical.getContentType())
                || NovelArticle.CONTENT_COMIC.equals(dup.getContentType()) || dupChapters.isEmpty()
                || replacements.values().stream().map(NovelChapter::getId).distinct().count() != replacements.size()) {
            return blocked(canonical, dup, dryRun, "不支持漫画、空目录、自合并或多个章节替换同一章");
        }
        if (dupCoverage < MERGE_MIN_COVERAGE) {
            return new MergeResult(canonicalId, dupId, canonical.getBookKey(), 0, 0, 0, dryRun,
                    dropped, true, String.format("章节覆盖率 %.0f%% 低于 30%%，疑似同名不同书", dupCoverage * 100),
                    favoriteRepository.findByArticleId(dupId).size(),
                    progressRepository.findByArticleId(dupId).size());
        }

        if (!entityManager.createNativeQuery("SELECT id FROM novel_chapter WHERE article_id=:id AND merged_into_id IS NOT NULL")
                .setParameter("id", dupId).setMaxResults(1).getResultList().isEmpty()) {
            return blocked(canonical, dup, dryRun, "副本含历史合并章节，请先核对隐藏章节");
        }
        if (!entityManager.createNativeQuery("SELECT id FROM follow_subscription WHERE article_id=:id")
                .setParameter("id", dupId).getResultList().isEmpty()) {
            return blocked(canonical, dup, dryRun, "副本已设置追更，请先核对并取消副本追更");
        }
        var replacedIds = replacements.values().stream().map(NovelChapter::getId).collect(java.util.stream.Collectors.toSet());
        for (NovelChapter chapter : toMove) {
            NovelChapter collision = canonicalBySource.get(chapter.getSourceId());
            if (collision != null && !replacedIds.contains(collision.getId())) {
                return blocked(canonical, dup, dryRun, "来源章节 ID 冲突，请先核对目录");
            }
        }
        int moved = toMove.size() - replacements.size();
        int replaced = replacements.size();
        int droppedCount = dropped.size();
        int favoritesAffected = favoriteRepository.findByArticleId(dupId).size();
        int progressAffected = progressRepository.findByArticleId(dupId).size();
        if (dryRun) {
            return new MergeResult(canonicalId, dupId, canonical.getBookKey(), moved, replaced, droppedCount,
                    true, dropped, false, null, favoritesAffected, progressAffected);
        }

        mediaCleanup.deletingChapters(canonicalId, replacedIds);
        mediaCleanup.deletingArticle(dupId, dup.getCoverObjectKey());
        // 在删除旧章前重定向引用，包括副本中匹配后会被丢弃的章节。
        redirects.replaceAll((id, target) -> redirects.getOrDefault(target.getId(), target));
        migrateUserData(canonicalId, dupId, redirects);
        for (var entry : redirects.entrySet()) {
            entityManager.createNativeQuery("UPDATE novel_chapter_source SET chapter_id=:target WHERE chapter_id=:old")
                    .setParameter("target", entry.getValue().getId()).setParameter("old", entry.getKey()).executeUpdate();
        }
        if (cross) {
            for (NovelChapter chapter : dupChapters) {
                NovelChapter keep = confirmed.get(chapter.getId());
                if (keep != null && chapter.getSourceId() != null
                        && chapterRepository.linkedChapterId("pixiv", dup.getSourceId(), chapter.getSourceId()).isEmpty()) {
                    chapterRepository.linkChapter("pixiv", dup.getSourceId(), chapter.getSourceId(), keep.getId());
                }
            }
        }
        for (NovelChapter oldChapter : replacements.values()) {
            segmentRepository.deleteByChapterId(oldChapter.getId());
            chapterRepository.delete(oldChapter);
        }
        chapterRepository.flush();

        // 2) 主记录缺失的章节 / 替换章节：只移动行，不复制（分段正文只存在分段表）。
        Map<String, Integer> lastSeq = new HashMap<>();
        for (NovelChapter chapter : canonicalChapters) {
            if (chapter.getSourceSeq() != null) lastSeq.merge(chapter.getSourceSite(), chapter.getSourceSeq(), Math::max);
        }
        for (NovelChapter chapter : toMove) {
            if (chapter.getSourceSeq() != null) {
                int next = Math.max(chapter.getSourceSeq(), lastSeq.getOrDefault(chapter.getSourceSite(), 0) + 1);
                chapter.setSourceSeq(next);
                lastSeq.put(chapter.getSourceSite(), next);
            }
            chapter.setArticleId(canonicalId);
            chapterRepository.save(chapter);
            for (NovelContentSegment segment : segmentRepository.findByChapterIdOrderBySegmentNoAsc(chapter.getId())) {
                segment.setArticleId(canonicalId);
                segmentRepository.save(segment);
            }
        }
        chapterRepository.flush();

        entityManager.createNativeQuery("UPDATE novel_online_shelf SET article_id=:target WHERE article_id=:old")
                .setParameter("target", canonicalId).setParameter("old", dupId).executeUpdate();

        // 4) 删除被合并的文章（含章节、分段、标签）。
        List<NovelChapter> remaining = chapterRepository.findByArticleIdOrderByChapterNoAsc(dupId);
        if (!remaining.isEmpty()) {
            chapterRepository.deleteAll(remaining);
            chapterRepository.flush();
        }
        segmentRepository.deleteByArticleId(dupId);
        articleTagRepository.deleteByArticleId(dupId);
        articleTagRepository.flush();
        articleRepository.moveSources(dupId, canonicalId);
        if (!dup.getSiteCode().equals(canonical.getSiteCode())
                && ("uaa".equals(dup.getSiteCode()) || "pixiv".equals(dup.getSiteCode()))
                && ("uaa".equals(canonical.getSiteCode()) || "pixiv".equals(canonical.getSiteCode()))
                && articleRepository.linkedArticleId(dup.getSiteCode(), dup.getSourceId()).isEmpty()) {
            articleRepository.linkSource(dup.getSiteCode(), dup.getSourceId(), canonicalId);
        }
        articleRepository.delete(dup);

        // 5) 重算主记录字数与展示顺序。
        refreshChapterOrdering(canonicalId);

        // 6) 审计日志（只记元数据）。
        mergeLogRepository.save(NovelMergeLog.builder()
                .bookKey(canonical.getBookKey())
                .canonicalId(canonicalId)
                .mergedId(dupId)
                .mergedSiteCode(dup.getSiteCode())
                .mergedSourceId(dup.getSourceId())
                .action("MERGE")
                .chaptersMoved(moved)
                .chaptersReplaced(replaced)
                .chaptersDropped(droppedCount)
                .detail(toJson(Map.of("dropped", dropped)))
                .createdAt(LocalDateTime.now())
                .build());
        log.info("按章合并完成 bookKey={} canonical={} merged={} moved={} replaced={} dropped={}",
                canonical.getBookKey(), canonicalId, dupId, moved, replaced, droppedCount);
        return new MergeResult(canonicalId, dupId, canonical.getBookKey(), moved, replaced, droppedCount,
                false, dropped, false, null, favoritesAffected, progressAffected);
    }

    /** 重排 sequence_no，并同步主记录字数。 */
    @Transactional
    public void refreshChapterOrdering(Long articleId) {
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId);
        chapters.sort(Comparator
                .comparing((NovelChapter chapter) -> chapter.getChapterNo() == null ? Integer.MAX_VALUE : chapter.getChapterNo())
                .thenComparing(chapter -> chapter.getId() == null ? Long.MAX_VALUE : chapter.getId()));
        long words = 0;
        int sequence = 0;
        for (NovelChapter chapter : chapters) {
            sequence++;
            chapter.setSequenceNo(sequence);
            if (chapter.getSourceChapterNo() == null) {
                chapter.setSourceChapterNo(chapter.getChapterNo());
            }
            words += chapter.getWordCount() == null ? 0 : chapter.getWordCount();
            chapterRepository.save(chapter);
        }
        long totalWords = words;
        articleRepository.findById(articleId).ifPresent(article -> {
            article.setWordCount(totalWords);
            articleRepository.save(article);
        });
    }

    private MergeResult blocked(NovelArticle main, NovelArticle other, boolean preview, String reason) {
        return new MergeResult(main.getId(), other.getId(), main.getBookKey(), 0, 0, 0, preview,
                List.of(), true, reason, 0, 0);
    }

    static void redirectProgress(NovelReadingProgress progress, NovelChapter target) {
        if (target == null) return;
        if (target.getContentHash() == null || !target.getContentHash().equals(progress.getContentHash())) {
            progress.setParagraphIndex(0);
            progress.setParagraphOffset(0);
            progress.setFinishedAt(null);
        }
        progress.setChapterId(target.getId());
        progress.setChapterNo(target.getChapterNo());
        progress.setContentHash(target.getContentHash());
    }

    void migrateUserData(Long canonicalId, Long dupId, Map<Long, NovelChapter> redirects) {
        for (var favorite : favoriteRepository.findByArticleId(dupId)) {
            if (favoriteRepository.findByUserIdAndArticleId(favorite.getUserId(), canonicalId).isPresent()) {
                favoriteRepository.delete(favorite);
            } else {
                favorite.setArticleId(canonicalId);
                favoriteRepository.save(favorite);
            }
        }
        favoriteRepository.flush();
        var tags = articleTagRepository.findByArticleId(canonicalId).stream()
                .map(tag -> tag.getTagId()).collect(java.util.stream.Collectors.toSet());
        for (var tag : articleTagRepository.findByArticleId(dupId)) {
            if (tags.add(tag.getTagId())) {
                tag.setArticleId(canonicalId);
                articleTagRepository.save(tag);
            }
        }
        articleTagRepository.flush();

        for (var progress : progressRepository.findByArticleId(canonicalId)) {
            redirectProgress(progress, redirects.get(progress.getChapterId()));
        }
        for (var progress : progressRepository.findByArticleId(dupId)) {
            var target = progressRepository.findByUserIdAndArticleId(progress.getUserId(), canonicalId).orElse(null);
            if (target != null) {
                boolean newer = progress.getLastReadAt() != null
                        && (target.getLastReadAt() == null || progress.getLastReadAt().isAfter(target.getLastReadAt()));
                if (!newer) {
                    progressRepository.delete(progress);
                    continue;
                }
                // 先释放 (user_id, article_id) 唯一键，再将较新的进度移入主记录。
                progressRepository.delete(target);
                progressRepository.flush();
            }
            redirectProgress(progress, redirects.get(progress.getChapterId()));
            progress.setArticleId(canonicalId);
            progressRepository.save(progress);
        }
        progressRepository.flush();
    }

    private Map<String, NovelChapter> indexChapters(List<NovelChapter> chapters) {
        Map<String, NovelChapter> index = new HashMap<>();
        for (NovelChapter chapter : chapters) {
            if (chapter.getContentHash() != null && !chapter.getContentHash().isBlank()) {
                index.putIfAbsent("hash:" + chapter.getContentHash(), chapter);
            }
            String key = NovelBookKeys.chapterKey(chapter.getTitle(), chapter.getChapterNo());
            if (key != null) {
                index.putIfAbsent("key:" + key, chapter);
            }
        }
        return index;
    }

    private NovelChapter matchChapter(Map<String, NovelChapter> byKey, Map<String, NovelChapter> bySource,
                                      NovelChapter dupChapter) {
        if (dupChapter.getContentHash() != null) {
            NovelChapter matched = byKey.get("hash:" + dupChapter.getContentHash());
            if (matched != null) {
                return matched;
            }
        }
        String key = NovelBookKeys.chapterKey(dupChapter.getTitle(), dupChapter.getChapterNo());
        if (key != null) {
            NovelChapter matched = byKey.get("key:" + key);
            if (matched != null) {
                return matched;
            }
        }
        if (dupChapter.getSourceId() != null) {
            return bySource.get(dupChapter.getSourceId());
        }
        return null;
    }

    /**
     * 章节择优：READY 优先于 PENDING → 字数多优先（差距 10% 内视为相同）→ 站点优先级更小优先。
     */
    private boolean shouldReplace(NovelArticle canonical, NovelChapter canonicalChapter,
                                  NovelArticle dup, NovelChapter dupChapter) {
        boolean canonicalReady = "READY".equalsIgnoreCase(canonicalChapter.getContentState());
        boolean dupReady = "READY".equalsIgnoreCase(dupChapter.getContentState());
        if (dupReady != canonicalReady) {
            return dupReady;
        }
        long canonicalWords = canonicalChapter.getWordCount() == null ? 0 : canonicalChapter.getWordCount();
        long dupWords = dupChapter.getWordCount() == null ? 0 : dupChapter.getWordCount();
        if (dupWords > canonicalWords * (1 + WORD_TOLERANCE)) {
            return true;
        }
        if (canonicalWords > dupWords * (1 + WORD_TOLERANCE)) {
            return false;
        }
        return priorityOf(dup.getSiteCode()) < priorityOf(canonical.getSiteCode());
    }

    private Map<String, Object> chapterBrief(NovelChapter chapter) {
        Map<String, Object> brief = new LinkedHashMap<>();
        brief.put("id", chapter.getId());
        brief.put("title", chapter.getTitle());
        brief.put("words", chapter.getWordCount());
        brief.put("sourceId", chapter.getSourceId());
        return brief;
    }

    /**
     * 重复组扫描（只读）：按 book_key 分组返回每组评分，供人工 dry-run 核对（§B4.2）。
     */
    public List<Map<String, Object>> scanDuplicates(String bookKey) {
        List<String> keys = bookKey == null || bookKey.isBlank()
                ? articleRepository.findDuplicateBookKeys()
                : List.of(bookKey);
        List<Map<String, Object>> groups = new ArrayList<>();
        for (String key : keys) {
            List<NovelArticle> articles = articleRepository.findByBookKeyOrderByIdAsc(key);
            if (articles.size() < 2) {
                continue;
            }
            List<ArticleStat> stats = articles.stream().map(this::statOf).toList();
            List<Map<String, Object>> items = stats.stream()
                    .sorted(Comparator
                            .comparingInt(ArticleStat::chapters).reversed()
                            .thenComparing(ArticleStat::words, Comparator.reverseOrder())
                            .thenComparingInt(ArticleStat::priority)
                            .thenComparing(stat -> stat.article().getId()))
                    .map(stat -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", stat.article().getId());
                        item.put("siteCode", stat.article().getSiteCode());
                        item.put("sourceId", stat.article().getSourceId());
                        item.put("title", stat.article().getTitle());
                        item.put("author", stat.article().getAuthor());
                        item.put("chapters", stat.chapters());
                        item.put("words", stat.words());
                        item.put("dedupePriority", stat.priority());
                        return item;
                    })
                    .toList();
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("bookKey", key);
            group.put("copies", articles.size());
            group.put("canonicalId", chooseCanonical(stats).article().getId());
            // L2 = 同一站点内系列 + 单帖；L1 = 跨站同书（§B4.1）。整改按 L2 → L1 顺序执行。
            boolean sameSite = articles.stream()
                    .map(NovelArticle::getSiteCode)
                    .distinct()
                    .count() == 1;
            group.put("level", sameSite ? "L2" : "L1");
            group.put("ignored", isIgnored(key));
            group.put("articles", items);
            groups.add(group);
        }
        // L2 先于 L1（§B4.5：先同站系列+单帖，再跨站）
        groups.sort(Comparator
                .comparing((Map<String, Object> group) -> "L2".equals(group.get("level")) ? 0 : 1)
                .thenComparing(group -> String.valueOf(group.get("bookKey"))));
        return groups;
    }

    /**
     * 合并某个 book_key 的全部重复来源；dryRun=true 只返回预览。
     * 主记录按 §B3.6 规则选出，其余逐个并入后删除。
     */
    @Transactional
    public List<MergeResult> mergeBookKey(String bookKey, boolean dryRun) {
        if (isIgnored(bookKey)) {
            log.info("bookKey 在 L4 白名单中，跳过合并: {}", bookKey);
            return List.of();
        }
        List<NovelArticle> articles = articleRepository.findByBookKeyOrderByIdAsc(bookKey);
        if (articles.size() < 2) {
            return List.of();
        }
        List<ArticleStat> stats = articles.stream().map(this::statOf).toList();
        ArticleStat canonical = chooseCanonical(stats);
        List<MergeResult> results = new ArrayList<>();
        for (ArticleStat stat : stats) {
            if (Objects.equals(stat.article().getId(), canonical.article().getId())) {
                continue;
            }
            results.add(mergeArticleInto(canonical.article().getId(), stat.article().getId(), dryRun));
        }
        return results;
    }

    // ---------------------------------------------------------------- L4 白名单

    public boolean isIgnored(String bookKey) {
        return bookKey != null && ignoreRepository.existsById(bookKey);
    }

    /** 标记为 L4（同名不同书），此后不再参与自动合并与整本跳过。 */
    @Transactional
    public Map<String, Object> ignore(String bookKey, String reason) {
        if (bookKey == null || bookKey.isBlank()) {
            throw new IllegalArgumentException("bookKey 不能为空");
        }
        NovelDedupeIgnore saved = ignoreRepository.save(NovelDedupeIgnore.builder()
                .bookKey(bookKey)
                .reason(reason)
                .createdAt(LocalDateTime.now())
                .build());
        mergeLogRepository.save(NovelMergeLog.builder()
                .bookKey(bookKey)
                .canonicalId(0L)
                .mergedId(0L)
                .action("SKIP_L4")
                .detail(toJson(Map.of("reason", reason == null ? "" : reason)))
                .createdAt(LocalDateTime.now())
                .build());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("bookKey", saved.getBookKey());
        view.put("reason", saved.getReason());
        view.put("createdAt", saved.getCreatedAt());
        return view;
    }

    @Transactional
    public void unignore(String bookKey) {
        ignoreRepository.deleteById(bookKey);
        log.info("已移除 L4 白名单: {}", bookKey);
    }

    public List<Map<String, Object>> listIgnored() {
        return ignoreRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(item -> {
                    Map<String, Object> view = new LinkedHashMap<>();
                    view.put("bookKey", item.getBookKey());
                    view.put("reason", item.getReason());
                    view.put("createdAt", item.getCreatedAt());
                    return view;
                })
                .toList();
    }

    /**
     * 单组事务（REQUIRES_NEW）：整改批量执行时，一组失败只回滚这一组（§B4.3）。
     * 必须由其它 bean 调用才会经过代理，故放在批量服务里调用本方法。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<MergeResult> mergeGroupNewTx(String bookKey, boolean dryRun) {
        return mergeBookKey(bookKey, dryRun);
    }

    static String previewId(List<MergeResult> plan) {
        return java.util.UUID.nameUUIDFromBytes(plan.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<MergeResult> mergeReviewed(String bookKey, String expected) {
        lockNewBook(bookKey);
        List<MergeResult> plan = mergeBookKey(bookKey, true);
        if (!previewId(plan).equals(expected)) {
            throw new IllegalStateException("重复组或处理计划已变化，请重新预览");
        }
        List<MergeResult> results = new ArrayList<>();
        for (MergeResult item : plan) {
            if (item.blocked()) {
                results.add(item);
                continue;
            }
            MergeResult result = mergeArticleInto(item.canonicalId(), item.mergedId(), false);
            if (result.blocked() || result.chaptersMoved() != item.chaptersMoved()
                    || result.chaptersReplaced() != item.chaptersReplaced()
                    || !result.droppedChapters().equals(item.droppedChapters())) {
                throw new IllegalStateException("多副本间存在交叉变更，本组已回滚，请核对章节");
            }
            results.add(result);
        }
        return results;
    }

    // ---------------------------------------------------------------- 验收

    /** §B4.3 阶段 7 的验收检查（只读）。 */
    public Map<String, Object> verify() {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> duplicateKeys = articleRepository.findDuplicateBookKeys();
        List<String> effective = duplicateKeys.stream().filter(key -> !isIgnored(key)).toList();
        result.put("duplicateGroups", effective.size());
        CHECKS.forEach((type, query) -> {
            Number count = (Number) entityManager.createNativeQuery("SELECT count(*) FROM (" + query + ") issues")
                    .getSingleResult();
            result.put(type, count.longValue());
        });
        result.put("duplicateBookKeys", effective);
        return result;
    }

    // 每行对应一个异常，汇总和分页共用判定条件。
    private static final Map<String, String> CHECKS = Map.of(
            "chapterNoDuplicateArticles", """
                SELECT article_id, min(id) AS ref_id,
                       concat('章号 ', coalesce(cast(chapter_no as text), '未设置'), ' 出现 ', count(*), ' 次') AS reason
                FROM novel_chapter GROUP BY article_id, chapter_no HAVING count(*) > 1
                """,
            "segmentArticleMismatch", """
                SELECT c.article_id, s.id AS ref_id,
                       concat('正文分段 #', s.id, ' 记录为作品 #', s.article_id, '，章节 #', c.id, ' 属于本书') AS reason
                FROM novel_content_segment s JOIN novel_chapter c ON c.id = s.chapter_id
                WHERE s.article_id <> c.article_id
                """,
            "progressDangling", """
                SELECT p.article_id, p.id AS ref_id,
                       concat('进度 #', p.id, CASE WHEN c.id IS NULL THEN ' 找不到章节 ' ELSE ' 指向其他作品的章节 ' END,
                              p.chapter_id) AS reason
                FROM novel_reading_progress p LEFT JOIN novel_chapter c ON c.id = p.chapter_id
                WHERE c.id IS NULL OR c.article_id <> p.article_id
                """,
            "articlesMissingBookKey", """
                SELECT id AS article_id, id AS ref_id, '已有作者但缺少作品排重标识' AS reason FROM novel_article
                WHERE (book_key IS NULL OR book_key = '') AND author IS NOT NULL AND trim(author) <> ''
                """,
            "synopsisSuspectGroups", """
                SELECT article_id, min(id) AS ref_id,
                       concat('来源 ', split_part(source_id, '_c', 1), ' 拆出 ', count(*), ' 章，平均 ',
                              round(avg(word_count)), ' 字，疑似梗概') AS reason
                FROM novel_chapter WHERE source_id ~ '_c[0-9]+$'
                GROUP BY article_id, split_part(source_id, '_c', 1)
                HAVING count(*) >= 20 AND avg(word_count) < 800
                """);

    public record Issue(Long articleId, String title, String reason) {}

    @Transactional(readOnly = true)
    public List<Issue> issues(String type, int page) {
        String query = CHECKS.get(type);
        if (query == null || page < 1 || page > Integer.MAX_VALUE / 30) {
            throw new IllegalArgumentException("检查类型或页码不正确");
        }
        List<?> rows = entityManager.createNativeQuery("SELECT i.article_id, a.title, i.reason FROM (" + query
                        + ") i LEFT JOIN novel_article a ON a.id=i.article_id ORDER BY i.article_id, i.ref_id")
                .setFirstResult((page - 1) * 30).setMaxResults(30).getResultList();
        return rows.stream().map(value -> {
            Object[] row = (Object[]) value;
            return new Issue(row[0] == null ? null : ((Number) row[0]).longValue(), (String) row[1], (String) row[2]);
        }).toList();
    }

    public int priorityOf(String siteCode) {        if (siteCode == null) {
            return 100;
        }
        return siteRepository.findById(siteCode)
                .map(CrawlerSite::getDedupePriority)
                .orElse(100);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }
}
