package rules

import (
	"encoding/json"
	"fmt"
	"os"
	"regexp"
	"strings"
)

type RegexIssue struct {
	ID      any    `json:"id,omitempty"`
	Name    string `json:"name,omitempty"`
	Pattern string `json:"pattern"`
	Reason  string `json:"reason"`
}

func ScanRuleFile(path string) ([]RegexIssue, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var items []map[string]any
	if err := json.Unmarshal(raw, &items); err != nil {
		return nil, err
	}
	issues := make([]RegexIssue, 0)
	for _, item := range items {
		pattern := firstString(item, "rule", "pattern")
		if pattern == "" {
			continue
		}
		if reason := unsupportedReason(pattern); reason != "" {
			issues = append(issues, RegexIssue{ID: item["id"], Name: firstString(item, "name"), Pattern: pattern, Reason: reason})
			continue
		}
		if _, err := regexp.Compile(pattern); err != nil {
			issues = append(issues, RegexIssue{ID: item["id"], Name: firstString(item, "name"), Pattern: pattern, Reason: err.Error()})
		}
	}
	return issues, nil
}

func unsupportedReason(pattern string) string {
	switch {
	case strings.Contains(pattern, "(?<="):
		return "Go regexp does not support positive lookbehind"
	case strings.Contains(pattern, "(?<!"):
		return "Go regexp does not support negative lookbehind"
	case strings.Contains(pattern, "(?="):
		return "Go regexp does not support positive lookahead"
	case strings.Contains(pattern, "(?!"):
		return "Go regexp does not support negative lookahead"
	case strings.Contains(pattern, "(?#"):
		return "Go regexp does not support inline comments"
	case strings.Contains(pattern, "(?P<"):
		return ""
	case strings.Contains(pattern, "(?<"):
		return "Go regexp does not support this named/lookaround syntax"
	default:
		return ""
	}
}

func firstString(item map[string]any, keys ...string) string {
	for _, key := range keys {
		if value, ok := item[key].(string); ok {
			return value
		}
	}
	return ""
}

func FormatIssues(issues []RegexIssue) string {
	if len(issues) == 0 {
		return ""
	}
	parts := make([]string, 0, len(issues))
	for _, issue := range issues {
		parts = append(parts, fmt.Sprintf("%v %s: %s", issue.ID, issue.Name, issue.Reason))
	}
	return strings.Join(parts, "\n")
}
