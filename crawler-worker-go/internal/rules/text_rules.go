package rules

import (
	"log"
	"regexp"
	"sort"
	"strings"
	"unicode"
)

type ReplaceRule struct {
	Literal, Staged      bool
	Name                 string
	Pattern              string
	Replacement          string
	Compiled             *regexp.Regexp
	CommonParagraphSplit bool
}

type TocRule struct {
	Name     string
	Pattern  string
	Compiled *regexp.Regexp
}

var (
	tocPrefixLookbehindRe       = regexp.MustCompile(`^\(\?<=\[([^\]]+)\](\{0,\d+\})?\)`)
	negativeLookaheadRe         = regexp.MustCompile(`\(\?![^)]*\)`)
	commonParagraphLeftContext  = regexp.MustCompile(`[\p{L}\p{N}_，、•《》]{15}(?:。|；|[！？]{1,2}|……|——)”?$`)
	commonParagraphRightContext = regexp.MustCompile(`^[\p{L}\p{N}_《][\p{L}\p{N}_，、•《》]{25}`)
)

func ParseReplaceRules(items []map[string]any) []ReplaceRule {
	result := make([]ReplaceRule, 0)
	for _, item := range items {
		if !boolRuleValue(item, "isEnabled", boolRuleValue(item, "enable", false)) {
			continue
		}
		if !boolRuleValue(item, "scopeContent", true) {
			continue
		}
		pattern := firstString(item, "pattern", "rule")
		if pattern == "" {
			continue
		}
		rule := ReplaceRule{
			Name:        firstString(item, "name"),
			Pattern:     pattern,
			Replacement: firstString(item, "replacement"),
		}
		rule.Staged = firstString(item, "effectiveStage") != ""
		if rule.Staged {
			rule.Pattern, _ = item["pattern"].(string)
			rule.Replacement, _ = item["replacement"].(string)
			pattern = rule.Pattern
			if !boolRuleValue(item, "isRegex", true) {
				rule.Literal = true
				result = append(result, rule)
				continue
			}
		}
		if compiled, err := regexp.Compile(pattern); err == nil {
			rule.Compiled = compiled
			result = append(result, rule)
			continue
		}
		if isCommonParagraphSplitRule(pattern) {
			rule.CommonParagraphSplit = true
			result = append(result, rule)
		} else {
			log.Printf("unsupported replacement rule id=%v", item["id"])
		}
	}
	return result
}

func ParseTocRules(items []map[string]any) []TocRule {
	sorted := append([]map[string]any(nil), items...)
	sort.SliceStable(sorted, func(i, j int) bool {
		return intRuleValue(sorted[i], "order", intRuleValue(sorted[i], "serialNumber", 0)) < intRuleValue(sorted[j], "order", intRuleValue(sorted[j], "serialNumber", 0))
	})
	result := make([]TocRule, 0)
	for _, item := range sorted {
		if !boolRuleValue(item, "enable", boolRuleValue(item, "isEnabled", false)) {
			continue
		}
		pattern := firstString(item, "rule", "pattern")
		if pattern == "" {
			continue
		}
		compatiblePattern := CompatibleTocPattern(pattern)
		if compatiblePattern == "" {
			compatiblePattern = pattern
		}
		if unsupportedReason(compatiblePattern) != "" {
			continue
		}
		compiled, err := regexp.Compile(compatiblePattern)
		if err != nil {
			continue
		}
		result = append(result, TocRule{Name: firstString(item, "name"), Pattern: pattern, Compiled: compiled})
	}
	return result
}

var marker = regexp.MustCompile("(?m)^[\\t 　]*(?:\\[插图\\]|【插图】)[\\t 　]*\\r?$")

