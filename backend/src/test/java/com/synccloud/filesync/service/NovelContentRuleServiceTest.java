package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelContentRuleResultDTO;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NovelContentRuleServiceTest {
    @Test
    void stagedRulesPreserveMarkersAndResolveOverlappingPrompts() {
        var service = mock(CrawlerRuleService.class);
        String prompt = "【系统提示：此处省略两千字，全文请移步 UAA.com】";
        var general = rule("290", 5, true, true, "uaa", "此处省略[^】]+】", "");
        general.put("regexStage", "FALLBACK");
        var specific = rule("224", 57, true, true, "uaa", prompt, "");
        when(service.listRules("replace")).thenReturn(List.of(general, specific));
        var engine = new NovelContentRuleService(service, new ObjectMapper());
        assertEquals("甲乙", engine.applyContentRules("uaa", "甲" + prompt + "乙").getContent());
        specific.put("isRegex", false);
        var shortText = rule("短", 1, true, true, "uaa", "UAA.com", "$1");
        shortText.put("isRegex", false);
        when(service.listRules("replace")).thenReturn(List.of(shortText, specific, general,
                rule("清理", 1, true, true, "uaa", "插图", "")));
        assertEquals("甲乙\n[插图]\n【插图】\n$1 UAAxcom",
                engine.exportFilters().apply("uaa").apply("甲" + prompt + "乙\n[插图]\n【插图】\nUAA.com UAAxcom"));
    }

    @Test
    void applyContentRulesShouldFilterAndApplyByOrder() {
        CrawlerRuleService ruleService = mock(CrawlerRuleService.class);
        when(ruleService.listRules("replace")).thenReturn(List.of(
                rule("disabled", 0, true, false, "uaa", "A", "X"),
                rule("other-site", 1, true, true, "sis001", "A", "X"),
                rule("second", 2, true, true, "uaa", "B", "C"),
                rule("first", 1, true, true, "uaa", "A", "B")
        ));

        NovelContentRuleResultDTO result = new NovelContentRuleService(ruleService, new ObjectMapper())
                .applyContentRules("uaa", "A");

        assertEquals("C", result.getContent());
        assertEquals(2, result.getAppliedCount());
        assertEquals(List.of(), result.getWarnings());
    }

    @Test
    void applyContentRulesShouldWarnAndContinueOnBadRegex() {
        CrawlerRuleService ruleService = mock(CrawlerRuleService.class);
        when(ruleService.listRules("replace")).thenReturn(List.of(
                rule("bad", 1, true, true, "uaa", "(", "x"),
                rule("good", 2, true, true, "uaa", "A", "B")
        ));

        NovelContentRuleResultDTO result = new NovelContentRuleService(ruleService, new ObjectMapper())
                .applyContentRules("uaa", "A");

        assertEquals("B", result.getContent());
        assertEquals(1, result.getAppliedCount());
        assertEquals(1, result.getWarnings().size());
    }

    private Map<String, Object> rule(String name, int order, boolean contentScope, boolean enabled,
                                     String siteCode, String pattern, String replacement) {
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("name", name);
        rule.put("order", order);
        rule.put("scopeContent", contentScope);
        rule.put("isEnabled", enabled);
        rule.put("siteCode", siteCode);
        rule.put("pattern", pattern);
        rule.put("replacement", replacement);
        rule.put("isRegex", true);
        return rule;
    }
}
