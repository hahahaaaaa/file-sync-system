package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.repository.FileFilterListRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 采集全局黑白名单：作品级的黑名单/白名单，所有采集任务共用一份。
 *
 * <p>V40 起复用 {@code file_filter_list}，靠 {@code scope=CRAWL} 与文件名单隔离。
 * 语义（2026-12-13 与用户确认）：</p>
 * <ul>
 *   <li><b>黑名单命中 → 不采集</b>，对应旧的 {@code options.skipSourceIds}；</li>
 *   <li><b>白名单命中 → 强制采集</b>，覆盖黑名单与其它跳过规则；</li>
 *   <li>白名单只做「豁免」，不会把采集范围收窄成「只采白名单」。</li>
 * </ul>
 *
 * <p>匹配维度：{@link FileFilterList.MatchType#ID}（作品 ID / 完整链接，精确）
 * 与 {@link FileFilterList.MatchType#TITLE}（书名，归一化后精确或包含）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerFilterService {

    /** worker 通过 {@code /crawler/internal/filters} 拉取时的 siteCode 特殊值：不按站点过滤。 */
    public static final String ALL_SITES = "*";

    private final FileFilterListRepository filterListRepository;

    /**
     * 读取采集名单（worker 用）。{@code siteCode} 为空或 {@code *} 表示所有站点。
     * 返回结构与 worker 的 {@code CrawlerFilterList} 一一对应。
     */
    public Map<String, Object> forWorker(String siteCode) {
        String normalized = normalizeSiteCode(siteCode);
        List<FileFilterList> entries = normalized == null
                ? filterListRepository.findCrawlEntries()
                : filterListRepository.findCrawlEntriesForSite(normalized);

        List<Map<String, Object>> blacklist = new ArrayList<>();
        List<Map<String, Object>> whitelist = new ArrayList<>();
        for (FileFilterList entry : entries) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("matchType", entry.getMatchType() == null ? "ID" : entry.getMatchType().name());
            view.put("value", entry.getFileId());
            view.put("label", entry.getFileName());
            view.put("siteCode", entry.getSiteCode());
            view.put("reason", entry.getReason());
            if (entry.getListType() == FileFilterList.ListType.WHITELIST) {
                whitelist.add(view);
            } else {
                blacklist.add(view);
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("siteCode", normalized == null ? ALL_SITES : normalized);
        payload.put("blacklist", blacklist);
        payload.put("whitelist", whitelist);
        return payload;
    }

    /** 采集名单列表（页面用），按名单类型 / 站点 / 关键词过滤。 */
    public List<FileFilterList> list(String listType, String siteCode, String keyword) {
        List<FileFilterList> items = filterListRepository.findCrawlEntries();
        FileFilterList.ListType wanted = parseListType(listType);
        String normalizedSite = normalizeSiteCode(siteCode);
        String normalizedKeyword = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        return items.stream()
                .filter(item -> wanted == null || item.getListType() == wanted)
                .filter(item -> normalizedSite == null
                        || (item.getSiteCode() == null || item.getSiteCode().equals(normalizedSite)))
                .filter(item -> normalizedKeyword.isEmpty()
                        || contains(item.getFileId(), normalizedKeyword)
                        || contains(item.getFileName(), normalizedKeyword)
                        || contains(item.getReason(), normalizedKeyword))
                .toList();
    }

    /**
     * 新增一条采集名单。已存在同 scope/类型/匹配方式/值的条目时直接返回旧条目（幂等）。
     */
    @Transactional
    public FileFilterList add(String listType, String matchType, String value, String label,
                              String siteCode, String reason) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("白名单/黑名单内容不能为空");
        }
        FileFilterList.ListType wantedList = parseListType(listType);
        if (wantedList == null) {
            throw new IllegalArgumentException("listType 只能是 BLACKLIST 或 WHITELIST");
        }
        FileFilterList.MatchType wantedMatch = parseMatchType(matchType);
        String trimmed = value.trim();
        // 名单只做精确去重；书名包含匹配交给匹配阶段处理
        if (filterListRepository.existsByScopeAndListTypeAndMatchTypeAndFileId(
                FileFilterList.Scope.CRAWL, wantedList, wantedMatch, trimmed)) {
            return filterListRepository.findCrawlEntries().stream()
                    .filter(item -> item.getListType() == wantedList
                            && item.getMatchType() == wantedMatch
                            && trimmed.equals(item.getFileId()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("名单条目刚写入却读不到: " + trimmed));
        }
        FileFilterList entry = FileFilterList.builder()
                .fileId(trimmed)
                .fileName(label == null || label.isBlank() ? trimmed : label.trim())
                .listType(wantedList)
                .scope(FileFilterList.Scope.CRAWL)
                .matchType(wantedMatch)
                .siteCode(normalizeSiteCode(siteCode))
                .enabled(Boolean.TRUE)
                .reason(reason == null || reason.isBlank() ? null : reason.trim())
                .build();
        FileFilterList saved = filterListRepository.save(entry);
        log.info("新增采集名单: type={} match={} value={} site={}",
                wantedList, wantedMatch, trimmed, saved.getSiteCode());
        return saved;
    }

    /** 启用 / 停用一条采集名单（停用后 worker 不再收到该条目）。 */
    @Transactional
    public FileFilterList setEnabled(Long id, boolean enabled) {
        FileFilterList entry = requireCrawlEntry(id);
        entry.setEnabled(enabled);
        return filterListRepository.save(entry);
    }

    @Transactional
    public void delete(Long id) {
        FileFilterList entry = requireCrawlEntry(id);
        filterListRepository.delete(entry);
        log.info("删除采集名单: id={} type={} value={}", id, entry.getListType(), entry.getFileId());
    }

    private FileFilterList requireCrawlEntry(Long id) {
        FileFilterList entry = filterListRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("名单条目不存在: " + id));
        if (entry.getScope() != FileFilterList.Scope.CRAWL) {
            throw new IllegalArgumentException("该条目属于文件名单，不能在采集名单里修改: " + id);
        }
        return entry;
    }

    private FileFilterList.ListType parseListType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim().toUpperCase(Locale.ROOT);
        for (FileFilterList.ListType type : FileFilterList.ListType.values()) {
            if (type.name().equals(text)) {
                return type;
            }
        }
        return null;
    }

    private FileFilterList.MatchType parseMatchType(String value) {
        if (value == null || value.isBlank()) {
            return FileFilterList.MatchType.ID;
        }
        String text = value.trim().toUpperCase(Locale.ROOT);
        return "TITLE".equals(text) ? FileFilterList.MatchType.TITLE : FileFilterList.MatchType.ID;
    }

    /** 站点 code 归一化：空 / {@code *} 都表示「所有站点」，返回 null。 */
    private String normalizeSiteCode(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.isEmpty() || ALL_SITES.equals(text)) {
            return null;
        }
        return text.toLowerCase(Locale.ROOT);
    }

    private boolean contains(String value, String normalizedKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(normalizedKeyword);
    }
}
