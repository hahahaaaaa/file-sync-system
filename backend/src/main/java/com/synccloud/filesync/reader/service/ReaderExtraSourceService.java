package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.reader.dto.BookSourceAdminDTO;
import com.synccloud.filesync.reader.dto.BookSourceDTO;
import com.synccloud.filesync.reader.dto.BookSourceDetailDTO;
import com.synccloud.filesync.reader.dto.MediaAcceptanceDTO;
import com.synccloud.filesync.reader.dto.PageResult;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.reader.spi.PgBookSourceStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * G34 书源管理 + G30/G31（P6）音频 18 条 / 图片 6 条验收。
 *
 * 验收分两层：
 * ① 静态规则检查（离线可跑）：书源必须能定位内容（search/ruleSearch + ruleContent），
 *    且规则里含音频或图片特征字段；
 * ② 在线首章探测（可选，需真实网络与 enabled=true）：用引擎跑一次搜索，
 *    成功返回条目即视为链路可用。是否「可播/首章可读」仍需在浏览器里人工确认。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderExtraSourceService {

    private static final String AUDIO = "audio";
    private static final String IMAGE = "image";
    private static final int AUDIO_TARGET = 15;
    private static final int IMAGE_TARGET = 4;

    private final BookSourceStore store;
    private final PgBookSourceStore dtoMapper;
    private final BookSourceImportService importService;
    private final OnlineReadService onlineReadService;
    private final ReaderHttpFetcher httpFetcher;

    public PageResult<BookSourceDTO> list(String type, String group, String keyword,
                                          Boolean enabled, Boolean enabledForReader, int page, int size) {
        // enabledForReader 是旧参数名（兼容旧前端）；单一开关后两者的判定完全一致
        Boolean enabledFilter = enabled != null ? enabled : enabledForReader;
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        String normalizedGroup = BookSourceImportService.normalizeGroup(group);
        // 未分组用 __UNGROUPED__ 作为筛选值，避免与「不筛选」的空串混淆
        boolean ungroupedOnly = "__UNGROUPED__".equalsIgnoreCase(normalizedGroup);
        List<BookSourceRecord> filtered = store.listAll().stream()
                .filter(r -> type == null || type.isBlank()
                        || type.equalsIgnoreCase(r.getBookSourceType()))
                .filter(r -> normalizedGroup == null
                        || (ungroupedOnly ? r.getBookSourceGroup() == null
                        : normalizedGroup.equalsIgnoreCase(r.getBookSourceGroup())))
                .filter(r -> enabledFilter == null
                        || enabledFilter.equals(Boolean.TRUE.equals(r.getEnabled())))
                .filter(r -> keyword == null || keyword.isBlank()
                        || contains(r.getName(), keyword) || contains(r.getBookSourceUrl(), keyword))
                .toList();
        int from = Math.min((safePage - 1) * safeSize, filtered.size());
        int to = Math.min(from + safeSize, filtered.size());
        List<BookSourceDTO> items = filtered.subList(from, to).stream().map(dtoMapper::toDTO).toList();
        return PageResult.<BookSourceDTO>builder().items(items).total(filtered.size())
                .page(safePage).size(safeSize).build();
    }

    public List<BookSourceDTO> mediaSources(String type) {
        return store.listAll().stream()
                .filter(r -> type.equalsIgnoreCase(r.getBookSourceType()))
                .map(dtoMapper::toDTO)
                .toList();
    }

    public MediaAcceptanceDTO.Stats stats() {
        List<BookSourceRecord> all = store.listAll();
        return new MediaAcceptanceDTO.Stats(
                all.size(),
                all.stream().filter(r -> Boolean.TRUE.equals(r.getEnabled())).count(),
                all.stream().filter(r -> !isTyped(r, AUDIO, IMAGE, "download")).count(),
                all.stream().filter(r -> isTyped(r, AUDIO)).count(),
                all.stream().filter(r -> isTyped(r, IMAGE)).count(),
                all.stream().filter(r -> isTyped(r, "download")).count(),
                all.stream().filter(r -> "OK".equalsIgnoreCase(r.getStatus())).count(),
                all.stream().filter(r -> "ERROR".equalsIgnoreCase(r.getStatus())).count());
    }

    public void setEnabled(Long id, boolean enabled) {
        store.setEnabledForReader(id, enabled);
    }

    /** 编辑弹窗回填：含 rule_json 与全部结构化规则字段。 */
    public BookSourceDetailDTO getDetail(Long id) {
        return toDetail(requireSource(id));
    }

    /**
     * 单条编辑：先取原记录再合并，避免 upsertAll 整行覆盖把 enabled/status 冲掉；
     * bookSourceUrl 保持原值（upsert 按 URL 定位，改它会变成 INSERT）。
     */
    public BookSourceDetailDTO update(Long id, BookSourceAdminDTO.UpdateRequest req) {
        BookSourceRecord cur = requireSource(id);
        boolean mergedEnabled = req.getEnabled() != null ? req.getEnabled() : Boolean.TRUE.equals(cur.getEnabled());
        BookSourceRecord merged = BookSourceRecord.builder()
                .id(cur.getId())
                .bookSourceUrl(cur.getBookSourceUrl())
                .name(pick(req.getName(), cur.getName()))
                .bookSourceGroup(BookSourceImportService.normalizeGroup(
                        pick(req.getBookSourceGroup(), cur.getBookSourceGroup())))
                .bookSourceType(pick(req.getBookSourceType(), cur.getBookSourceType()))
                // 单一开关：enabledForReader 只是兼容镜像，永远跟随 enabled
                .enabled(mergedEnabled)
                .enabledForReader(mergedEnabled)
                .status(cur.getStatus())
                .lastError(cur.getLastError())
                .version(cur.getVersion())
                .searchUrl(pick(req.getSearchUrl(), cur.getSearchUrl()))
                .exploreUrl(pick(req.getExploreUrl(), cur.getExploreUrl()))
                .ruleSearch(pick(req.getRuleSearch(), cur.getRuleSearch()))
                .ruleBookInfo(pick(req.getRuleBookInfo(), cur.getRuleBookInfo()))
                .ruleToc(pick(req.getRuleToc(), cur.getRuleToc()))
                .ruleContent(pick(req.getRuleContent(), cur.getRuleContent()))
                .header(pick(req.getHeader(), cur.getHeader()))
                .loginUrl(pick(req.getLoginUrl(), cur.getLoginUrl()))
                .bookUrlPattern(pick(req.getBookUrlPattern(), cur.getBookUrlPattern()))
                .concurrentRate(pick(req.getConcurrentRate(), cur.getConcurrentRate()))
                .ruleJson(pick(req.getRuleJson(), cur.getRuleJson()))
                .build();
        store.upsertAll(List.of(merged));
        return getDetail(id);
    }

    private BookSourceRecord requireSource(Long id) {
        return store.findById(id).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "书源不存在: " + id));
    }

    private static String pick(String value, String fallback) {
        return value != null ? value : fallback;
    }

    private static BookSourceDetailDTO toDetail(BookSourceRecord r) {
        return BookSourceDetailDTO.builder()
                .id(r.getId()).bookSourceUrl(r.getBookSourceUrl()).name(r.getName())
                .bookSourceGroup(r.getBookSourceGroup()).bookSourceType(r.getBookSourceType())
                .enabled(r.getEnabled()).enabledForReader(r.getEnabled())
                .status(r.getStatus()).lastError(r.getLastError())
                .searchUrl(r.getSearchUrl()).exploreUrl(r.getExploreUrl())
                .ruleSearch(r.getRuleSearch()).ruleBookInfo(r.getRuleBookInfo())
                .ruleToc(r.getRuleToc()).ruleContent(r.getRuleContent())
                .header(r.getHeader()).loginUrl(r.getLoginUrl())
                .bookUrlPattern(r.getBookUrlPattern()).concurrentRate(r.getConcurrentRate())
                .ruleJson(r.getRuleJson())
                .build();
    }

    public BookSourceImportService.ImportReport importSources(String path) {
        return importService.importFrom(path);
    }

    /** 前端上传的文件内容；复用幂等 importJson，兼容数组与备份包两种格式。 */
    public BookSourceImportService.ImportReport importFromText(String text) {
        return importService.importJson(text);
    }

    /** 从网络 URL 下载 JSON；ReaderHttpFetcher 已带 SSRF、重定向逐跳校验与 5MB 响应上限。 */
    public BookSourceImportService.ImportReport importFromUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new com.synccloud.filesync.reader.service.ReaderEngineException(
                    com.synccloud.filesync.reader.service.ReaderEngineErrorCode.PARSE, "请填写书源 JSON 地址");
        }
        ReaderHttpFetcher.Fetched fetched = httpFetcher.get(url.trim(), null, null);
        return importService.importJson(fetched.body());
    }

    /** 按清单 P6 口径生成验收报告；online=false 时只做离线静态检查。 */
    public MediaAcceptanceDTO.Report acceptance(String rawType, boolean online) {
        String type = AUDIO.equalsIgnoreCase(rawType) ? AUDIO : IMAGE;
        int target = AUDIO.equals(type) ? AUDIO_TARGET : IMAGE_TARGET;
        List<BookSourceRecord> sources = store.listAll().stream()
                .filter(r -> type.equalsIgnoreCase(r.getBookSourceType()))
                .toList();

        List<Callable<MediaAcceptanceDTO.Item>> tasks = new ArrayList<>();
        for (BookSourceRecord source : sources) {
            boolean staticOk = staticCheck(source, type);
            String staticMessage = staticMessage(source, type, staticOk);
            tasks.add(() -> {
                Boolean onlineOk = null;
                String message = staticMessage;
                if (online && Boolean.TRUE.equals(source.getEnabled())) {
                    try {
                        List<?> result = onlineReadService.search("测试", 1, source.getId());
                        onlineOk = result != null && !result.isEmpty();
                        message = staticMessage + "；在线搜索" + (Boolean.TRUE.equals(onlineOk) ? "有结果" : "无结果");
                    } catch (Exception e) {
                        onlineOk = false;
                        message = staticMessage + "；在线探测失败: " + shorten(e.getMessage());
                    }
                } else if (online) {
                    message = staticMessage + "；未启用 reader 引擎，跳过在线探测";
                }
                return new MediaAcceptanceDTO.Item(source.getId(), source.getName(), type,
                        staticOk, onlineOk, message);
            });
        }

        List<MediaAcceptanceDTO.Item> items = new ArrayList<>();
        if (online) {
            ExecutorService executor = Executors.newFixedThreadPool(Math.min(4, Math.max(1, tasks.size())));
            try {
                List<Future<MediaAcceptanceDTO.Item>> futures = executor.invokeAll(tasks);
                for (Future<MediaAcceptanceDTO.Item> future : futures) {
                    try {
                        items.add(future.get(60, TimeUnit.SECONDS));
                    } catch (Exception e) {
                        items.add(new MediaAcceptanceDTO.Item(null, "探测超时", type, false, false,
                                "在线探测超时，请稍后重试"));
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                for (BookSourceRecord source : sources) {
                    items.add(new MediaAcceptanceDTO.Item(source.getId(), source.getName(), type,
                            staticCheck(source, type), false, "在线探测被中断"));
                }
            } finally {
                executor.shutdownNow();
            }
        } else {
            for (Callable<MediaAcceptanceDTO.Item> task : tasks) {
                try {
                    items.add(task.call());
                } catch (Exception e) {
                    items.add(new MediaAcceptanceDTO.Item(null, "检查失败", type, false, null, e.getMessage()));
                }
            }
        }

        int staticPass = (int) items.stream().filter(MediaAcceptanceDTO.Item::staticOk).count();
        int onlinePass = (int) items.stream()
                .filter(i -> Boolean.TRUE.equals(i.onlineOk())).count();
        String note = online
                ? "在线探测已执行；音频可播/图片首章可读仍需在阅读器里人工确认（P6 口径）"
                : "当前为离线静态规则验收；真实网络、可用书源与运行实例就绪后可带 online=true 复跑";
        return new MediaAcceptanceDTO.Report(type, sources.size(), staticPass, onlinePass,
                target, online, items, note);
    }

    /** 静态判据：能定位内容（searchUrl/ruleSearch）且 ruleContent 含该类型的解析特征。 */
    private static boolean staticCheck(BookSourceRecord source, String type) {
        String content = lower(firstNonBlank(source.getRuleContent(), ""));
        String ruleJson = lower(firstNonBlank(source.getRuleJson(), ""));
        boolean hasEntry = notBlank(source.getSearchUrl()) || notBlank(source.getRuleSearch())
                || notBlank(source.getRuleToc()) || notBlank(source.getExploreUrl());
        if (!hasEntry) return false;
        if (!notBlank(source.getRuleContent()) && !ruleJson.contains("rulecontent")) return false;
        String probe = content + " " + ruleJson;
        if (AUDIO.equals(type)) {
            return probe.contains("audio") || probe.contains("mp3") || probe.contains("src")
                    || probe.contains("url") || probe.contains("@") || probe.contains("resource");
        }
        return probe.contains("img") || probe.contains("image") || probe.contains("src")
                || probe.contains("@") || probe.contains("url");
    }

    private static String staticMessage(BookSourceRecord source, String type, boolean ok) {
        if (ok) return "规则结构完整（" + type + "）";
        if (!notBlank(source.getSearchUrl()) && !notBlank(source.getRuleSearch())
                && !notBlank(source.getRuleToc()) && !notBlank(source.getExploreUrl())) {
            return "缺少搜索/目录入口规则";
        }
        return "内容规则缺失或未包含" + (AUDIO.equals(type) ? "音频" : "图片") + "解析特征";
    }

    private static boolean isTyped(BookSourceRecord record, String... types) {
        String value = record.getBookSourceType() == null ? "" : record.getBookSourceType().toLowerCase(Locale.ROOT);
        for (String type : types) if (type.equals(value)) return true;
        return false;
    }

    private static boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT));
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (notBlank(value)) return value;
        return "";
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static String shorten(String value) {
        if (value == null) return "";
        return value.length() <= 120 ? value : value.substring(0, 120);
    }
}
