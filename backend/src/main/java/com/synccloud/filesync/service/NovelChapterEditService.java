package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NovelChapterAdminDTO;
import com.synccloud.filesync.dto.NovelChapterRenumberRequest;
import com.synccloud.filesync.dto.NovelChapterSplitRequest;
import com.synccloud.filesync.dto.NovelChapterStateDTO;
import com.synccloud.filesync.dto.NovelChapterUpdateRequest;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import com.synccloud.filesync.util.NovelChapterTitles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 小说章节的人工干预：手改章号/标题、批量重编号、把「一章里塞了多章」的合并章节重新拆成独立章节。
 * <p>
 * 只处理库内结构，不访问源站：正文拆分读的是已入库正文（{@link NovelChapter#getContentText}，
 * 缺失时回落到分段表），因此对在线阅读按需入库的书同样可用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NovelChapterEditService {

    private static final int MIN_SPLIT_PARTS = 2;

    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final NovelReadingProgressRepository progressRepository;
    private final NovelContentReadService contentReadService;
    private final NovelContentWriteService contentWriteService;

    // ------------------------------------------------------------------ 列表 / 单章编辑

    public List<NovelChapterAdminDTO> listForManage(Long articleId) {
        requireArticle(articleId);
        return chapterRepository.findAdminRowsByArticleId(articleId);
    }

    public List<NovelChapterStateDTO> listStates(Long articleId) {
        requireArticle(articleId);
        return chapterRepository.findStatesByArticleId(articleId);
    }

    /** 单章手改：章号、标题、正文、来源都可改；正文改写后同步字数/哈希/分段。 */
    @Transactional
    public NovelChapterAdminDTO updateChapter(Long articleId, Long chapterId, NovelChapterUpdateRequest request) {
        requireArticle(articleId);
        NovelChapter chapter = requireChapter(articleId, chapterId);
        boolean contentTouched = false;
        boolean progressSynced = false;
        if (request != null && request.getChapterNo() != null) {
            if (request.getChapterNo() < 0) {
                throw new BusinessException("章号不能为负数");
            }
            chapter.setChapterNo(request.getChapterNo());
        }
        if (request != null && request.getTitle() != null) {
            String title = request.getTitle().trim();
            if (title.isEmpty()) {
                throw new BusinessException("章节标题不能为空");
            }
            chapter.setTitle(normalizeTitle(title));
        }
        if (request != null && request.getSourceUrl() != null) {
            String url = request.getSourceUrl().trim();
            chapter.setSourceUrl(url.isEmpty() ? null : url);
        }
        if (request != null && request.getSourceId() != null) {
            String sourceId = request.getSourceId().trim();
            if (!Objects.equals(sourceId, chapter.getSourceId())) {
                if (!sourceId.isEmpty()) {
                    chapterRepository.findByArticleIdAndSourceId(articleId, sourceId)
                            .filter(other -> !Objects.equals(other.getId(), chapterId))
                            .ifPresent(other -> {
                                throw new BusinessException("该来源章节 ID 已被「" + other.getTitle() + "」占用");
                            });
                }
                chapter.setSourceId(sourceId.isEmpty() ? null : sourceId);
            }
        }
        if (request != null && request.getContentText() != null) {
            String text = request.getContentText().replace("\r\n", "\n").strip();
            chapter.setContentText(text.isEmpty() ? null : text);
            // 人工改过正文后，旧的 HTML/Markdown 必然与正文不一致，清掉让阅读页回落到纯文本。
            chapter.setContentHtml(null);
            chapter.setContentMarkdown(null);
            chapter.setWordCount(contentWriteService.wordCount(text));
            chapter.setContentBytes(contentWriteService.contentBytes(text, null, null));
            chapter.setContentHash(text.isEmpty() ? null : contentWriteService.contentHash(text));
            chapter.setContentState(text.isEmpty() ? "PENDING" : "READY");
            contentTouched = true;
            progressSynced = true;
        }
        chapterRepository.save(chapter);
        if (contentTouched) {
            contentWriteService.replaceChapterSegments(articleId, chapter.getId(), chapter.getTitle(),
                    chapter.getContentText(), null, null);
        }
        refreshSequenceOnly(articleId);
        if (progressSynced) {
            syncProgressAndWordCount(articleId);
        }
        log.info("章节手改 articleId={} chapterId={} chapterNo={} title={} contentTouched={}",
                articleId, chapterId, chapter.getChapterNo(), chapter.getTitle(), contentTouched);
        return chapterRepository.findAdminRowsByArticleId(articleId).stream()
                .filter(row -> Objects.equals(row.getId(), chapterId))
                .findFirst()
                .orElseThrow(() -> new BusinessException("章节已不存在: " + chapterId));
    }

    // ------------------------------------------------------------------ 批量重编号

    /**
     * 批量重编号。{@code dryRun=true} 只回预览，不写库。
     * <ul>
     *   <li>SEQUENTIAL：按当前章号顺序重排成 start..N（最常用：合并/拆分后把目录拉直）</li>
     *   <li>TITLE：按标题里的「第N章」重新赋章号，解析不出的保留原号并计入 skipped</li>
     *   <li>OFFSET：整体偏移 delta，允许负数，最小 0</li>
     * </ul>
     */
    @Transactional
    public Map<String, Object> renumber(Long articleId, NovelChapterRenumberRequest request, boolean dryRun) {
        requireArticle(articleId);
        String mode = request == null || request.getMode() == null ? "SEQUENTIAL" : request.getMode().toUpperCase(Locale.ROOT);
        List<NovelChapter> chapters = loadOrdered(articleId);
        List<Map<String, Object>> changes = new ArrayList<>();
        int skipped = 0;
        int start = request == null || request.getStart() == null ? 1 : Math.max(0, request.getStart());
        int delta = request == null || request.getDelta() == null ? 0 : request.getDelta();

        for (int index = 0; index < chapters.size(); index++) {
            NovelChapter chapter = chapters.get(index);
            Integer oldNo = chapter.getChapterNo();
            Integer newNo;
            switch (mode) {
                case "TITLE" -> {
                    newNo = parsedChapterNo(chapter.getTitle());
                    if (newNo == null) {
                        skipped++;
                        newNo = oldNo;
                    }
                }
                case "OFFSET" -> newNo = Math.max(0, (oldNo == null ? 0 : oldNo) + delta);
                default -> newNo = start + index;
            }
            if (newNo == null) {
                skipped++;
                continue;
            }
            if (!Objects.equals(oldNo, newNo)) {
                changes.add(rowChange(chapter, oldNo, newNo, null));
            }
            if (!dryRun) {
                chapter.setChapterNo(newNo);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dryRun", dryRun);
        result.put("mode", mode);
        result.put("total", chapters.size());
        result.put("changed", changes.size());
        result.put("skipped", skipped);
        result.put("changes", changes);
        if (dryRun) {
            return result;
        }
        chapterRepository.saveAll(chapters);
        chapterRepository.flush();
        // 章号即顺序：重排后 sequence_no 必须跟着新章号走，否则阅读页目录与章号对不上。
        refreshSequenceOnly(articleId);
        syncProgressAndWordCount(articleId);
        log.info("章节批量重编号 articleId={} mode={} changed={} skipped={}", articleId, mode, changes.size(), skipped);
        return result;
    }

    // ------------------------------------------------------------------ 重新拆分目录

    /** 拆分预览：只读正文，返回检测到的章节标题与切分结果，不写库。 */
    public Map<String, Object> previewSplit(Long articleId, Long chapterId) {
        requireArticle(articleId);
        NovelChapter chapter = requireChapter(articleId, chapterId);
        String text = readChapterText(chapter);
        List<Part> parts = detectParts(text, chapter.getTitle());
        long headings = parts.stream().filter(part -> part.chapterNo() != null).count();
        String message;
        if (text.isBlank()) {
            message = "本章没有已入库正文，先阅读或重爬本章再拆分";
        } else if (parts.size() < MIN_SPLIT_PARTS) {
            message = "未检测到章节标题，无法拆分";
        } else {
            message = "检测到 " + headings + " 个章节标题，可拆成 " + parts.size() + " 章";
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("chapterId", chapter.getId());
        result.put("title", chapter.getTitle());
        result.put("textLength", text.length());
        result.put("detected", parts.size());
        result.put("splittable", parts.size() >= MIN_SPLIT_PARTS);
        result.put("message", message);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int index = 0; index < parts.size(); index++) {
            Part part = parts.get(index);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("index", index + 1);
            row.put("title", part.title());
            row.put("chapterNo", part.chapterNo());
            row.put("words", contentWriteService.wordCount(part.content()));
            row.put("preview", head(part.content(), 90));
            rows.add(row);
        }
        result.put("parts", rows);
        return result;
    }

    /**
     * 拆分执行：原章节保留第一段（id 不变，阅读进度不丢），后续段各建一条新章节；
     * 默认把全书章号按目录顺序重排成 1..N。
     */
    @Transactional
    public Map<String, Object> split(Long articleId, Long chapterId, NovelChapterSplitRequest request) {
        requireArticle(articleId);
        NovelChapter chapter = requireChapter(articleId, chapterId);
        String text = readChapterText(chapter);
        if (text.isBlank()) {
            throw new BusinessException("本章没有已入库正文，先阅读或重爬本章再拆分");
        }
        List<Part> parts = detectParts(text, chapter.getTitle());
        if (parts.size() < MIN_SPLIT_PARTS) {
            throw new BusinessException("本章未检测到可拆分的章节标题");
        }
        boolean renumber = request == null || request.getRenumber() == null || Boolean.TRUE.equals(request.getRenumber());

        List<NovelChapter> ordered = loadOrdered(articleId);
        List<NovelChapter> rebuilt = new ArrayList<>(ordered.size() + parts.size());
        List<NovelChapter> created = new ArrayList<>();
        int insertAt = -1;
        for (int index = 0; index < ordered.size(); index++) {
            NovelChapter current = ordered.get(index);
            if (!Objects.equals(current.getId(), chapterId)) {
                rebuilt.add(current);
                continue;
            }
            insertAt = rebuilt.size();
            for (int partIndex = 0; partIndex < parts.size(); partIndex++) {
                NovelChapter target;
                if (partIndex == 0) {
                    target = current;
                } else {
                    target = NovelChapter.builder()
                            .articleId(articleId)
                            .chapterNo(current.getChapterNo())
                            .sequenceNo(current.getSequenceNo())
                            .sourceId(nextSourceId(articleId, current, partIndex))
                            .sourceUrl(current.getSourceUrl())
                            .pornRate(current.getPornRate())
                            .contentState("READY")
                            .build();
                    created.add(target);
                }
                writePart(target, parts.get(partIndex), chapter.getTitle());
                target.setSourceChapterNo(parts.get(partIndex).chapterNo());
                rebuilt.add(target);
            }
        }
        if (insertAt < 0) {
            throw new BusinessException("章节不属于该小说: " + chapterId);
        }

        // 先落库拿 id，再写分段（分段以 chapter_id 关联）。
        chapterRepository.saveAll(created);
        chapterRepository.flush();
        List<NovelChapter> saved = new ArrayList<>(created);
        saved.add(chapter);
        for (NovelChapter target : saved) {
            contentWriteService.replaceChapterSegments(articleId, target.getId(), target.getTitle(),
                    target.getContentText(), null, null);
        }

        if (renumber) {
            applySequential(rebuilt);
            chapterRepository.saveAll(rebuilt);
        }
        chapterRepository.flush();
        refreshSequenceOnly(articleId);
        syncProgressAndWordCount(articleId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("chapterId", chapterId);
        result.put("created", created.size());
        result.put("total", rebuilt.size());
        result.put("renumber", renumber);
        log.info("章节拆分 articleId={} chapterId={} parts={} created={}",
                articleId, chapterId, parts.size(), created.size());
        return result;
    }

    /** 全书扫描：列出正文里能切出多章的合并章节，供编辑页批量处理。 */
    public Map<String, Object> scanSplittable(Long articleId) {
        requireArticle(articleId);
        List<NovelChapter> chapters = loadOrdered(articleId);
        List<Map<String, Object>> items = new ArrayList<>();
        int scanned = 0;
        for (NovelChapter chapter : chapters) {
            String text = readChapterText(chapter);
            if (text.isBlank()) {
                continue;
            }
            scanned++;
            List<Part> parts = detectParts(text, chapter.getTitle());
            if (parts.size() < MIN_SPLIT_PARTS) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", chapter.getId());
            item.put("chapterNo", chapter.getChapterNo());
            item.put("title", chapter.getTitle());
            item.put("detected", parts.size());
            item.put("textLength", text.length());
            items.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scanned", scanned);
        result.put("candidates", items.size());
        result.put("items", items);
        return result;
    }

    // ------------------------------------------------------------------ 内部实现

    private record Part(String title, Integer chapterNo, String content) {
    }

    /** 按行扫描章节标题，把正文切成若干段；正文开头的非章节内容单独成段，保证不丢字。 */
    private List<Part> detectParts(String text, String fallbackTitle) {
        List<Part> parts = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return parts;
        }
        StringBuilder body = new StringBuilder();
        String currentTitle = null;
        Integer currentNo = null;
        for (String rawLine : text.split("\\R", -1)) {
            String heading = headingLine(rawLine);
            if (heading == null) {
                body.append(rawLine).append('\n');
                continue;
            }
            String pending = body.toString().strip();
            if (currentTitle != null) {
                parts.add(new Part(currentTitle, currentNo, pending));
            } else if (!pending.isEmpty()) {
                // 第一节标题之前的内容（卷首语之类）单独成段，不并进下一章。
                parts.add(new Part(fallbackTitle == null ? "前言" : fallbackTitle, null, pending));
            }
            currentTitle = normalizeTitle(heading);
            currentNo = parsedChapterNo(heading);
            body.setLength(0);
        }
        String tail = body.toString().strip();
        if (currentTitle != null) {
            parts.add(new Part(currentTitle, currentNo, tail));
        } else if (!tail.isEmpty()) {
            parts.add(new Part(fallbackTitle == null ? "正文" : fallbackTitle, null, tail));
        }
        parts.removeIf(part -> part.content().isEmpty());
        return parts;
    }

    /**
     * 判定一行是不是章节标题。规则复用 TXT 导入用的 {@link NovelChapterTitles}，
     * 只在命中后再排除明显是正文的句子（带句号的行不会是标题）。
     */
    private String headingLine(String rawLine) {
        String heading = NovelChapterTitles.headingOf(rawLine);
        if (heading == null || heading.contains("。")) {
            return null;
        }
        return heading;
    }

    private void writePart(NovelChapter target, Part part, String baseTitle) {
        String body = part.content();
        String title = part.title() == null || part.title().isBlank() ? baseTitle : part.title();
        target.setTitle(normalizeTitle(title));
        target.setContentText(body);
        // 旧 markdown / html 是整章的内容，拆开后必须清掉，否则每段都会显示整章。
        target.setContentMarkdown(null);
        target.setContentHtml(null);
        target.setWordCount(contentWriteService.wordCount(body));
        target.setContentBytes(contentWriteService.contentBytes(body, null, null));
        target.setContentHash(contentWriteService.contentHash(body));
        target.setContentState("READY");
    }

    private String nextSourceId(Long articleId, NovelChapter origin, int partIndex) {
        String base = origin.getSourceId() == null || origin.getSourceId().isBlank()
                ? "manual-" + origin.getId()
                : origin.getSourceId();
        String candidate = base + "#p" + (partIndex + 1);
        if (candidate.length() > 128) {
            candidate = candidate.substring(0, 120) + "#p" + (partIndex + 1);
        }
        int suffix = 0;
        String resolved = candidate;
        while (chapterRepository.findByArticleIdAndSourceId(articleId, resolved).isPresent()) {
            suffix++;
            resolved = candidate + "-" + suffix;
            if (resolved.length() > 128) {
                resolved = resolved.substring(resolved.length() - 128);
            }
        }
        return resolved;
    }

    /** 按列表顺序把章号写死成 1..N（拆分后调用，等价于「把目录拉直」）。 */
    private void applySequential(List<NovelChapter> ordered) {
        int no = 0;
        for (NovelChapter chapter : ordered) {
            no++;
            chapter.setChapterNo(no);
            chapter.setSequenceNo(no);
        }
    }

    /** 只重排 sequence_no（按 chapter_no,id），不动 chapter_no。 */
    private void refreshSequenceOnly(Long articleId) {
        List<NovelChapter> chapters = loadOrdered(articleId);
        int sequence = 0;
        for (NovelChapter chapter : chapters) {
            sequence++;
            if (!Objects.equals(chapter.getSequenceNo(), sequence)) {
                chapter.setSequenceNo(sequence);
            }
        }
        chapterRepository.saveAll(chapters);
        chapterRepository.flush();
    }

    private void syncProgressAndWordCount(Long articleId) {
        progressRepository.syncChapterNoByArticleId(articleId);
        long total = chapterRepository.sumReadyWordCount(articleId);
        articleRepository.findById(articleId).ifPresent(article -> {
            article.setWordCount(total);
            articleRepository.save(article);
        });
    }

    private List<NovelChapter> loadOrdered(Long articleId) {
        List<NovelChapter> chapters = new ArrayList<>(chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId));
        chapters.sort(Comparator
                .comparing((NovelChapter chapter) -> chapter.getChapterNo() == null ? Integer.MAX_VALUE : chapter.getChapterNo())
                .thenComparing(chapter -> chapter.getId() == null ? Long.MAX_VALUE : chapter.getId()));
        return chapters;
    }

    private String readChapterText(NovelChapter chapter) {
        NovelChapter filled = contentReadService.fillChapterContent(chapter);
        String text = filled.getContentText();
        if (text == null || text.isBlank()) {
            text = filled.getContentMarkdown();
        }
        return text == null ? "" : text;
    }

    private Map<String, Object> rowChange(NovelChapter chapter, Integer oldNo, Integer newNo, String newTitle) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("id", chapter.getId());
        change.put("oldChapterNo", oldNo);
        change.put("newChapterNo", newNo);
        change.put("title", chapter.getTitle());
        change.put("newTitle", newTitle == null ? chapter.getTitle() : newTitle);
        return change;
    }

    private String normalizeTitle(String title) {
        return title == null ? null : title.strip();
    }

    /** 标题章号；解析不到返回 null（批量重编号据此跳过该章）。 */
    private Integer parsedChapterNo(String title) {
        int no = NovelChapterTitles.chapterNumber(title);
        return no > 0 ? no : null;
    }

    private String head(String text, int limit) {
        if (text == null) {
            return "";
        }
        String value = text.replaceAll("\\s+", " ").strip();
        return value.length() <= limit ? value : value.substring(0, limit) + "…";
    }

    private NovelArticle requireArticle(Long articleId) {
        return articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
    }

    private NovelChapter requireChapter(Long articleId, Long chapterId) {
        NovelChapter chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new BusinessException("章节不存在: " + chapterId));
        if (!Objects.equals(chapter.getArticleId(), articleId)) {
            throw new BusinessException("章节不属于该小说");
        }
        return chapter;
    }
}
