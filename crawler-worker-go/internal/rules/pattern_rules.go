package rules

import (
	"regexp"
	"sort"
)

// PatternRule 是后端 `pattern` 类型规则（siteCode 前缀的点分 key + 正则），
// 用来把「解析口径」从代码搬到规则库：worker 只读取、按 key 覆盖，不重新发版。
type PatternRule struct {
	Key      string
	Name     string
	Group    string
	Example  string
	Pattern  string
	Order    int
	Compiled *regexp.Regexp
}

// ParsePatternRules 解析 `pattern` 规则列表（字段：key/name/group/example/pattern/enable/order）。
// 只保留能编译的正则；同 key 多条时按 order 取第一条。
func ParsePatternRules(items []map[string]any) []PatternRule {
	sorted := append([]map[string]any(nil), items...)
	sort.SliceStable(sorted, func(i, j int) bool {
		return intRuleValue(sorted[i], "order", intRuleValue(sorted[i], "serialNumber", 0)) <
			intRuleValue(sorted[j], "order", intRuleValue(sorted[j], "serialNumber", 0))
	})
	result := make([]PatternRule, 0, len(sorted))
	seen := make(map[string]bool, len(sorted))
	for _, item := range sorted {
		if !boolRuleValue(item, "enable", boolRuleValue(item, "isEnabled", true)) {
			continue
		}
		key := firstString(item, "key", "code")
		pattern := firstString(item, "pattern", "rule")
		if key == "" || pattern == "" || seen[key] {
			continue
		}
		compiled, err := regexp.Compile(pattern)
		if err != nil {
			continue
		}
		seen[key] = true
		result = append(result, PatternRule{
			Key:      key,
			Name:     firstString(item, "name"),
			Group:    firstString(item, "group"),
			Example:  firstString(item, "example"),
			Pattern:  pattern,
			Order:    intRuleValue(item, "order", 0),
			Compiled: compiled,
		})
	}
	return result
}

// PatternMap 把规则列表转成 key -> 正则，供适配器按 key 覆盖内置默认值。
func PatternMap(items []PatternRule) map[string]*regexp.Regexp {
	result := make(map[string]*regexp.Regexp, len(items))
	for _, item := range items {
		if item.Compiled == nil || item.Key == "" {
			continue
		}
		if _, exists := result[item.Key]; exists {
			continue
		}
		result[item.Key] = item.Compiled
	}
	return result
}
