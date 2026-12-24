package rules

import (
	"strings"
	"testing"
)

func TestParseReplaceRulesAppliesEnabledContentRules(t *testing.T) {
	parsed := ParseReplaceRules([]map[string]any{
		{"isEnabled": true, "scopeContent": true, "name": "replace", "pattern": "foo", "replacement": "bar"},
		{"isEnabled": false, "scopeContent": true, "pattern": "bar", "replacement": "baz"},
	})
	if got := ApplyReplaceRules("foo", parsed); got != "bar" {
		t.Fatalf("unexpected replace result: %q", got)
	}
}

func TestParseReplaceRulesKeepsCommonParagraphSplitFallback(t *testing.T) {
	parsed := ParseReplaceRules([]map[string]any{
		{
			"isEnabled":    true,
			"scopeContent": true,
			"pattern":      `(?<=[\d\w，、•《》]{15}(。|；|[！？]{1,2}|……|——)”？)(?=[\d\w《][\d\w，、•《》]{25})`,
			"replacement":  "\n",
		},
	})
	if len(parsed) != 1 || !parsed[0].CommonParagraphSplit {
		t.Fatalf("expected common split fallback: %#v", parsed)
	}
	left := strings.Repeat("甲", 15) + "。"
	right := strings.Repeat("乙", 26)
	if got := ApplyReplaceRules(left+right, parsed); !strings.Contains(got, "。\n乙") {
		t.Fatalf("expected paragraph split, got %q", got)
	}
}

func TestParseTocRulesPrefersCanonicalOrder(t *testing.T) {
	got := ParseTocRules([]map[string]any{
		{"enable": true, "name": "old", "serialNumber": 1, "rule": "old"},
		{"enable": true, "name": "first", "order": 0, "serialNumber": 9, "rule": "first"},
	})
	if len(got) != 2 || got[0].Name != "first" {
		t.Fatalf("unexpected order: %#v", got)
	}
}

func TestParseTocRulesConvertsSimpleLookbehindAndSkipsInvalidRules(t *testing.T) {
	parsed := ParseTocRules([]map[string]any{
		{"enable": true, "serialNumber": 1, "name": "toc", "rule": `(?<=[\s　]{0,4})(?:[☆★].{1,30})$`},
		{"enable": true, "serialNumber": 2, "name": "invalid", "rule": `(?<#{3,6}).{1,40}?(?#)`},
	})
	if len(parsed) != 1 {
		t.Fatalf("unexpected toc rules: %#v", parsed)
	}
	if !MatchesTocRule("☆、弟弟的女友", parsed) {
		t.Fatal("expected converted toc rule to match")
	}
}
