package rules

import "testing"

func TestStagedLiteralAndImageProtection(t *testing.T) {
	rules := ParseReplaceRules([]map[string]any{
		{"isEnabled": true, "isRegex": false, "effectiveStage": "LITERAL", "pattern": "UAA.com", "replacement": "$1"},
		{"isEnabled": true, "isRegex": true, "effectiveStage": "SPECIFIC", "pattern": "插图"},
	})
	if got := ApplyReplaceRules("UAA.com\n[插图]\n【插图】\nUAAxcom", rules); got != "$1\n[插图]\n【插图】\nUAAxcom" {
		t.Fatal(got)
	}
}
