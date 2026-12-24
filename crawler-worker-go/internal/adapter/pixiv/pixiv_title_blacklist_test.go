package pixiv

import (
	"testing"
)

// 书名黑名单：命中就整本不抓（「五等分的雨姐」这类站内被大量套用、sourceId 各不相同的引流系列）。
func TestAcceptTitleMatchesBlacklist(t *testing.T) {
	filter := Filter{SkipTitles: []string{"五等分的雨姐"}}
	cases := []struct {
		title string
		want  bool
	}{
		{"五等分的雨姐", false},
		{"五等分的 雨姐", false},
		{"五等分的雨姐 1", false},
		{"【五等分的雨姐】完整版", false},
		{"五等分的雨姐2", false},
		{"五等分的新娘", true},
		{"雨姐的故事", true},
		{"", true},
	}
	for _, c := range cases {
		ok, banned := filter.AcceptTitle(c.title)
		if ok != c.want {
			t.Fatalf("AcceptTitle(%q) = %v (banned=%q), want %v", c.title, ok, banned, c.want)
		}
	}
}

func TestAcceptTitleDisabledByDefault(t *testing.T) {
	filter := Filter{}
	if ok, _ := filter.AcceptTitle("五等分的雨姐"); !ok {
		t.Fatal("没有配置书名黑名单时不应过滤任何作品")
	}
}

// 站点参数 skipTitles 生效；任务 options.skipTitles 可覆盖。
func TestFilterFromOptionsReadsSkipTitles(t *testing.T) {
	filter := filterFromOptions(map[string]any{
		"_site_options": map[string]any{"skipTitles": "五等分的雨姐, 另一个引流书名"},
	})
	if len(filter.SkipTitles) != 2 {
		t.Fatalf("站点参数里的书名黑名单未生效: %#v", filter.SkipTitles)
	}
	if ok, _ := filter.AcceptTitle("五等分的雨姐"); ok {
		t.Fatal("站点参数里的书名黑名单应拦住该作品")
	}

	taskOverride := filterFromOptions(map[string]any{
		"_site_options": map[string]any{"skipTitles": "五等分的雨姐"},
		"options":       map[string]any{"skipTitles": []any{"临时书名"}},
	})
	if len(taskOverride.SkipTitles) != 1 || taskOverride.SkipTitles[0] != "临时书名" {
		t.Fatalf("任务参数应覆盖站点参数: %#v", taskOverride.SkipTitles)
	}
}

// 列表层：命中书名黑名单的作品直接丢弃，并统计为 title:<书名>，不进详情队列。
func TestBuildRefsDropsBlacklistedTitles(t *testing.T) {
	refs, stats := New().buildRefs([]novelItem{
		{ID: "1", Title: "五等分的雨姐", SeriesID: "series-1", Language: "zh-cn", XRestrict: 2},
		{ID: "2", Title: "正经书名", SeriesID: "series-2", Language: "zh-cn", XRestrict: 2},
	}, map[string]any{
		"_site_options": map[string]any{
			"skipTitles":             "五等分的雨姐",
			"requireZhCn":            false,
			"requireR18":             false,
		},
	})
	if len(refs) != 1 || refs[0].SourceID != "2" {
		t.Fatalf("黑名单作品不应进入详情队列，实际 %#v", refs)
	}
	if stats["title:五等分的雨姐"] != 1 {
		t.Fatalf("应统计该黑名单命中次数，实际 %#v", stats)
	}
}
