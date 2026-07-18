package rules

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestScanRuleFileReportsUnsupportedGoRegexSyntax(t *testing.T) {
	path := filepath.Join(t.TempDir(), "rules.json")
	raw := `[
		{"id": 1, "name": "lookbehind", "pattern": "(?<=abc)def"},
		{"id": 2, "name": "inline-comment", "rule": "(?<#{3,6}).{1,40}?(?#)"},
		{"id": 3, "name": "lookahead", "rule": "abc(?=def)"},
		{"id": 4, "name": "valid", "rule": "^第[0-9]+章$"}
	]`
	if err := os.WriteFile(path, []byte(raw), 0o600); err != nil {
		t.Fatalf("write temp rules: %v", err)
	}
	issues, err := ScanRuleFile(path)
	if err != nil {
		t.Fatalf("scan rules: %v", err)
	}
	if len(issues) != 3 {
		t.Fatalf("unexpected issues: %#v", issues)
	}
	formatted := FormatIssues(issues)
	if !strings.Contains(formatted, "positive lookbehind") || !strings.Contains(formatted, "inline comments") || !strings.Contains(formatted, "positive lookahead") {
		t.Fatalf("unexpected formatted issues: %s", formatted)
	}
}
