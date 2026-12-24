package text

import "testing"

// pixiv 正文是 HTML：字数必须按清洗后的纯文本算，标签/实体不能计入。
func TestHTMLToText(t *testing.T) {
	cases := []struct {
		name string
		in   string
		want string
	}{
		{"br 转段落", "第一行<br>第二行", "第一行\n第二行"},
		{"自闭合 br", "第一行<br/>第二行", "第一行\n第二行"},
		{"p 段落", "<p>甲</p><p>乙</p>", "甲\n\n乙"},
		{"去标签留文字", "<details><summary>世界信息</summary>内容</details>", "世界信息\n\n内容"},
		{"实体还原", "a&nbsp;b &amp; c &quot;d&quot;", "a b & c \"d\""},
		{"空白输入", "   ", ""},
	}
	for _, tc := range cases {
		if got := HTMLToText(tc.in); got != tc.want {
			t.Fatalf("%s: HTMLToText(%q) = %q, want %q", tc.name, tc.in, got, tc.want)
		}
	}
}

// 清洗后字数必须明显小于「原文按字符数」的统计（标签不再计入）。
func TestHTMLWordCountIgnoresTags(t *testing.T) {
	html := "<p>第一段正文内容</p><p>第二段&nbsp;正文内容</p>"
	rawCount := WordCount(html)
	cleanCount := WordCount(HTMLToText(html))
	if cleanCount != 14 {
		t.Fatalf("清洗后字数应为 14，实际 %d（原文 %q）", cleanCount, HTMLToText(html))
	}
	if cleanCount >= rawCount {
		t.Fatalf("清洗后字数(%d) 应小于原文统计(%d)", cleanCount, rawCount)
	}
}
