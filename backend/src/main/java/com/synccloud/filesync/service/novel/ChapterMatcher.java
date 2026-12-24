package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.service.NovelContentReadService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 跨来源章节判重（需求 #1 的核心算法）。
 *
 * <p>为什么不能只比标题/hash：同一章在 uaa 与 pixiv 的正文只差标点风格
 * （uaa 用 {@code “”}、pixiv 用 {@code 「」}；uaa 用 {@code …………}、pixiv 用 {@code ■}），
 * 逐字 hash 必然不等；标题又是「第1章 封了」对「1-6章」，粒度都对不上。</p>
 *
 * <p>实测（10 本书、1628 个 uaa 章）结论：</p>
 * <ul>
 *   <li>折叠标点后取<b>字二元组 Dice ≥ 0.90 且互为最优</b>，命中 542 对，抽样 14/14 正确；</li>
 *   <li>UAA / Pixiv 的同名缩写版另按短文覆盖率判断，仍要求正文互为最佳；</li>
 *   <li>合集章（一个 post 打包多章）章级 Dice 只有 0.22~0.36，识别不了 —— 交给
 *       {@link CollectionSplitter} 先切分。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChapterMatcher {

    /** 自动合并阈值。实测同一章 0.95+、无关章节 <0.6，0.85~0.95 之间几乎无样本。 */
    public static final double DICE_MERGE = 0.90;
    /** 仅标记「疑似」，需人工确认。 */
    public static final double DICE_SUSPECT = 0.85;
    /** 候选预筛：字数差比例。 */
    public static final double WORD_BAND = 0.15;
    /** 候选预筛：折叠后长度比。 */
    public static final double LEN_BAND = 0.65;

    public static final double TITLE_COVERAGE = 0.80;
    private static final String NUMBER = "[0-9零〇一二三四五六七八九十百千万两]+";
    private static final Pattern VOLUME_CHAPTER = Pattern.compile(
            "^(?:第?" + NUMBER + "卷|卷" + NUMBER + ")?(?:第?" + NUMBER + "[章节话回])");
    private static final Pattern NUMBER_ONLY = Pattern.compile("第?" + NUMBER + "[卷章节话回]?");

    // 仅用于正文比对和人工复核，避免放宽书级跳过规则。
    public static String titleKey(String title) {
        if (title == null) return null;
        String key = fold(java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFKC));
        key = VOLUME_CHAPTER.matcher(key).replaceFirst("");
        return key.isEmpty() || NUMBER_ONLY.matcher(key).matches() ? null : key;
    }

    private final NovelChapterRepository chapterRepository;
    private final NovelContentReadService contentReader;

    /** 一对已判定为同一章的记录；keep 为保留方（正文更长 / 主轴来源）。 */
    public record Match(NovelChapter keep, NovelChapter dup, double dice, double coverage) {
        public String reason() {
            return dice >= DICE_MERGE ? "content_dice" : "title_coverage";
        }
    }

    /** 扫描整本书，返回互为最优的跨来源匹配对。 */
    public List<Match> matchArticle(Long articleId) {
        Map<String, List<NovelChapter>> bySite = groupBySite(
                chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId));
        if (bySite.size() < 2) {
            return List.of();
        }
        String spineSite = pickSpineSite(bySite);
        List<NovelChapter> spine = bySite.get(spineSite);
        List<Match> result = new ArrayList<>();
        for (Map.Entry<String, List<NovelChapter>> entry : bySite.entrySet()) {
            if (entry.getKey().equals(spineSite)) {
                continue;
            }
            result.addAll(matchPair(spine, entry.getValue()));
        }
        return result;
    }

    /** 两组章节之间做互为最优匹配。 */
    public List<Match> matchPair(List<NovelChapter> spine, List<NovelChapter> others) {
        if (spine.isEmpty() || others.isEmpty()) return List.of();
        List<Body> bodies = spine.stream().map(this::body).filter(java.util.Objects::nonNull).toList();
        Map<Long, Best> left = new HashMap<>();
        Map<Long, Best> right = new LinkedHashMap<>();
        List<Body> candidates = others.stream().map(this::body).filter(java.util.Objects::nonNull).toList();
        for (Body dup : candidates) {
            NovelChapter chapter = dup.chapter;
            for (Body keep : bodies) {
                boolean shortText = Math.min(dup.grams.length, keep.grams.length) + 1 < MIN_TEXT_LEN;
                if (shortText && !dup.raw.equals(keep.raw)) continue;
                boolean cross = "uaa".equals(keep.chapter.getSourceSite()) && "pixiv".equals(chapter.getSourceSite());
                boolean sameTitle = cross && keep.title != null && keep.title.equals(dup.title);
                int shorter = Math.min(dup.grams.length, keep.grams.length);
                int total = dup.grams.length + keep.grams.length;
                if (!shortText && !sameTitle && (cross ? 2.0 * shorter < DICE_MERGE * total
                        : !passesPrefilter(dup.words(), keep.words(), dup.grams.length + 1, keep.grams.length + 1))) continue;
                int common = shortText ? shorter : intersection(dup.grams, keep.grams);
                double score = shortText ? 1.0 : 2.0 * common / total;
                double coverage = shortText ? 1.0 : (double) common / shorter;
                if (score < DICE_MERGE && !(sameTitle && coverage >= TITLE_COVERAGE)) continue;
                Match match = new Match(keep.chapter, chapter, score, coverage);
                left.computeIfAbsent(keep.chapter.getId(), ignored -> new Best()).accept(match, keep, dup);
                right.computeIfAbsent(chapter.getId(), ignored -> new Best()).accept(match, keep, dup);
            }
        }
        List<Match> result = new ArrayList<>();
        for (Best best : right.values()) {
            Best reverse = left.get(best.match.keep().getId());
            boolean uaaFirst = "uaa".equals(best.match.keep().getSourceSite())
                    && "pixiv".equals(best.match.dup().getSourceSite());
            if (uaaFirst ? reverse.match.dice() != best.match.dice()
                    : best.tied || reverse.tied || best.match != reverse.match) continue;
            // 标题只决定能否降阈值。更相似的异名正文也能否决这对匹配。
            if (best.match.dice() < DICE_MERGE) {
                Body a = best.body;
                Body b = best.other;
                if (hasBetter(a, candidates, best.match.dice()) || hasBetter(b, bodies, best.match.dice())) continue;
            }
            result.add(best.match);
        }
        return result;
    }

    private static boolean hasBetter(Body target, List<Body> choices, double score) {
        for (Body candidate : choices) {
            int shorter = Math.min(target.grams.length, candidate.grams.length);
            int total = target.grams.length + candidate.grams.length;
            if (shorter + 1 < MIN_TEXT_LEN || 2.0 * shorter <= score * total) continue;
            if (2.0 * intersection(target.grams, candidate.grams) / total > score) return true;
        }
        return false;
    }

    private static class Best {
        Match match;
        Body body, other;
        boolean tied;

        private static Integer rank(Match pair) {
            return java.util.Objects.equals(pair.keep().getChapterNo(), pair.dup().getChapterNo()) ? 0 : 1;
        }

        void accept(Match next, Body keep, Body dup) {
            if (match == null || next.dice() > match.dice()) {
                match = next;
                tied = false;
            } else if (next.dice() == match.dice()) {
                tied = true;
                if (rank(next).compareTo(rank(match)) < 0) match = next;
            }
            if (match == next) {
                body = keep;
                other = dup;
            }
        }
    }

    private record Body(NovelChapter chapter, long words, int[] grams, String raw, String title) {}

    private Body body(NovelChapter chapter) {
        String text = chapter.getContentText();
        if (text == null || text.isBlank()) text = contentReader.rawChapterText(chapter);
        String folded = fold(text);
        if (folded.isEmpty()) return null;
        long words = chapter.getWordCount() == null || chapter.getWordCount() <= 0
                ? folded.length() : chapter.getWordCount();
        return new Body(chapter, words, grams(folded), text, titleKey(chapter.getTitle()));
    }

    // 每章只构造一次有序二元组，双指针统计多重集交集。
    private static int[] grams(String text) {
        int[] result = new int[text.length() - 1];
        for (int i = 0; i < result.length; i++) result[i] = (text.charAt(i) << 16) | text.charAt(i + 1);
        java.util.Arrays.sort(result);
        return result;
    }

    private static int intersection(int[] a, int[] b) {
        int i = 0, j = 0, common = 0;
        while (i < a.length && j < b.length) {
            if (a[i] < b[j]) i++;
            else if (a[i] > b[j]) j++;
            else {
                common++;
                i++;
                j++;
            }
        }
        return common;
    }

    // ------------------------------------------------------------ 相似度

    /** 折叠：只保留汉字/字母/数字，标点与空白全丢（抹平两源标点风格差异）。 */
    public static String fold(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                builder.append(Character.toLowerCase(c));
            }
        }
        return builder.toString();
    }

    public static double dice(String a, String b) {
        if (a == null || b == null || a.length() < 2 || b.length() < 2) return 0.0;
        return 2.0 * intersection(grams(a), grams(b)) / (a.length() + b.length() - 2);
    }

    // ------------------------------------------------------------ 内部

    private static final int MIN_TEXT_LEN = 100;
    /** 来源优先级：数值越小越优先（主轴）。 */
    private static final List<String> SITE_PRIORITY = List.of("uaa", "pixiv");

    public static int sitePriority(String site) {
        if (site == null) {
            return SITE_PRIORITY.size();
        }
        String normalized = site.toLowerCase(Locale.ROOT);
        int index = SITE_PRIORITY.indexOf(normalized);
        return index < 0 ? SITE_PRIORITY.size() : index;
    }

    private static boolean passesPrefilter(long wordsA, long wordsB, int lenA, int lenB) {
        long maxWords = Math.max(Math.max(wordsA, wordsB), 1);
        if (Math.abs(wordsA - wordsB) > WORD_BAND * maxWords) {
            return false;
        }
        int minLen = Math.min(lenA, lenB);
        int maxLen = Math.max(lenA, lenB);
        return maxLen > 0 && (double) minLen / maxLen >= LEN_BAND;
    }

    private static Map<String, List<NovelChapter>> groupBySite(List<NovelChapter> chapters) {
        Map<String, List<NovelChapter>> bySite = new LinkedHashMap<>();
        for (NovelChapter chapter : chapters) {
            if (chapter.getMergedIntoId() != null) {
                continue;
            }
            bySite.computeIfAbsent(normalizeSite(chapter), key -> new ArrayList<>()).add(chapter);
        }
        return bySite;
    }

    private static String normalizeSite(NovelChapter chapter) {
        String site = chapter.getSourceSite();
        return site == null || site.isBlank() ? "unknown" : site.toLowerCase(Locale.ROOT);
    }

    private static String pickSpineSite(Map<String, List<NovelChapter>> bySite) {
        if (bySite.containsKey("uaa") && bySite.containsKey("pixiv")) return "uaa";
        return bySite.entrySet().stream()
                .max((a, b) -> {
                    int cmp = Integer.compare(a.getValue().size(), b.getValue().size());
                    if (cmp != 0) {
                        return cmp;
                    }
                    // 章数相同 → 优先级高的当主轴
                    return Integer.compare(sitePriority(b.getKey()), sitePriority(a.getKey()));
                })
                .map(Map.Entry::getKey)
                .orElse(null);
    }
}
