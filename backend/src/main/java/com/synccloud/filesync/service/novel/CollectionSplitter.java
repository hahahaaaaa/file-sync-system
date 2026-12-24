package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.synccloud.filesync.service.NovelContentReadService;
import com.synccloud.filesync.service.NovelContentWriteService;
import com.synccloud.filesync.exception.BusinessException;

import java.util.ArrayList;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 合集章切分（需求 #1）。
 *
 * <p>pixiv 允许一个 post 打包多章（`1-6章`），章级 Dice 只有 0.22~0.36，任何阈值都判不出重复；
 * 但它其实就是 6 个单章的顺序拼接（实测 6 章拼接 vs 合集 Dice = 0.989，区段覆盖 99.3%）。</p>
 *
 * <p><b>标记判定必须严格</b>：宽松规则会把正文里的「第2章「核酸…」」当成章标记，
 * 实测 `1-6章` 会识别出 9 个标记（实际 6 个），切段错位后匹配度从 1.000 掉到 0.047。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CollectionSplitter {

    /**
     * 章标记：整行只有「第N章 / 0N章 + 短标题」。
     * 四条件：① 整行 ≤30 字；② 标题不含句读/引号；③ 独立成段；④ 编号严格连续且取最长连续段。
     */
    private static final Pattern MARK = Pattern.compile(
            "^[\\s\\u3000]*第?\\s*(0*[0-9]{1,4}|[零一二三四五六七八九十百千两]{1,6})\\s*[章节话回]"
                    + "\\s*[:：.、]?\\s*([^\\s\\u3000]{0,18})\\s*$");
    private static final Pattern BAD_TITLE = Pattern.compile("[。，、！？；：…“”「」\"'（）()]");
    private static final int MAX_MARK_LINE_LEN = 30;

    private static final Pattern RANGE = Pattern.compile(
            "第?\\s*([0-9零一二三四五六七八九十百千两]+)\\s*[章节话回]?\\s*[-~～—至，,、]\\s*第?\\s*([0-9零一二三四五六七八九十百千两]+)\\s*[章节话回]");
    private final NovelChapterRepository chapterRepository;
    private final NovelContentReadService reader;
    private final NovelContentWriteService writer;
    private final NovelWordCountService wordCounts;

    public record Segment(int chapterNo, String title, String text) {
    }

    public record SplitResult(int collections, int segments, int created, int appendedChars,
                              boolean dryRun, List<Map<String, Object>> details) {
    }

    @Transactional
    public SplitResult split(Long articleId, boolean dryRun) {
        if (!dryRun) wordCounts.lock(articleId);
        int segments = 0;
        int created = 0;
        List<Map<String, Object>> details = new ArrayList<>();
        for (NovelChapter chapter : chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId)) {
            if ("PENDING".equals(chapter.getContentState()) || "comic".equals(chapter.getContentType())) continue;
            String text = reader.rawChapterText(chapter);
            List<Segment> parts = safeParts(chapter, text);
            if (parts.isEmpty()) continue;
            int added = materialize(chapter, parts, dryRun);
            segments += parts.size();
            created += added;
            details.add(Map.of("chapterId", chapter.getId(), "title", Objects.toString(chapter.getTitle(), ""),
                    "segments", parts.size(), "created", added, "appendedChars", 0));
        }
        if (!dryRun && !details.isEmpty()) wordCounts.recalc(articleId);
        return new SplitResult(details.size(), segments, created, 0, dryRun, details);
    }

    /** 逐章保存的同一事务中调用，直接用请求原文，兼容超长章分段落库。 */
    public void splitIncoming(NovelChapter chapter, String text) {
        if (chapter.getId() == null || !"READY".equals(chapter.getContentState())) return;
        List<Segment> parts = safeParts(chapter, text);
        if (parts.isEmpty()) {
            if (chapter.getMergedIntoId() != null && "collection".equals(chapter.getChapterRole())) {
                throw new BusinessException("合集重抓未能确认章节边界，保留原合集和拆分结果");
            }
            return;
        }
        materialize(chapter, parts, false);
    }

    private List<Segment> safeParts(NovelChapter chapter, String text) {
        if (text == null || !text.contains("\n")) return List.of();
        // 子章没有独立的源站 ID 和图片序号，拆分会丢失插图映射。
        if ((chapter.getImageObjectKeys() != null && !chapter.getImageObjectKeys().isBlank()
                && !"[]".equals(chapter.getImageObjectKeys()))
                || text.contains("[uploadedimage:") || text.contains("[pixivimage:")) return List.of();
        Matcher range = RANGE.matcher(Objects.toString(chapter.getTitle(), ""));
        boolean declared = range.find();
        List<Segment> parts = parse(text, true, declared);
        if (parts.size() < 2 || parts.stream().anyMatch(p -> p.text().isBlank())) return List.of();
        if (declared && (parseNumber(range.group(1)) != parts.get(0).chapterNo()
                || parseNumber(range.group(2)) != parts.get(parts.size() - 1).chapterNo())) return List.of();
        return parts;
    }

    private int materialize(NovelChapter parent, List<Segment> parts, boolean dryRun) {
        Long book = parent.getArticleId();
        String prefix = "split:" + parent.getId() + ":";
        // source_seq 是源内位置，不是正文里的章号。只用父记录和段号识别重抓的子章。
        List<NovelChapter> visible = chapterRepository.findByArticleIdOrderByChapterNoAsc(book);
        Map<Integer, NovelChapter> owned = new LinkedHashMap<>();
        for (NovelChapter row : visible) {
            if (row.getSourceId() != null && row.getSourceId().startsWith(prefix)) {
                owned.put(row.getSourceChapterNo(), row);
            }
        }
        if (!parts.stream().map(Segment::chapterNo).toList().containsAll(owned.keySet())) {
            throw new BusinessException("合集重抓的章节范围缩小，已保留原有章节");
        }
        int nextSeq = dryRun ? 0 : chapterRepository.maxSourceSeq(book, parent.getSourceSite());
        Long firstId = null;
        int created = 0;
        for (Segment part : parts) {
            NovelChapter target = owned.get(part.chapterNo());
            if (target == null) {
                target = identicalChapter(visible, parent, part);
                if (target != null) {
                    if (firstId == null) firstId = target.getId();
                    continue;
                }
                created++;
                if (dryRun) continue;
                target = NovelChapter.builder().articleId(book).sourceSite(parent.getSourceSite())
                        .sourceSeq(++nextSeq).sourceId(prefix + part.chapterNo())
                        .chapterNo(part.chapterNo()).sourceChapterNo(part.chapterNo())
                        .sequenceNo(part.chapterNo()).chapterRole("main").contentType("novel").build();
            }
            if (dryRun) continue;
            target.setVolumeSourceId(parent.getVolumeSourceId());
            target.setVolumeNo(parent.getVolumeNo());
            target.setVolumeTitle(parent.getVolumeTitle());
            target.setTitle(part.title());
            target.setSourceUrl(parent.getSourceUrl());
            target.setPornRate(parent.getPornRate());
            target.setContentState("READY");
            target.setWordCount(writer.wordCount(part.text()));
            target.setContentBytes(writer.contentBytes(part.text(), null, null));
            target.setContentHash(writer.contentHash(part.text()));
            boolean segmented = writer.shouldSplitChapter(part.text(), null, null);
            target.setContentText(segmented ? null : part.text());
            target = chapterRepository.save(target);
            if (segmented) {
                writer.replaceChapterSegments(book, target.getId(), part.title(), part.text(), null, null);
            } else if (owned.containsKey(part.chapterNo())) {
                writer.clearChapterSegments(target.getId());
            }
            if (firstId == null) firstId = target.getId();
        }
        if (!dryRun) {
            // 原帖保留原来源 ID 和正文，作为重抓锚点；只隐藏父记录，不删除读者数据。
            parent.setChapterRole("collection");
            parent.setMergedIntoId(Objects.requireNonNull(firstId));
            chapterRepository.save(parent);
        }
        return created;
    }

    private NovelChapter identicalChapter(List<NovelChapter> visible, NovelChapter parent, Segment part) {
        for (NovelChapter row : visible) {
            if (Objects.equals(row.getId(), parent.getId()) || !"READY".equals(row.getContentState())
                    || "collection".equals(row.getChapterRole()) || row.getMergedIntoId() != null
                    || !Objects.equals(row.getChapterNo(), part.chapterNo())) continue;
            if (row.getVolumeNo() != null && parent.getVolumeNo() != null
                    && !row.getVolumeNo().equals(parent.getVolumeNo())) continue;
            String text = reader.readChapterText(row);
            if (text != null && text.replaceAll("\\s+", "").equals(part.text().replaceAll("\\s+", ""))) return row;
        }
        return null;
    }

    public List<Segment> splitSegments(NovelChapter chapter) {
        return parse(chapter.getContentText(), false, false);
    }

    private List<Segment> parse(String text, boolean strict, boolean declared) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String[] lines = text.split("\n", -1);
        List<int[]> marks = new ArrayList<>();   // [lineIndex, chapterNo]
        List<String> titles = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i].replace("\u3000", " ").trim().replaceAll("\\s{2,}", " ");
            if (raw.isEmpty() || raw.length() > MAX_MARK_LINE_LEN) {
                continue;
            }
            Matcher matcher = MARK.matcher(raw);
            if (!matcher.matches()) {
                continue;
            }
            String title = matcher.group(2) == null ? "" : matcher.group(2).trim();
            if (BAD_TITLE.matcher(title).find()) {
                continue;
            }
            if (!declared && !isolated(lines, i)) {
                continue;
            }
            int number = parseNumber(matcher.group(1));
            if (number <= 0) {
                continue;
            }
            marks.add(new int[]{i, number});
            titles.add(title);
        }
        // 取最长的一段「编号严格连续」
        List<Integer> bestRange = new ArrayList<>();
        List<Integer> current = new ArrayList<>();
        for (int i = 0; i < marks.size(); i++) {
            if (!current.isEmpty() && marks.get(i)[1] != marks.get(current.get(current.size() - 1))[1] + 1) {
                if (current.size() > bestRange.size()) {
                    bestRange = new ArrayList<>(current);
                }
                current.clear();
            }
            current.add(i);
        }
        if (current.size() > bestRange.size()) {
            bestRange = new ArrayList<>(current);
        }
        if (bestRange.size() < 2 || (strict && bestRange.size() != marks.size())) {
            return List.of();
        }

        List<Segment> segments = new ArrayList<>();
        for (int k = 0; k < bestRange.size(); k++) {
            int markIndex = bestRange.get(k);
            int startLine = marks.get(markIndex)[0] + 1;
            int endLine = k + 1 < bestRange.size()
                    ? marks.get(bestRange.get(k + 1))[0]
                    : lines.length;
            StringBuilder body = new StringBuilder();
            for (int line = startLine; line < endLine; line++) {
                body.append(lines[line]).append('\n');
            }
            int number = marks.get(markIndex)[1];
            String markTitle = titles.get(markIndex);
            String title = markTitle.isEmpty() ? "第" + number + "章" : "第" + number + "章 " + markTitle;
            segments.add(new Segment(number, title, body.toString().strip()));
        }
        return segments;
    }

    private static boolean isolated(String[] lines, int index) {
        boolean prevBlank = index == 0 || lines[index - 1].replace("\u3000", " ").trim().isEmpty();
        boolean nextBlank = index == lines.length - 1 || lines[index + 1].replace("\u3000", " ").trim().isEmpty();
        return prevBlank || nextBlank;
    }

    private static int parseNumber(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        if (raw.chars().allMatch(Character::isDigit)) {
            try {
                return Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        int total = 0;
        int number = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            int digit = "零一二三四五六七八九".indexOf(c);
            if (digit >= 0) {
                number = digit;
            } else if (c == '十' || c == '百' || c == '千') {
                int unit = c == '十' ? 10 : c == '百' ? 100 : 1000;
                total += (number == 0 ? 1 : number) * unit;
                number = 0;
            } else if (c == '两') {
                number = 2;
            } else {
                return 0;
            }
        }
        return total + number;
    }
}
