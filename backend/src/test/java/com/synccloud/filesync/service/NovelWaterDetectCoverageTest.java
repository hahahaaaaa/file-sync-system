package com.synccloud.filesync.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 灌水检测「已被现有规则覆盖」（skipCovered）判定测试。
 *
 * <p>2026-11-29 回归：线上 86 条灌水规则都是整句字面量，与正文里的实际句子常差一个标点
 * 或前缀，旧的「候选句是否包含规则整句」判断把已覆盖的句子全部判成未覆盖，
 * 导致检测结果把老规则该管住的句子又列一遍。</p>
 */
class NovelWaterDetectCoverageTest {

    private NovelWaterDetectService service;
    private Method isCovered;

    @BeforeEach
    void setUp() throws Exception {
        service = new NovelWaterDetectService(null, null, null);
        isCovered = NovelWaterDetectService.class
                .getDeclaredMethod("isCovered", String.class, List.class);
        isCovered.setAccessible(true);
    }

    @SuppressWarnings("unchecked")
    private boolean covered(String text, List<Map<String, Object>> rules) throws Exception {
        return (boolean) isCovered.invoke(service, text, rules);
    }

    private Map<String, Object> literalRule(String pattern) {
        return Map.of("pattern", pattern, "isEnabled", true, "isRegex", false);
    }

    /** 原有场景：候选句包含规则整句。 */
    @Test
    void exactSentenceShouldBeCovered() throws Exception {
        List<Map<String, Object>> rules = List.of(literalRule("（原文在uaa.com，这边缺了好几段。）"));
        assertTrue(covered("（原文在uaa.com，这边缺了好几段。）", rules));
    }

    /**
     * 关键回归：规则比正文多一个右括号 / 少一个前缀，旧逻辑判未覆盖。
     */
    @Test
    void punctuationDifferenceShouldStillBeCovered() throws Exception {
        List<Map<String, Object>> rules = List.of(
                literalRule("（原文在uaa.com，这边缺了好几段。）"),
                literalRule("（阅读中断，请移步有爱爱主站 uaa.com 解锁后续。）"));
        // 正文里没有那个多余的右括号
        assertTrue(covered("（原文在uaa.com，这边缺了好几段。", rules));
        assertTrue(covered("（阅读中断，请移步有爱爱主站 uaa.com 解锁后续。", rules));
    }

    /** 规则带前缀、正文是更短的片段，反向包含也算覆盖。 */
    @Test
    void ruleLongerThanCandidateShouldBeCovered() throws Exception {
        List<Map<String, Object>> rules = List.of(literalRule("少了点什么？去uaa点com看看就知道了。"));
        assertTrue(covered("去uaa点com看看就知道了。", rules));
    }

    /** 同一站点换种写法：规则命中 uaa，候选句说 uaa点com 也算已管住。 */
    @Test
    void sameSiteDifferentWordingShouldBeCovered() throws Exception {
        List<Map<String, Object>> rules = List.of(literalRule("有任何问题请访问 uaa.com 查看原文。"));
        assertTrue(covered("那是盗版漏抓了，去 uaa点com 补全吧。", rules));
    }

    /** 有爱爱 / 友爱爱 属于同一站点宣传，应互相覆盖。 */
    @Test
    void youaiaiVariantsShouldCoverEachOther() throws Exception {
        List<Map<String, Object>> rules = List.of(literalRule("本书只发布在有爱爱小说网。"));
        assertTrue(covered("记住「友爱爱」拼音首字母后面加个 a？", rules));
    }

    /** 与站点无关的规则不应误伤普通句子。 */
    @Test
    void unrelatedRuleShouldNotCoverNormalSentence() throws Exception {
        List<Map<String, Object>> rules = List.of(literalRule("请到公众号领取后续章节。"));
        assertFalse(covered("魏婉莹抿了抿唇，眼底闪过一丝若有若无的失落。", rules));
    }

    /** 停用的规则不参与覆盖判断。 */
    @Test
    void disabledRuleShouldNotCover() throws Exception {
        List<Map<String, Object>> rules = List.of(
                Map.of("pattern", "（原文在uaa.com，这边缺了好几段。）", "isEnabled", false, "isRegex", false));
        assertFalse(covered("（原文在uaa.com，这边缺了好几段。", rules));
    }

    /** isRegex 缺省按字面量处理：含括号的正则元字符不再被当正则。 */
    @Test
    void missingIsRegexShouldBeTreatedAsLiteral() throws Exception {
        List<Map<String, Object>> rules = List.of(Map.of("pattern", "（某站（uaa）宣传）"));
        // 字面量：正常包含即覆盖，不会因括号被当正则而抛异常/漏判
        assertTrue(covered("（某站（uaa）宣传）", rules));
    }

    /**
     * 显式 isRegex=true 时按正则处理。
     *
     * <p>这里刻意用一个**不含反斜杠转义**的模式，避免测试文件被反复保存/转义后
     * 正则里出现双反斜杠导致断言莫名其妙地失败（纯正则能力验证，与转义无关）。</p>
     */
    @Test
    void regexRuleShouldMatchByPattern() throws Exception {
        List<Map<String, Object>> rules = List.of(
                Map.of("pattern", "uaa[\u70b9.]com", "isEnabled", true, "isRegex", true));
        // uaa点com / uaa.com 都命中（[点.] 是字符类，不需要转义）
        assertTrue(covered("去 uaa点com 补全吧", rules));
        assertTrue(covered("去 uaa.com 补全吧", rules));
        // 不匹配的文本不应被判覆盖
        assertFalse(covered("这是一段正常正文。", rules));
    }

    /** 空规则库不应判覆盖。 */
    @Test
    void emptyRulesShouldNotCover() throws Exception {
        assertFalse(covered("去 uaa点com 补全吧。", List.of()));
    }
}
