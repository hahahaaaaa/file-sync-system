package sis001

import (
	"context"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 「后端通用 toc 规则」和「SIS001 pattern 规则」是两套口径：
// toc 是站点无关的目录行识别，pattern 是 SIS001 自己的解析口径。
// 两个方向的一致性都要固定住：
//  1. toc 规则不能把正文长句（`第二节课是语文,老师让我们…`）匹配成章节边界；
//  2. `0671 兽行人` 这类合辑目录行即使成为边界，也必须被后处理按「连续空章」并掉，
//     不能变成几百个空章节，也不能用目录条目当章标题。
func TestTocRulesAndSis001PatternsStayConsistent(t *testing.T) {
	adapter := New()
	tocRules := []map[string]any{
		{"id": -22, "enable": true, "name": "书名 序号", "rule": `^.{1,20}[\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]{1,8}[ 　	]{0,4}$`},
		{"id": -8, "enable": true, "name": "数字 分隔符 标题名称", "rule": `^[ 　\t]{0,4}\d{1,5}[:：,.， 、_—\-].{1,30}$`},
		{"id": -24, "enable": true, "name": "字数分割 分节阅读", "rule": `(?<=[ 　\t]{0,4})(?:.{0,15}分[页节章段]阅读[-_ ]|第\s{0,4}[\d零一二两三四五六七八九十百千万]{1,6}\s{0,4}[页节]).{0,30}$`},
		{"id": -2, "enable": true, "name": "目录", "rule": `^[ 　\t]{0,4}(?:序章|楔子|正文(?!完|结)|终章|后记|尾声|番外|第\s{0,4}[\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+?\s{0,4}(?:章|节(?!课)|卷)).{0,30}$`},
		{"id": -30, "enable": true, "name": "自定义标题", "rule": `^自定义标题。$`},
	}
	request := map[string]any{
		"_rule_loader": func(_ context.Context, ruleType string) ([]map[string]any, error) {
			if ruleType == "toc" {
				return tocRules, nil
			}
			return nil, nil
		},
	}
	if err := adapter.RefreshRules(context.Background(), request); err != nil {
		t.Fatalf("refresh rules: %v", err)
	}
	if len(adapter.tocRules) == 0 {
		t.Fatalf("toc 规则未加载")
	}

	// 1) 正文长句：toc 规则命中也不能当章节边界
	prose := "第二节课是语文,老师让我们朗读课文,我就跟他低着头说悄悄话"
	if adapter.IsChapterBoundary(prose) {
		t.Errorf("正文长句不应被宽松边界命中: %q", prose)
	}
	// 后端 toc 允许的短句（`自定义标题。`）仍然生效
	if !adapter.IsChapterBoundary("自定义标题。") {
		t.Errorf("后端 toc 规则应能把短标题行定成章节边界")
	}

	// 2) 合辑目录行：即使被判成边界，也要在后处理里并成一段正文，不产出空章节
	var builder strings.Builder
	for _, entry := range []string{"0671 兽行人", "0670 美人之用", "0669 牝妖传", "0668 黑钻石"} {
		builder.WriteString(entry + "\n\n")
	}
	body := strings.Repeat("合辑正文内容,用来避免触发内容过短的兜底判定。", 40)
	builder.WriteString(body)
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "1", SourceURL: "https://sis001.com/forum/thread-1-1-1.html"}
	chapters, _ := adapter.BuildChaptersFromContent(ref, "合辑", "多人", builder.String())
	if len(chapters) != 1 {
		t.Fatalf("目录行应并成 1 章，实际 %d：%v", len(chapters), chapterTitlesOf(chapters))
	}
	if strings.HasPrefix(chapters[0].Title, "067") {
		t.Errorf("目录条目不能当章标题: %q", chapters[0].Title)
	}
	// 首章开头的整段目录会被 R3（stripTocLead）去掉，正文必须还在
	if strings.TrimSpace(chapters[0].ContentText) == "" {
		t.Errorf("并掉目录后正文不能为空")
	}
}
