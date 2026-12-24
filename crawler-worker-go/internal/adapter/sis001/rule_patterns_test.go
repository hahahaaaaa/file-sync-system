package sis001

import (
	"context"
	"regexp"
	"testing"
)

// 解析正则由后端规则库下发：同 key 覆盖内置默认值，worker 不需要改代码/重新发版。
func TestRefreshRulesOverridesParsingPatterns(t *testing.T) {
	adapter := New()
	defer setActivePatterns(nil)

	// 默认口径：`卷终` 不是状态行，`测试书名` 不是弱标题
	if patternFor(keyChapterStatusHeading).MatchString("卷终") {
		t.Fatalf("默认规则不应把 `卷终` 当状态行")
	}
	if adapter.IsWeakArticleTitle("测试书名") {
		t.Fatalf("默认规则不应把 `测试书名` 判成弱标题")
	}

	request := map[string]any{
		"_rule_loader": func(_ context.Context, ruleType string) ([]map[string]any, error) {
			if ruleType == "pattern" {
				return []map[string]any{
					{
						"key":     keyChapterStatusHeading,
						"name":    "完本状态行（自定义）",
						"enable":  true,
						"order":   0,
						"pattern": `^(?:未完待续|全文完|卷终)[\s。!！?？]*$`,
					},
					{
						"key":     keyTitleWeak,
						"name":    "弱标题（自定义，加「测试」前缀）",
						"enable":  true,
						"order":   1,
						"pattern": `^(?:测试.*|更新至.*|全文完)$`,
					},
					{
						// enable=false 的规则要忽略，继续用默认值
						"key":     keyChapterDivider,
						"enable":  false,
						"pattern": `^NOPE$`,
					},
				}, nil
			}
			return nil, nil
		},
	}
	if err := adapter.RefreshRules(context.Background(), request); err != nil {
		t.Fatalf("refresh rules: %v", err)
	}

	if !patternFor(keyChapterStatusHeading).MatchString("卷终") {
		t.Errorf("规则覆盖后 `卷终` 应判成状态行")
	}
	if !adapter.IsNonChapterLine("卷终") {
		t.Errorf("IsNonChapterLine 应使用规则覆盖后的状态行正则")
	}
	if !adapter.IsWeakArticleTitle("测试书名") {
		t.Errorf("规则覆盖后 `测试书名` 应判成弱标题")
	}
	// enable=false 的规则不生效，分隔线仍按默认判定
	if patternFor(keyChapterDivider).MatchString("NOPE") {
		t.Errorf("已禁用规则不应生效")
	}
}

// 规则库里没有 pattern 规则（或全部被禁用）时回到内置默认，避免行为漂移。
func TestSetActivePatternsNilRestoresDefaults(t *testing.T) {
	setActivePatterns(map[string]*regexp.Regexp{keyChapterStatusHeading: regexp.MustCompile(`^NOPE$`)})
	if !patternFor(keyChapterStatusHeading).MatchString("NOPE") {
		t.Fatalf("覆盖值未生效")
	}
	setActivePatterns(nil)
	if patternFor(keyChapterStatusHeading).MatchString("NOPE") {
		t.Fatalf("清空覆盖后应回到内置默认")
	}
	if !patternFor(keyChapterStatusHeading).MatchString("全文完") {
		t.Fatalf("内置默认应识别 `全文完`")
	}
}
