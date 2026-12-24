package sis001

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

// 后端规则种子（backend/src/main/resources/crawler-rules/exportPatternRule.json）必须与
// 代码里的内置默认值一一对应：key 集合相同、正则逐字相同。
// 这样「后端规则库」才是唯一的调参入口，也不会因为改代码忘了同步种子而漂移。
func TestBackendPatternSeedMatchesDefaults(t *testing.T) {
	path := filepath.Join("..", "..", "..", "..", "backend", "src", "main", "resources", "crawler-rules", "exportPatternRule.json")
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Skipf("规则种子文件缺失（跳过）: %v", err)
	}
	var items []struct {
		Key     string `json:"key"`
		Pattern string `json:"pattern"`
		Enable  *bool  `json:"enable"`
		Name    string `json:"name"`
		Group   string `json:"group"`
	}
	if err := json.Unmarshal(raw, &items); err != nil {
		t.Fatalf("解析规则种子失败: %v", err)
	}
	seed := make(map[string]string, len(items))
	for _, item := range items {
		if item.Key == "" || item.Pattern == "" {
			t.Errorf("规则种子存在空 key/pattern: %+v", item)
			continue
		}
		if item.Enable != nil && !*item.Enable {
			t.Errorf("规则 %s 的种子应为 enable=true", item.Key)
		}
		if item.Name == "" || item.Name == item.Key {
			t.Errorf("规则 %s 缺少中文名", item.Key)
		}
		if item.Group == "" {
			t.Errorf("规则 %s 缺少分组", item.Key)
		}
		if _, exists := seed[item.Key]; exists {
			t.Errorf("规则种子重复 key: %s", item.Key)
		}
		seed[item.Key] = item.Pattern
	}
	for key, pattern := range defaultPatterns {
		seedPattern, ok := seed[key]
		if !ok {
			t.Errorf("后端规则种子缺少 %s（代码默认值 %q）", key, pattern.String())
			continue
		}
		if seedPattern != pattern.String() {
			t.Errorf("规则 %s 种子与代码默认值不一致:\n  种子: %s\n  代码: %s", key, seedPattern, pattern.String())
		}
	}
	for key := range seed {
		if _, ok := defaultPatterns[key]; !ok {
			t.Errorf("后端规则种子有代码未使用的 key: %s", key)
		}
	}
}
