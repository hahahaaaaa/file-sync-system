package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.service.novel.ChapterDuplicateService;
import com.synccloud.filesync.service.novel.ChapterTextRepairService;
import com.synccloud.filesync.service.novel.CollectionSplitter;
import com.synccloud.filesync.service.novel.NovelWordCountService;
import com.synccloud.filesync.service.novel.ReadingOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 章节维护接口（需求 #1 存量治理 / #2 目录重复检测 / #9 字数重算）。
 *
 * <p>所有写操作都支持 {@code dryRun=true} 预演，返回「改动前/改动后」摘要，供人工过目后再执行。</p>
 */
@Slf4j
@RestController
@RequestMapping("/novels")
@RequiredArgsConstructor
public class NovelChapterMaintenanceController {

    private final ChapterDuplicateService duplicateService;
    private final com.synccloud.filesync.service.novel.ChapterDeleteService chapterDeleteService;

    public record ChapterDeleteRequest(List<Long> chapterIds) {}

    @PostMapping("/{id}/chapters/delete")
    public ApiResponse<Map<String, Integer>> deleteChapters(@PathVariable Long id,
                                                            @RequestBody ChapterDeleteRequest request) {
        return ApiResponse.success(Map.of("deleted", chapterDeleteService.deleteSelected(id, request.chapterIds())));
    }
    private final CollectionSplitter collectionSplitter;
    private final ReadingOrderService readingOrderService;
    private final NovelWordCountService wordCountService;
    private final ChapterTextRepairService chapterTextRepairService;

    /** 目录重复检测（只读）：三档分组 + 保留建议。 */
    @GetMapping("/{id}/chapters/duplicates")
    public ApiResponse<List<ChapterDuplicateService.Group>> duplicates(@PathVariable Long id) {
        return ApiResponse.success(duplicateService.scan(id));
    }

    @GetMapping("/chapters/cross-site-candidates")
    public ApiResponse<List<Map<String, Object>>> candidates(@RequestParam(defaultValue = "0") long afterId,
                                                              @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.success(duplicateService.candidates(afterId, limit));
    }

    @PostMapping("/{id}/chapters/dedupe")
    public ApiResponse<Map<String, Object>> dedupe(@PathVariable Long id,
                                                   @RequestParam(defaultValue = "true") boolean dryRun,
                                                   @RequestParam(defaultValue = "true") boolean hardDelete,
                                                   @RequestParam(defaultValue = "false") boolean crossSiteOnly,
                                                   @RequestBody(required = false) Map<String, Object> body) {
        List<Long[]> pairs = body == null ? null : readPairs(body);
        if (!dryRun && (!hardDelete || pairs == null || pairs.isEmpty())) {
            throw new com.synccloud.filesync.exception.BusinessException("请先检测，并明确提交待删除章节");
        }
        var result = duplicateService.process(id, pairs, dryRun, crossSiteOnly);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("dryRun", dryRun);
        payload.put("matched", result.matched());
        payload.put("merged", result.merged());
        payload.put("hardDelete", result.hardDeleted());
        payload.put("deleted", result.deleted());
        payload.put("details", result.details());
        return ApiResponse.success(payload);
    }

    /**
     * 存量正文清洗（默认预演）：把正文里残留的 &lt;p&gt;/&lt;br&gt;/实体转成纯文本并重算字数。
     * 参数：articleId 可选（限定某本书），limit 默认 500。
     */
    @PostMapping("/chapters/text/repair")
    public ApiResponse<Map<String, Object>> repairText(@RequestParam(required = false) Long articleId,
                                                       @RequestParam(defaultValue = "true") boolean dryRun,
                                                       @RequestParam(defaultValue = "500") int limit) {
        return ApiResponse.success(chapterTextRepairService.repair(articleId, dryRun, Math.max(1, Math.min(limit, 5000))));
    }

    /** 合集切分（默认预演）：按严格章标记切段，切出的段与已有单章对齐。 */
    @PostMapping("/{id}/collections/split")
    public ApiResponse<CollectionSplitter.SplitResult> split(@PathVariable Long id,
                                                             @RequestParam(defaultValue = "true") boolean dryRun) {
        return ApiResponse.success(collectionSplitter.split(id, dryRun));
    }

    /** 重编 sequence_no（默认预演）。 */
    @PostMapping("/{id}/chapters/order/rebuild")
    public ApiResponse<ReadingOrderService.OrderResult> rebuildOrder(@PathVariable Long id,
                                                                     @RequestParam(defaultValue = "true") boolean dryRun) {
        if (dryRun) {
            return ApiResponse.success(readingOrderService.preview(id));
        }
        return ApiResponse.success(readingOrderService.rebuild(id));
    }

    /** 按主键游标分批校准。实际写入时逐书加锁重算，避免把预览快照覆盖到新章节上。 */
    @PostMapping("/word-count/repair")
    public ApiResponse<List<NovelWordCountService.Difference>> repairWordCounts(
            @RequestParam(required = false) String siteCode,
            @RequestParam(defaultValue = "0") long afterId,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "true") boolean dryRun) {
        var differences = wordCountService.differences(siteCode, afterId, limit);
        if (dryRun) return ApiResponse.success(differences);
        return ApiResponse.success(differences.stream()
                .map(row -> new NovelWordCountService.Difference(row.articleId(), row.before(),
                        wordCountService.recalc(row.articleId()))).toList());
    }

    /** 保留原有的按指定 ID 重算接口。 */
    @PostMapping("/word-count/recalc")
    public ApiResponse<List<Map<String, Object>>> recalc(@RequestParam List<Long> ids) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Long id : ids) {
            long words = wordCountService.recalc(id);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("articleId", id);
            item.put("wordCount", words);
            result.add(item);
        }
        return ApiResponse.success(result);
    }

    private List<Long[]> readPairs(Map<String, Object> body) {
        List<Long[]> pairs = new ArrayList<>();
        if (body == null || !(body.get("pairs") instanceof List<?> list)) {
            return pairs;
        }
        for (Object raw : list) {
            if (!(raw instanceof Map<?, ?> item)) {
                continue;
            }
            Long keepId = asLong(item.get("keepId"));
            Long duplicateId = asLong(item.get("duplicateId"));
            if (keepId != null && duplicateId != null) {
                pairs.add(new Long[]{keepId, duplicateId});
            }
        }
        return pairs;
    }



    private static Long asLong(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
