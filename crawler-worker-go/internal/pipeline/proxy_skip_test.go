package pipeline

import (
	"testing"

	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/model"
)

func TestApplyEffectiveProxyUsesRuntimeConfig(t *testing.T) {
	request := map[string]any{}
	applyEffectiveProxy(request, backend.RuntimeConfig{
		ProxySource: "TASK",
		Proxy: &backend.ProxyConfig{
			ID: 2, Name: "p", Type: "HTTP",
			Server: "http://user:pass@proxy.example.com:10808", Summary: "HTTP proxy.example.com:10808",
		},
	})

	if request["_http_proxy"] != "http://user:pass@proxy.example.com:10808" {
		t.Fatalf("_http_proxy 未按 runtime-config 注入: %v", request["_http_proxy"])
	}
	if request["_uaa_proxy"] != "http://user:pass@proxy.example.com:10808" {
		t.Fatalf("_uaa_proxy 未按 runtime-config 注入: %v", request["_uaa_proxy"])
	}
	if request["_effective_proxy_source"] != "TASK" {
		t.Fatalf("来源应为 TASK: %v", request["_effective_proxy_source"])
	}
	if _, direct := request["_proxy_direct"]; direct {
		t.Fatal("有代理时不应标记直连")
	}
}

func TestApplyEffectiveProxyDirectClearsStaleProxy(t *testing.T) {
	request := map[string]any{
		"_http_proxy": "http://stale:10808",
		"_uaa_proxy":  "http://stale:10808",
	}
	applyEffectiveProxy(request, backend.RuntimeConfig{ProxySource: "DIRECT"})

	if _, ok := request["_http_proxy"]; ok {
		t.Fatal("直连时必须删除 _http_proxy，否则会继续走旧代理")
	}
	if _, ok := request["_uaa_proxy"]; ok {
		t.Fatal("直连时必须删除 _uaa_proxy")
	}
	if request["_proxy_direct"] != true {
		t.Fatal("直连应标记 _proxy_direct")
	}
	if request["_effective_proxy_source"] != "DIRECT" {
		t.Fatalf("来源应为 DIRECT: %v", request["_effective_proxy_source"])
	}
}

func TestSkipStateClearedBetweenRefs(t *testing.T) {
	request := map[string]any{}
	state := skipStateOf(request)
	state.Set(map[string]bool{"no:1": true, "no:2": true, "no:3": true})

	if !stateClearedHelper(request) {
		// 先确认 keys 生效：hash 命中才算重复，这里用 title 键验证
		t.Fatal("准备阶段 keys 应为非空")
	}

	// 第二本书：进入 processDetailItem 时会先 Clear，之后不得残留上一本的 keys。
	state.Clear()
	if keys := state.Keys(); len(keys) != 0 {
		t.Fatalf("跳章键必须在处理下一本前清空，实际残留 %d 个", len(keys))
	}
	if skippedChapter(request, "第1章 因果", 1, "hash-a") {
		t.Fatal("上一本残留的章号键不应继续过滤新书的章节")
	}
}

func stateClearedHelper(request map[string]any) bool {
	return len(skipStateOf(request).Keys()) > 0
}

func TestSkippedChapterIgnoresChapterNumberOnly(t *testing.T) {
	request := map[string]any{}
	// 跨站查重只拿到章号（例如 UAA 免费 1–5 章），没有 hash、标题也只是通用章号。
	skipStateOf(request).Set(map[string]bool{"no:1": true, "no:2": true, "no:3": true, "no:4": true, "no:5": true})

	if skippedChapter(request, "第1章", 1, "") {
		t.Fatal("只有章号命中时不应跳过（会把 Pixiv 前 1–5 章整段丢掉）")
	}
	if skippedChapter(request, "第3章 因果", 3, "") {
		t.Fatal("章号命中但标题/hash 都没命中时不应跳过")
	}
}

func TestSkippedChapterMatchesHashAndMeaningfulTitle(t *testing.T) {
	request := map[string]any{}
	skipStateOf(request).Set(map[string]bool{
		"hash:abc123": true,
		"title:因果与交易": true,
		"no:6":        true,
	})

	if !skippedChapter(request, "随便什么标题", 99, "abc123") {
		t.Fatal("content_hash 命中时必须跳过")
	}
	if !skippedChapter(request, "第6章：因果与交易", 6, "") {
		t.Fatal("归一化标题命中时必须跳过")
	}
}

func TestChapterTitleKeyDropsBareChapterNumbers(t *testing.T) {
	if key := chapterTitleKey("第01章"); key != "" {
		t.Fatalf("纯章号标题不应生成匹配键: %q", key)
	}
	if key := chapterTitleKey("第12章 因果与交易"); key != "因果与交易" {
		t.Fatalf("标题键应去掉章号前缀，实际 %q", key)
	}
	if chapterTitleKey("第01章:因果与交易") != chapterTitleKey("第1章 因果与交易") {
		t.Fatal("去前导零/标点后，同一章应生成相同键")
	}
}

func TestChapterNoFromTitleSupportsChineseNumbers(t *testing.T) {
	cases := map[string]int{
		"第12章 因果": 12,
		"第十二章 因果": 12,
		"第 3 话":   0,
	}
	for title, want := range cases {
		if got := chapterNoFromTitle(title); got != want {
			t.Fatalf("chapterNoFromTitle(%q)=%d, want %d", title, got, want)
		}
	}
	if got := parseChineseNumber("一百零三"); got != 103 {
		t.Fatalf("中文数字解析错误: %d", got)
	}
}

func TestChapterSkipAllowedForCompleteSeries(t *testing.T) {
	complete := model.Article{Metadata: map[string]any{"seriesChapterCount": 5}}
	if chapterSkipAllowed(complete) {
		t.Fatal("系列目录完整时不应再按章过滤")
	}
	incomplete := model.Article{Metadata: map[string]any{"seriesChapterCount": 5, "tocIncomplete": true}}
	if !chapterSkipAllowed(incomplete) {
		t.Fatal("目录不完整时仍然要按章过滤")
	}
	single := model.Article{Metadata: map[string]any{}}
	if !chapterSkipAllowed(single) {
		t.Fatal("单帖应保留按章过滤")
	}
}