func ApplyReplaceRules(text string, rules []ReplaceRule) string {
	if len(rules) == 0 || !rules[0].Staged || !strings.Contains(text, "插图") {
		return replaceBlock(text, rules)
	}
	var out strings.Builder
	start := 0
	for _, span := range marker.FindAllStringIndex(text, -1) {
		left, right := span[0], span[1]
		if left > start && text[left-1] == '\n' {
			left--
			if left > start && text[left-1] == '\r' {
				left--
			}
		}
		if right < len(text) && text[right] == '\n' {
			right++
		}
		out.WriteString(replaceBlock(text[start:left], rules))
		out.WriteString(text[left:right])
		start = right
	}
	out.WriteString(replaceBlock(text[start:], rules))
	return out.String()
}

func replaceBlock(text string, rules []ReplaceRule) string {
	if text == "" {
		return ""
	}
	result := text
	for _, rule := range rules {
		switch {
		case rule.Literal:
			result = strings.ReplaceAll(result, rule.Pattern, rule.Replacement)
		case rule.Compiled != nil:
			result = rule.Compiled.ReplaceAllString(result, rule.Replacement)
		case rule.CommonParagraphSplit:
			result = ApplyCommonParagraphSplit(result, rule.Replacement)
		}
	}
	return result
}

func MatchesTocRule(line string, rules []TocRule) bool {
	if strings.TrimSpace(line) == "" {
		return false
	}
	candidates := []string{line, strings.TrimSpace(line)}
	for _, rule := range rules {
		if rule.Compiled == nil {
			continue
		}
		for _, candidate := range candidates {
			if rule.Compiled.MatchString(candidate) {
				return true
			}
		}
	}
	return false
}

func CompatibleTocPattern(pattern string) string {
	converted := pattern
	if match := tocPrefixLookbehindRe.FindStringSubmatch(pattern); match != nil {
		quantifier := match[2]
		if quantifier == "" {
			quantifier = "{0,4}"
		}
		converted = "^[" + match[1] + "]" + quantifier + pattern[len(match[0]):]
	}
	converted = negativeLookaheadRe.ReplaceAllString(converted, "")
	if unsupportedReason(converted) != "" {
		return ""
	}
	return converted
}

func ApplyCommonParagraphSplit(text, replacement string) string {
	if text == "" {
		return text
	}
	runes := []rune(text)
	insertAt := map[int]bool{}
	for index := 1; index < len(runes); index++ {
		if runes[index-1] == '”' && runes[index] == '“' {
			if continuousNonSpaceRunes(runes, index-21, index) >= 21 && continuousNonSpaceRunes(runes, index, index+21) >= 21 {
				insertAt[index] = true
			}
			continue
		}
		if runes[index] == '\r' || runes[index] == '\n' {
			continue
		}
		previous := string(runes[max(0, index-24):index])
		upcoming := string(runes[index:min(len(runes), index+32)])
		if commonParagraphLeftContext.MatchString(previous) && commonParagraphRightContext.MatchString(upcoming) {
			insertAt[index] = true
		}
	}
	if len(insertAt) == 0 {
		return text
	}
	var builder strings.Builder
	for index, r := range runes {
		if insertAt[index] {
			builder.WriteString(replacement)
		}
		builder.WriteRune(r)
	}
	return builder.String()
}

func isCommonParagraphSplitRule(pattern string) bool {
	return strings.Contains(pattern, "{15}") && strings.Contains(pattern, "{25}") && strings.Contains(pattern, "(?<=") && strings.Contains(pattern, "(?=")
}

func continuousNonSpaceRunes(runes []rune, start, end int) int {
	if start < 0 || end > len(runes) {
		return 0
	}
	for _, r := range runes[start:end] {
		if unicode.IsSpace(r) {
			return 0
		}
	}
	return end - start
}

func boolRuleValue(item map[string]any, key string, fallback bool) bool {
	switch value := item[key].(type) {
	case bool:
		return value
	default:
		return fallback
	}
}

func intRuleValue(item map[string]any, key string, fallback int) int {
	switch value := item[key].(type) {
	case int:
		return value
	case float64:
		return int(value)
	case float32:
		return int(value)
	default:
		return fallback
	}
}
