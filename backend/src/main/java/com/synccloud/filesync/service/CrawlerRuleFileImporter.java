package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.repository.CrawlerRuleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 旧规则文件 → 数据库的一次性迁移（V37）。
 *
 * <p>规则从本地 JSON 改为数据库存储后，线上已经存在 {@code ./data/crawler/rules/*.json}
 * 里的真实规则（例如 106 条正文替换规则）。本组件在应用就绪后执行：</p>
 *
 * <ol>
 *   <li>目标类型在库里**已有规则**则跳过（幂等，重启/滚动发布都安全）；</li>
 *   <li>库里为空时，按 classpath 内置规则 → 数据目录里的旧文件的顺序取其一导入；</li>
 *   <li>导入成功后把旧文件重命名为 {@code *.imported-<时间戳>}，避免下次又被当数据源；</li>
 *   <li>导入失败的单个文件只记日志，不影响启动。</li>
 * </ol>
 *
 * <p>迁移完成后应用**不再读写任何规则文件**，文件仅作历史备份。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CrawlerRuleFileImporter {

    private static final TypeReference<List<Map<String, Object>>> RULE_LIST_TYPE = new TypeReference<>() {
    };
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final ObjectMapper crawlerObjectMapper;
    private final CrawlerRuleRepository ruleRepository;
    private final CrawlerRuleService ruleService;

    @Value("${crawler.rules.directory:./data/crawler/rules}")
    private String rulesDirectory;

    /** 只导入一次：应用就绪后执行，且受 DB 内容幂等保护。 */
    @EventListener(ApplicationReadyEvent.class)
    public void importLegacyRuleFiles() {
        for (CrawlerRuleService.RuleType type : CrawlerRuleService.RuleType.values()) {
            try {
                importIfEmpty(type.code);
            } catch (Exception e) {
                log.warn("采集规则迁移失败 type={}: {}", type.code, e.getMessage());
            }
        }
    }

    /**
     * 导入某一类型（幂等）。用 {@link CrawlerRuleService#importRules} 写库，
     * 它本身带 {@code @Transactional}，经代理调用才能生效 —— 所以这里不做同类自调用事务。
     */
    void importIfEmpty(String typeCode) {
        long existing = ruleRepository.countByRuleType(typeCode);
        if (existing > 0) {
            log.debug("采集规则已在库中 type={} count={}，跳过文件迁移", typeCode, existing);
            return;
        }

        CrawlerRuleService.RuleType type = CrawlerRuleService.RuleType.valueOf(
                typeCode.toUpperCase(Locale.ROOT));
        Map.Entry<Path, List<Map<String, Object>>> loaded = loadLegacyRules(type);
        if (loaded == null || loaded.getValue().isEmpty()) {
            log.info("采集规则迁移：没有任何可用规则文件 type={}，跳过", typeCode);
            return;
        }

        List<Map<String, Object>> rules = loaded.getValue();
        // 走 importRules 的 append 路径：统一归一化、重新分配 order 与主键
        Map<String, Object> result = ruleService.importRules(type.code, rules, "append");
        log.info("采集规则迁移完成 type={} 来源={} 导入={} 跳过={} 库内合计={}",
                type.code, loaded.getKey(), result.get("imported"), result.get("skipped"), result.get("total"));

        archive(loaded.getKey());
    }

    /**
     * 取候选规则：优先数据目录里的旧文件（可能有页面改过的内容），
     * 没有时退回 classpath 内置规则。
     */
    private Map.Entry<Path, List<Map<String, Object>>> loadLegacyRules(CrawlerRuleService.RuleType type) {
        Path path = Path.of(rulesDirectory, type.filename());
        if (Files.isRegularFile(path)) {
            try {
                String json = Files.readString(path, StandardCharsets.UTF_8);
                List<Map<String, Object>> rules = parse(json);
                if (rules != null && !rules.isEmpty()) {
                    return Map.entry(path, rules);
                }
            } catch (Exception e) {
                log.warn("读取旧规则文件失败 path={}: {}", path, e.getMessage());
            }
        }
        try {
            ClassPathResource resource = new ClassPathResource("crawler-rules/" + type.filename());
            if (resource.exists()) {
                List<Map<String, Object>> rules =
                        parse(resource.getContentAsString(StandardCharsets.UTF_8));
                if (rules != null && !rules.isEmpty()) {
                    return Map.entry(path, rules);
                }
            }
        } catch (Exception e) {
            log.warn("读取内置规则失败 type={}: {}", type.code, e.getMessage());
        }
        return null;
    }

    private List<Map<String, Object>> parse(String json) throws Exception {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<Map<String, Object>> rules = crawlerObjectMapper.readValue(json, RULE_LIST_TYPE);
        return rules == null ? List.of() : rules;
    }

    /** 导入后归档旧文件，避免再次被当作数据源。 */
    private void archive(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return;
        }
        Path target = path.resolveSibling(path.getFileName() + ".imported-" + LocalDateTime.now().format(STAMP));
        try {
            Files.move(path, target, StandardCopyOption.REPLACE_EXISTING);
            log.info("旧规则文件已归档: {} -> {}", path.getFileName(), target.getFileName());
        } catch (Exception e) {
            log.warn("归档旧规则文件失败 {}: {}", path, e.getMessage());
        }
    }
}
