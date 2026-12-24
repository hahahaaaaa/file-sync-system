package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.CrawlerRule;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerRuleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 采集规则落库（V37）后的服务行为测试。
 * 用 Mockito 接管仓库，只验证服务的归一化、去重、顺序与 payload 语义。
 */
@ExtendWith(MockitoExtension.class)
class CrawlerRuleServiceTest {

    @Mock
    private CrawlerRuleRepository repository;

    private CrawlerRuleService service;
    private final List<CrawlerRule> saved = new ArrayList<>();
    private final AtomicLong seq = new AtomicLong(0);

    @Test
    void validateReferencesOnlyForRegexBeforeImport() {
        assertThrows(BusinessException.class, () -> service.importRules("replace",
                List.of(Map.of("pattern", "(正文)", "replacement", "$2")), "append"));
        assertThrows(BusinessException.class, () -> service.createRule("replace",
                Map.of("pattern", "(正文)", "replacement", "${missing}")));
        assertTrue(saved.isEmpty());
        service.createRule("replace", Map.of("pattern", "(正文)", "replacement", "$1"));
        service.createRule("replace", Map.of("pattern", "标题", "isRegex", false, "replacement", "$2"));
        assertEquals(2, saved.size());
    }

    @BeforeEach
    void setUp() {
        service = new CrawlerRuleService(new ObjectMapper(), repository);
        saved.clear();
        seq.set(0);

        // 统一的 save 落库行为：分配自增主键，并记录下来供断言。
        // 用 lenient：部分用例（如 resolveType 拒绝非法类型）不会走到写库。
        lenient().when(repository.save(any(CrawlerRule.class))).thenAnswer(inv -> {
            CrawlerRule row = inv.getArgument(0);
            if (row.getId() == null) {
                row.setId(seq.incrementAndGet());
            }
            saved.add(row);
            return row;
        });
        lenient().when(repository.countByRuleType(anyString())).thenAnswer(inv ->
                saved.stream().filter(r -> r.getRuleType().equals(inv.getArgument(0))).count());
    }

    @Test
    void createRuleShouldPersistKeyAndPatternIntoColumns() {
        when(repository.maxSortOrder("pattern")).thenReturn(-1);

        Map<String, Object> created = service.createRule("pattern", Map.of(
                "key", "sis001.chapter.statusHeading",
                "pattern", "^(?:全文完|卷终)$"
        ));

        assertEquals("sis001.chapter.statusHeading", created.get("key"));
        assertEquals("^(?:全文完|卷终)$", created.get("pattern"));
        assertEquals(true, created.get("enable"));
        assertEquals("解析口径", created.get("group"));
        assertNotNull(created.get("id"));

        assertEquals(1, saved.size());
        CrawlerRule row = saved.get(0);
        assertEquals("pattern", row.getRuleType());
        assertEquals("sis001.chapter.statusHeading", row.getRuleKey());
        assertTrue(row.getPayload().contains("statusHeading"), "payload 必须保存完整规则 JSON");
    }

    @Test
    void replaceRulesShouldKeepIsRegexFalseAndDefaults() {
        when(repository.maxSortOrder("replace")).thenReturn(-1, 0);

        service.createRule("replace", Map.of("pattern", "uaa点com", "isRegex", false));
        service.createRule("replace", Map.of("pattern", "有爱爱", "isRegex", false));

        assertEquals(2, saved.size());
        // 顺序递增
        assertEquals(0, saved.get(0).getSortOrder());
        assertEquals(1, saved.get(1).getSortOrder());
        // isRegex=false 必须原样保留，不能被默认成 true
        assertFalse(saved.get(0).getIsRegex());
        assertEquals("uaa点com", saved.get(0).getPattern());
    }

    @Test
    void importAppendShouldSkipDuplicatePattern() {
        when(repository.maxSortOrder("replace")).thenReturn(-1);
        when(repository.findDuplicate("replace", "uaa点com", "")).thenReturn(
                Optional.of(CrawlerRule.builder().id(1L).ruleType("replace").pattern("uaa点com").build()));
        when(repository.findDuplicate("replace", "有爱爱", "")).thenReturn(Optional.empty());

        Map<String, Object> result = service.importRules("replace", List.of(
                Map.of("pattern", "uaa点com"),
                Map.of("pattern", "有爱爱")
        ), "append");

        assertEquals(1, result.get("imported"));
        assertEquals(1, result.get("skipped"));
        assertEquals(1, saved.size(), "只应写入未重复的那一条");
        assertEquals("有爱爱", saved.get(0).getPattern());
    }

