package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.WaterDetectRequest;
import com.synccloud.filesync.dto.WaterDetectResultDTO;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 灌水（注水）字块检测与规则自动生成。
 *
 * <p>不依赖模型，只用三类可解释信号：</p>
 * <ol>
 *   <li>域名/网址痕迹：uaa 点 com、www、http、.com/.net 等；</li>
 *   <li>站点宣传词：正版 / 首发 / 独家 / 防失联 / 收藏 / 阅读器 / 搬运 / 盗版…；</li>
 *   <li>跨章重复：同一句话在多个章节反复出现（正文不会这么写）。</li>
 * </ol>
 * 命中的句子会被建议成「正文替换规则」（字面量匹配、替换为空），
 * 生成后立即对阅读器生效，规则也可在「采集规则 → 正文规则」里继续编辑。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NovelWaterDetectService {

    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final CrawlerRuleService crawlerRuleService;

    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[。！？!?；;\\n])");
    private static final Pattern DOMAIN = Pattern.compile(
            "(?i)(?:[a-z0-9]{2,}\\s*[.．点·]\\s*(?:com|net|org|cc|vip|xyz|top|info|me|tv)"
                    + "|https?://|www\\.|[a-z0-9]{1,3}\\s+[a-z0-9]{1,3}\\s+[a-z0-9]{1,3}\\s*点)");
    private static final String[] PROMO_WORDS = {
            "正版", "首发", "独家", "防失联", "防走失", "收藏", "阅读器", "搬运", "转载", "盗版", "盗来",
            "网址", "域名", "发布页", "更新最快", "追更", "订阅", "书友", "老司机", "指路", "截图",
            "记住", "搜", "浏览器输入", "章节内容不全", "看全本", "隐藏情节"
    };
    private static final Pattern CJK = Pattern.compile("[\\p{IsHan}]");

    /** 站点特征片段：规则命中其一即视为「同一站点/同一类宣传」。 */
    private static final String[] PROMO_MARKERS = {
            "uaa", "有爱爱", "有愛愛", "友爱爱", "友愛愛", "爱爱", "愛愛",
            "爬站", "盗版", "盜版", "校对注", "原文在", "阅读中断", "内容不全",
            "未删版", "完整版", "移步", "删减", "缺失关键", "正版"
    };
    private static final String DOMAIN_MARKER = "<domain>";

    /** 检测：按书或按粘贴文本扫描，返回候选句。 */
    public WaterDetectResultDTO detect(WaterDetectRequest request) {
        if (request == null) {
            throw new BusinessException("检测参数不能为空");
        }
        int maxChapters = clamp(request.getMaxChapters(), 1, 500, 60);
        int minLength = clamp(request.getMinLength(), 2, 50, 6);
        int top = clamp(request.getTop(), 1, 200, 50);
        boolean skipCovered = request.getSkipCovered() == null || request.getSkipCovered();

        List<String> texts = new ArrayList<>();
        String articleTitle = null;
        if (request.getArticleId() != null) {
            NovelArticle article = articleRepository.findById(request.getArticleId())
                    .orElseThrow(() -> new BusinessException("小说不存在: " + request.getArticleId()));
            articleTitle = article.getTitle();
            texts.addAll(sampleChapterTexts(article.getId(), maxChapters));
            if (texts.isEmpty()) {
                throw new BusinessException("这本书还没有已入库正文，先采集章节后再检测");
            }
        } else if (request.getText() != null && !request.getText().isBlank()) {
            texts.add(request.getText());
        } else {
            throw new BusinessException("请选择小说或粘贴要检测的正文");
        }

        List<Map<String, Object>> existingRules = crawlerRuleService.listRules("replace");

        Map<String, Accumulator> buckets = new LinkedHashMap<>();
        long scannedChars = 0;
        for (String text : texts) {
            scannedChars += text == null ? 0 : text.length();
            scanText(text, minLength, buckets);
        }

        List<WaterDetectResultDTO.Candidate> candidates = new ArrayList<>();
        long estimated = 0;
        for (Accumulator item : buckets.values()) {
            if (item.chapterCount < 1) continue;
            int score = score(item);
            if (score < 40) continue;
            boolean covered = isCovered(item.text, existingRules);
            if (skipCovered && covered) continue;
            String reason = String.join("、", item.reasons);
            WaterDetectResultDTO.Candidate candidate = WaterDetectResultDTO.Candidate.builder()
                    .text(item.text)
                    .normalized(item.normalized)
                    .occurrences(item.occurrences)
                    .chapterCount(item.chapterCount)
                    .score(score)
                    .reason(reason)
                    .suggestedName("灌水-" + abbreviate(item.text, 12))
                    .covered(covered)
                    .build();
            candidates.add(candidate);
            estimated += (long) item.occurrences * item.text.length();
        }
        candidates.sort(Comparator
                .comparingInt(WaterDetectResultDTO.Candidate::getScore).reversed()
                .thenComparing(Comparator.comparingInt(WaterDetectResultDTO.Candidate::getChapterCount).reversed())
                .thenComparing(Comparator.comparingInt(WaterDetectResultDTO.Candidate::getOccurrences).reversed()));
        if (candidates.size() > top) {
            candidates = new ArrayList<>(candidates.subList(0, top));
        }

        return WaterDetectResultDTO.builder()
                .articleId(request.getArticleId())
                .articleTitle(articleTitle)
                .scannedChapters(texts.size())
                .scannedChars(scannedChars)
                .candidateCount(candidates.size())
                .estimatedRemovedChars(estimated)
                .candidates(candidates)
                .build();
    }

    /**
     * 把选中的句子生成正文替换规则（字面量、替换为空）。
     *
     * <p>候选句允许在页面上**手工编辑**后再生成规则：编辑后的文本由前端原样传到这里。
     * 只要调用方显式提交，就视为「用户已确认」，不再被 {@link #isCovered} 拦掉
     * —— 用户可能是在把整句改成更通用的片段（例如把整句改成一个域名关键字），
     * 这种情况恰恰需要新增规则。只想避免重复时，前端会先按 covered 过滤。</p>
     *
     * @return 实际新增条数
     */
    public int generateRules(List<String> texts) {
        return generateRules(texts, true);
    }

    /**
     * @param texts              要生成规则的句子（可来自页面编辑）
     * @param skipExisting       是否跳过已被现有规则覆盖的句子；用户手工编辑时应传 false
     * @return 实际新增条数
     */
    public int generateRules(List<String> texts, boolean skipExisting) {
        if (texts == null || texts.isEmpty()) {
            throw new BusinessException("请选择要生成规则的句子");
        }
        List<Map<String, Object>> existing = crawlerRuleService.listRules("replace");
        int order = existing.size();
        int created = 0;
        Set<String> seen = new HashSet<>();
        for (String raw : texts) {
            String text = raw == null ? "" : raw.trim();
            if (text.length() < 2 || !seen.add(text)) continue;
            if (skipExisting && isCovered(text, existing)) continue;
            Map<String, Object> rule = new LinkedHashMap<>();
            rule.put("name", "灌水-" + abbreviate(text, 12));
            rule.put("group", "灌水自动生成");
            rule.put("isEnabled", true);
            rule.put("isRegex", false);
            rule.put("pattern", text);
            rule.put("replacement", "");
            rule.put("scope", "content");
            rule.put("scopeContent", true);
            rule.put("scopeTitle", false);
            rule.put("order", order++);
            crawlerRuleService.createRule("replace", rule);
            created++;
        }
        log.info("灌水规则生成完成: 请求 {} 条, 新增 {} 条", texts.size(), created);
        return created;
    }

    private List<String> sampleChapterTexts(Long articleId, int maxChapters) {
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId);
        List<NovelChapter> withContent = chapters.stream()
                .filter(chapter -> chapter.getContentText() != null && !chapter.getContentText().isBlank())
                .toList();
        if (withContent.isEmpty()) return List.of();
        if (withContent.size() <= maxChapters) {
            return withContent.stream().map(NovelChapter::getContentText).toList();
        }
        // 均匀抽样：书头和书尾的注水形态不同，别只扫前 N 章
        List<String> texts = new ArrayList<>(maxChapters);
        double step = (double) withContent.size() / maxChapters;
        for (int i = 0; i < maxChapters; i++) {
            texts.add(withContent.get((int) Math.floor(i * step)).getContentText());
        }
        return texts;
    }

    private void scanText(String text, int minLength, Map<String, Accumulator> buckets) {
        if (text == null || text.isBlank()) return;
        Set<String> seenInChapter = new HashSet<>();
        for (String raw : SENTENCE_SPLIT.split(text)) {
            String sentence = raw == null ? "" : raw.trim();
            if (sentence.length() < minLength || sentence.length() > 160) continue;
            if (CJK.matcher(sentence).find() == false) continue;
            String normalized = normalize(sentence);
            if (normalized.length() < minLength) continue;

            Accumulator item = buckets.computeIfAbsent(normalized, key -> new Accumulator(sentence, normalized));
            item.occurrences++;
            if (seenInChapter.add(normalized)) {
                item.chapterCount++;
            }
            item.collectReasons();
        }
    }

    private String normalize(String sentence) {
        String normalized = Normalizer.normalize(sentence, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\u3000]+", "")
                .replaceAll("[，,。.！!？?；;：:、“”\"'（）()《》<>【】\\[\\]]", "");
        return normalized;
    }

    private int score(Accumulator item) {
        int score = 0;
        if (DOMAIN.matcher(item.text).find() || DOMAIN.matcher(item.normalized).find()) {
            score += 45;
        }
        int promoHits = 0;
        for (String word : PROMO_WORDS) {
            if (item.normalized.contains(word)) promoHits++;
        }
        score += Math.min(30, promoHits * 12);
        if (item.chapterCount >= 3) {
            score += 25;
        } else if (item.chapterCount == 2) {
            score += 15;
        }
        if (item.text.length() <= 40 && item.chapterCount >= 2) {
            score += 10;
        }
        // 同一句在一章里出现 3 次以上也不正常（正文不会复读）
        if (item.occurrences >= 3 && item.chapterCount == 1) {
            score += 10;
        }
        return Math.min(100, score);
    }

    /**
     * 判断候选句是否已被现有 replace 规则覆盖。
     *
     * <p>覆盖判定（2026-11-29 修订）：原实现只做「候选句是否包含规则整句」
     * （{@code normalizedText.contains(normalizedPattern)}），而线上规则库里的灌水规则
     * 大多是**整句字面量**，与正文里的实际句子常差一个标点/括号/前缀，导致规则明明存在
     * 却全部判为「未覆盖」，检测结果把老规则该管住的句子又列了一遍。现在按三个层次判断：</p>
     *
     * <ol>
     *   <li><b>双向包含</b>：候选句包含规则、或规则包含候选句，都算覆盖；</li>
     *   <li><b>宣传核心词</b>：规则命中候选句的站点特征片段（uaa / 有爱爱 / 爬站 / 盗版 …），
     *       算覆盖 —— 这解决了「同一句换种写法」的问题；</li>
     *   <li><b>正则</b>：只有 {@code isRegex=true} 的规则才当正则执行，默认值不再是 true。</li>
     * </ol>
     */
    private boolean isCovered(String text, List<Map<String, Object>> rules) {
        String normalizedText = normalize(text);
        if (normalizedText.isEmpty()) {
            return false;
        }
        Set<String> textMarkers = promoMarkers(normalizedText);
        for (Map<String, Object> rule : rules) {
            if (!isRuleEnabled(rule)) {
                continue;
            }
            String pattern = String.valueOf(rule.get("pattern") == null ? "" : rule.get("pattern")).trim();
            if (pattern.isEmpty()) {
                continue;
            }
            // 只有显式 isRegex=true 才按正则处理；缺省按字面量，避免标点被当元字符
            boolean regex = rule.get("isRegex") != null
                    && Boolean.parseBoolean(String.valueOf(rule.get("isRegex")));
            if (!regex) {
                String normalizedPattern = normalize(pattern);
                if (normalizedPattern.isEmpty()) {
                    continue;
                }
                // ① 双向包含：规则整句往往比正文句子多/少一个标点
                if (normalizedText.contains(normalizedPattern) || normalizedPattern.contains(normalizedText)) {
                    return true;
                }
                // ② 宣传核心词：规则只要携带候选句盯上的站点特征，就认为这条句子已被管住
                Set<String> ruleMarkers = promoMarkers(normalizedPattern);
                if (!ruleMarkers.isEmpty() && ruleMarkers.stream().anyMatch(textMarkers::contains)) {
                    return true;
                }
                continue;
            }
            try {
                if (Pattern.compile(pattern).matcher(text).find()) {
                    return true;
                }
            } catch (Exception ignored) {
                // 规则本身写坏了不影响检测
            }
        }
        return false;
    }

    private boolean isRuleEnabled(Map<String, Object> rule) {
        Object enabled = rule.get("isEnabled") == null ? rule.get("enabled") : rule.get("isEnabled");
        return enabled == null || Boolean.parseBoolean(String.valueOf(enabled));
    }

    /**
     * 抽取站点特征片段（已归一化）：domain 形态 + 宣传核心词。
     * 用于判断「两条文本是否在说同一个站点/同一类宣传」。
     */
    private Set<String> promoMarkers(String normalizedText) {
        Set<String> markers = new LinkedHashSet<>();
        if (!normalizedText.isEmpty() && DOMAIN.matcher(normalizedText).find()) {
            markers.add(DOMAIN_MARKER);
        }
        for (String word : PROMO_MARKERS) {
            if (normalizedText.contains(word)) {
                markers.add(word);
            }
        }
        return markers;
    }

    private int clamp(Integer value, int min, int max, int fallback) {
        if (value == null) return fallback;
        return Math.max(min, Math.min(max, value));
    }

    private String abbreviate(String text, int max) {
        String value = text == null ? "" : text.trim();
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    /** 同一句子的累计信息。 */
    private static final class Accumulator {
        private final String text;
        private final String normalized;
        private final Set<String> reasons = new java.util.LinkedHashSet<>();
        private int occurrences;
        private int chapterCount;

        private Accumulator(String text, String normalized) {
            this.text = text;
            this.normalized = normalized;
        }

        private void collectReasons() {
            String source = text + " " + normalized;
            Matcher matcher = DOMAIN.matcher(source);
            if (matcher.find()) reasons.add("域名/网址");
            for (String word : PROMO_WORDS) {
                if (normalized.contains(word)) {
                    reasons.add("站点宣传词");
                    break;
                }
            }
            if (chapterCount >= 2) reasons.add("跨章重复");
        }
    }
}
