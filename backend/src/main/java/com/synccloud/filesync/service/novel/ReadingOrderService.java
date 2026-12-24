package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 阅读顺序重建（需求 #1）。
 *
 * <p>旧实现 {@code NovelDedupeService#refreshChapterOrdering} 按 {@code chapter_no} 排序后重编
 * {@code sequence_no}，等于把两个来源的章号「拉链式」穿插后再固化 —— 这就是目录交错的根因。</p>
 *
 * <p>这里改用<b>整数二元组排序键</b> {@code (unitIndex, sitePriority, sourceSeq)}，不做小数插值：</p>
 * <ul>
 *   <li>{@code unitIndex}：一个阅读单元 = 一对已判重的章，或一个未配对的单章；</li>
 *   <li>非主轴来源的独有章「继承同源前一条已定位章的 unit」，等价于按原站顺序穿插（决策 D2），
 *       但不会与锚点冲突（实测 896 有 11 章番外用插值算法会算出前后矛盾）；</li>
 *   <li>最终把 {@code sequence_no} 重编为 1..N。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReadingOrderService {

    private final NovelChapterRepository chapterRepository;
    private final ChapterMatcher chapterMatcher;

    /** 重建结果。 */
    public record OrderResult(int before, int after, int units, int conflicts,
                              List<Map<String, Object>> conflictList) {
    }

    /** 预演：只算顺序不落库。 */
    public OrderResult preview(Long articleId) {
        Plan plan = plan(articleId);
        if (plan == null) {
            return new OrderResult(0, 0, 0, 0, List.of());
        }
        return new OrderResult(plan.ordered().size(), plan.ordered().size(),
                plan.units(), plan.conflicts(), plan.conflictList());
    }

    @Transactional
    public OrderResult rebuild(Long articleId) {
        Plan plan = plan(articleId);
        if (plan == null) {
            return new OrderResult(0, 0, 0, 0, List.of());
        }
        int sequence = 1;
        for (NovelChapter chapter : plan.ordered()) {
            chapter.setSequenceNo(sequence++);
        }
        chapterRepository.saveAll(plan.ordered());
        log.info("阅读顺序重建完成 article={} chapters={} units={} conflicts={}",
                articleId, plan.ordered().size(), plan.units(), plan.conflicts());
        return new OrderResult(plan.ordered().size(), sequence - 1, plan.units(),
                plan.conflicts(), plan.conflictList());
    }

    private record Plan(List<NovelChapter> ordered, int units, int conflicts,
                        List<Map<String, Object>> conflictList) {
    }

    private Plan plan(Long articleId) {
        // 包含已软合并的行：它们是「非主轴来源」残留章的定位锚点（见 findByArticleIdForOrdering）
        List<NovelChapter> allRows = chapterRepository.findByArticleIdForOrdering(articleId);
        List<NovelChapter> chapters = new ArrayList<>();
        Map<Long, Long> mergedKeepOf = new HashMap<>();
        for (NovelChapter row : allRows) {
            if (row.getMergedIntoId() != null) {
                mergedKeepOf.put(row.getId(), row.getMergedIntoId());
                continue;
            }
            if ("collection".equalsIgnoreCase(row.getChapterRole())) {
                continue; // 合集章等切分，不参与排序
            }
            chapters.add(row);
        }
        if (chapters.isEmpty()) {
            return null;
        }
        // 定位要看到「同一个来源的完整序列」，因此按来源分组时把已合并行也放进去
        Map<String, List<NovelChapter>> bySite = new LinkedHashMap<>();
        for (NovelChapter row : allRows) {
            if ("collection".equalsIgnoreCase(row.getChapterRole())) {
                continue;
            }
            bySite.computeIfAbsent(siteOf(row), key -> new ArrayList<>()).add(row);
        }
        String spineSite = pickSpineSite(bySite);
        List<NovelChapter> spine = new ArrayList<>(bySite.getOrDefault(spineSite, List.of()));
        spine.removeIf(row -> row.getMergedIntoId() != null);
        spine.sort(Comparator.comparingInt(ReadingOrderService::sourceOrder)
                .thenComparing(NovelChapter::getId));

        // 配对的对方章与主轴共享 unit
        Map<Long, Integer> unitOf = new HashMap<>();
        for (int i = 0; i < spine.size(); i++) {
            unitOf.put(spine.get(i).getId(), i);
        }
        for (ChapterMatcher.Match match : chapterMatcher.matchArticle(articleId)) {
            Integer unit = unitOf.get(match.keep().getId());
            if (unit != null) {
                unitOf.put(match.dup().getId(), unit);
            }
        }
        // 已合并行：直接继承保留章的 unit，这样「同源残留章」的 carry 才有锚点
        for (NovelChapter row : allRows) {
            Long keepId = mergedKeepOf.get(row.getId());
            if (keepId != null) {
                Integer unit = unitOf.get(keepId);
                if (unit != null) {
                    unitOf.put(row.getId(), unit);
                }
            }
        }

        // 主轴章号 → unit：未配对的对手章如果章号能对上，直接落到那一 unit，
        // 否则会一路 carry 到 0，出现「pixiv 25章排在第1章后面」这种错位。
        Map<Integer, Integer> spineUnitByNo = new HashMap<>();
        for (int i = 0; i < spine.size(); i++) {
            spineUnitByNo.putIfAbsent(spine.get(i).getChapterNo(), i);
        }

        // 非主轴来源：没有配对的章继承「同源前一条已定位章」的 unit
        int lastNo = spineUnitByNo.keySet().stream().filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue).max().orElse(Integer.MAX_VALUE);
        int conflicts = 0;
        List<Map<String, Object>> conflictList = new ArrayList<>();
        for (Map.Entry<String, List<NovelChapter>> entry : bySite.entrySet()) {
            if (entry.getKey().equals(spineSite)) {
                continue;
            }
            List<NovelChapter> others = new ArrayList<>(entry.getValue());
            others.sort(Comparator.comparingInt(ReadingOrderService::sourceOrder)
                    .thenComparing(NovelChapter::getId));
            int carry = 0;
            int previous = -1;
            for (NovelChapter chapter : others) {
                Integer matched = unitOf.get(chapter.getId());
                if (matched != null) {
                    carry = Math.max(carry, matched);
                } else {
                    Integer byNo = spineUnitByNo.get(chapter.getChapterNo());
                    int unit = byNo != null ? byNo : carry;
                    if (chapter.getChapterNo() != null && chapter.getChapterNo() > lastNo) {
                        unit = spine.size() - 1;
                    }
                    unitOf.put(chapter.getId(), unit);
                    carry = Math.max(carry, unit);
                }
                int current = unitOf.get(chapter.getId());
                // 已软合并的行是「锚定」的（unit 来自保留章），不参与 carry 冲突统计；
                // 否则一本合并过 126 章的书会报出几十条假冲突，把真正的定序问题埋掉
                if (chapter.getMergedIntoId() != null) {
                    previous = Math.max(previous, current);
                    continue;
                }
                if (current < previous) {
                    conflicts++;
                    if (conflictList.size() < 20) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("chapterId", chapter.getId());
                        item.put("title", chapter.getTitle());
                        item.put("sourceSite", entry.getKey());
                        item.put("reason", "source_order_violates_alignment");
                        conflictList.add(item);
                    }
                }
                previous = Math.max(previous, current);
            }
        }

        // 最终排序：unit → 来源优先级 → 源内序号
        List<NovelChapter> ordered = new ArrayList<>(chapters);
        ordered.sort(Comparator
                .comparingInt((NovelChapter c) -> unitOf.getOrDefault(c.getId(), Integer.MAX_VALUE))
                .thenComparingInt(c -> ChapterMatcher.sitePriority(c.getSourceSite()))
                .thenComparingInt(ReadingOrderService::sourceOrder)
                .thenComparing(NovelChapter::getId));

        int sequence = 1;
        for (NovelChapter chapter : ordered) {
            chapter.setSequenceNo(sequence++);
        }
        return new Plan(ordered, spine.size(), conflicts, conflictList);
    }

    private static String siteOf(NovelChapter chapter) {
        String site = chapter.getSourceSite();
        return site == null || site.isBlank() ? "unknown" : site;
    }

    /**
     * 主轴来源：按「来源优先级」选，**不是**按章数选。
     *
     * <p>为什么不能按章数：896 的 pixiv 有 228 章 > uaa 169 章，若按章数选主轴就会用 pixiv 的顺序；
     * 而 pixiv 存量的 {@code source_seq} 是按 {@code source_id} 升序回填的，与它真实的目录顺序不一致
     * （实测 152 处单元反序）。uaa 的 source_id 是递增的章节 id，顺序可靠。</p>
     */
    private static String pickSpineSite(Map<String, List<NovelChapter>> bySite) {
        return bySite.keySet().stream()
                .min(java.util.Comparator
                        .comparingInt(ChapterMatcher::sitePriority)
                        .thenComparing(site -> -bySite.get(site).size()))
                .orElse(null);
    }

    /** 源内顺序：优先 source_seq，缺失时退 sequence_no / chapterNo。 */
    private static int sourceOrder(NovelChapter chapter) {
        if (chapter.getSourceSeq() != null) {
            return chapter.getSourceSeq();
        }
        if (chapter.getSequenceNo() != null) {
            return chapter.getSequenceNo();
        }
        return chapter.getChapterNo() == null ? 0 : chapter.getChapterNo();
    }
}