    @Test
    void importReplaceShouldClearThenWriteAll() {
        Map<String, Object> result = service.importRules("replace", List.of(
                Map.of("id", 1, "pattern", "旧文件第一条"),
                Map.of("id", 2, "pattern", "旧文件第二条")
        ), "replace");

        verify(repository).deleteByRuleType("replace");
        assertEquals(2, result.get("imported"));
        assertEquals(2, saved.size());
        // 导入文件里的 id 不能当主键用
        CrawlerRule row = saved.get(0);
        assertNotNull(row.getPayload());
        assertTrue(row.getPayload().contains("旧文件第一条"));
    }

    @Test
    void updateShouldPreserveIdAndOrder() {
        CrawlerRule existing = CrawlerRule.builder()
                .id(7L).ruleType("replace").pattern("uaa").sortOrder(3).payload("{}").build();
        when(repository.findById(7L)).thenReturn(Optional.of(existing));

        Map<String, Object> updated = service.updateRule("replace", "7", Map.of("pattern", "uaa.com"));

        assertEquals(7L, updated.get("id"));
        assertEquals(3, updated.get("order"));
        assertEquals("uaa.com", updated.get("pattern"));
        verify(repository).save(any(CrawlerRule.class));
    }

    @Test
    void updateShouldRejectRuleOfAnotherType() {
        CrawlerRule existing = CrawlerRule.builder()
                .id(7L).ruleType("toc").pattern("x").sortOrder(0).payload("{}").build();
        when(repository.findById(7L)).thenReturn(Optional.of(existing));

        assertThrows(BusinessException.class,
                () -> service.updateRule("replace", "7", Map.of("pattern", "y")));
        verify(repository, never()).save(any());
    }

    @Test
    void deleteUnknownRuleShouldThrow() {
        when(repository.findById(999L)).thenReturn(Optional.empty());
        assertThrows(BusinessException.class, () -> service.deleteRule("replace", "999"));
    }

    @Test
    void listRulesShouldRestorePayloadAndOverrideIdAndOrder() {
        CrawlerRule row = CrawlerRule.builder()
                .id(12L)
                .ruleType("replace")
                .sortOrder(5)
                .pattern("uaa点com")
                .isRegex(false)
                // 历史 payload 里带旧 id，读出时应以列值为准
                .payload("{\"id\":999,\"pattern\":\"uaa点com\",\"isEnabled\":true,\"replacement\":\"\"}")
                .build();
        when(repository.findByRuleTypeOrderBySortOrderAscIdAsc("replace")).thenReturn(List.of(row));

        List<Map<String, Object>> rules = service.listRules("replace");

        assertEquals(1, rules.size());
        assertEquals(12L, rules.get(0).get("id"), "id 必须以库主键为准");
        assertEquals(5, rules.get(0).get("order"));
        assertEquals("uaa点com", rules.get(0).get("pattern"));
        assertEquals(true, rules.get(0).get("isEnabled"));
    }

    @Test
    void resolveTypeShouldRejectUnknownType() {
        assertThrows(BusinessException.class, () -> service.listRules("nope"));
    }

    @Test
    void exportFilenameShouldStayStable() {
        assertEquals("exportReplaceRule.json", service.exportFilename("replace"));
        assertEquals("exportPatternRule.json", service.exportFilename("pattern"));
        assertEquals("exportTxtTocRule.json", service.exportFilename("toc"));
    }

    /** 导入时 order 应从当前最大值往后排，不覆盖已有顺序。 */
    @Test
    void importAppendShouldContinueAfterMaxOrder() {
        when(repository.maxSortOrder("replace")).thenReturn(41);
        when(repository.findDuplicate(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        service.importRules("replace", List.of(Map.of("pattern", "新规则")), "append");

        ArgumentCaptor<CrawlerRule> captor = ArgumentCaptor.forClass(CrawlerRule.class);
        verify(repository).save(captor.capture());
        assertEquals(42, captor.getValue().getSortOrder());
    }

    @Test
    void importShouldNotWriteWhenAllDuplicate() {
        when(repository.maxSortOrder("replace")).thenReturn(0);
        when(repository.findDuplicate("replace", "uaa", "")).thenReturn(Optional.of(
                CrawlerRule.builder().id(1L).ruleType("replace").pattern("uaa").build()));

        Map<String, Object> result = service.importRules("replace", List.of(Map.of("pattern", "uaa")), "append");

        assertEquals(0, result.get("imported"));
        assertEquals(1, result.get("skipped"));
        verify(repository, times(0)).save(any());
    }

    /** 需求 #3：提交的 order 必须生效，并把让位区间的规则顺延。 */
    @Test
    void updateShouldApplySubmittedOrderAndShiftOthers() {
        CrawlerRule target = CrawlerRule.builder()
                .id(4L).ruleType("replace").pattern("d").sortOrder(3).payload("{}").build();
        List<CrawlerRule> rows = new ArrayList<>(List.of(
                CrawlerRule.builder().id(1L).ruleType("replace").pattern("a").sortOrder(0).payload("{}").build(),
                CrawlerRule.builder().id(2L).ruleType("replace").pattern("b").sortOrder(1).payload("{}").build(),
                CrawlerRule.builder().id(3L).ruleType("replace").pattern("c").sortOrder(2).payload("{}").build(),
                target));
        when(repository.findById(4L)).thenReturn(Optional.of(target));
        when(repository.findByRuleTypeOrderBySortOrderAscIdAsc("replace")).thenReturn(rows);

        Map<String, Object> updated = service.updateRule("replace", "4", Map.of("pattern", "d", "order", 1));

        assertEquals(1, updated.get("order"));
        assertEquals(1, target.getSortOrder());
        // 原来 order 1、2 的两条各退一位，order 0 不动
        assertEquals(0, rows.get(0).getSortOrder());
        assertEquals(2, rows.get(1).getSortOrder());
        assertEquals(3, rows.get(2).getSortOrder());
        verify(repository).saveAll(any());
    }

    @Test
    void tocOrderShouldUseColumnEvenWhenPayloadContainsOldSerialNumber() {
        var row = CrawlerRule.builder().id(12L).ruleType("toc").sortOrder(3)
                .payload("{\"serialNumber\":99}").build();
        when(repository.findByRuleTypeOrderBySortOrderAscIdAsc("toc")).thenReturn(List.of(row));
        var item = service.listRules("toc").get(0);
        assertEquals(3, item.get("serialNumber"));
        assertEquals(3, item.get("order"));
        assertEquals(7, service.normalizeRule(CrawlerRuleService.RuleType.TOC, Map.of("serialNumber", 7), 1).get("order"));
        assertThrows(BusinessException.class, () -> service.reorderRules("toc", List.of(Map.of("id", 99))));
    }

    /** 需求 #3：批量重排后序号连续且无重号。 */
    @Test
    void reorderShouldRenumberSequentially() {
        List<CrawlerRule> rows = new ArrayList<>(List.of(
                CrawlerRule.builder().id(1L).ruleType("replace").pattern("a").sortOrder(0).payload("{}").build(),
                CrawlerRule.builder().id(2L).ruleType("replace").pattern("b").sortOrder(1).payload("{}").build(),
                CrawlerRule.builder().id(3L).ruleType("replace").pattern("c").sortOrder(2).payload("{}").build()));
        when(repository.findByRuleTypeOrderBySortOrderAscIdAsc("replace")).thenReturn(rows);
        when(repository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        service.reorderRules("replace", List.of(Map.of("id", 3, "order", 0)));

        // 目标规则排到最前，其余保持相对顺序，重编为 0,1,2（断言落库顺序）
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CrawlerRule>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(captor.capture());
        List<CrawlerRule> ordered = captor.getValue();
        assertEquals(3L, ordered.get(0).getId());
        assertEquals(0, ordered.get(0).getSortOrder());
        assertEquals(1L, ordered.get(1).getId());
        assertEquals(1, ordered.get(1).getSortOrder());
        assertEquals(2L, ordered.get(2).getId());
        assertEquals(2, ordered.get(2).getSortOrder());
    }
}
