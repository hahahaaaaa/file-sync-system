package pixiv

import "testing"

func TestAcceptIntroMatchesCaseInsensitiveAndStripsHTML(t *testing.T) {
	filter := Filter{SkipPurchaseIntro: true}

	ok, reason, keyword := filter.AcceptIntro("<p>后续请到 <b>FANBOX</b> 阅读完整版</p>")
	if ok {
		t.Fatal("命中付费引流关键词时应拒绝")
	}
	if reason != "purchase_intro" {
		t.Fatalf("reason 应为 purchase_intro: %s", reason)
	}
	if keyword == "" {
		t.Fatal("应返回命中的关键词")
	}
}

func TestAcceptIntroAllowsEmptyOrCleanIntro(t *testing.T) {
	filter := Filter{SkipPurchaseIntro: true}
	for _, intro := range []string{"", "   ", "<p></p>", "这是一个普通的作品简介，没有任何引流信息。"} {
		if ok, reason, _ := filter.AcceptIntro(intro); !ok {
			t.Fatalf("简介 %q 不应被判为付费引流: %s", intro, reason)
		}
	}
}

func TestAcceptIntroRespectsSwitchAndCustomKeywords(t *testing.T) {
	disabled := Filter{SkipPurchaseIntro: false}
	if ok, _, _ := disabled.AcceptIntro("购买完整版"); !ok {
		t.Fatal("开关关闭时不应过滤")
	}

	custom := Filter{SkipPurchaseIntro: true, PurchaseKeywords: []string{"加群"}}
	if ok, _, _ := custom.AcceptIntro("购买完整版"); !ok {
		t.Fatal("自定义关键词应覆盖默认列表")
	}
	if ok, _, keyword := custom.AcceptIntro("想看后续请加群"); ok || keyword != "加群" {
		t.Fatalf("自定义关键词应命中: ok=%v keyword=%q", ok, keyword)
	}
}

func TestFilterFromOptionsDefaultsPurchaseFilterOn(t *testing.T) {
	filter := filterFromOptions(map[string]any{})
	if !filter.SkipPurchaseIntro {
		t.Fatal("付费引流过滤应默认开启")
	}

	filter = filterFromOptions(map[string]any{
		"_site_options": map[string]any{"skipPurchaseIntro": false, "purchaseKeywords": []any{"加群", "众筹"}},
	})
	if filter.SkipPurchaseIntro {
		t.Fatal("站点参数关闭后不应过滤")
	}
	if len(filter.PurchaseKeywords) != 2 || filter.PurchaseKeywords[1] != "众筹" {
		t.Fatalf("站点参数里的关键词未生效: %#v", filter.PurchaseKeywords)
	}

	filter = filterFromOptions(map[string]any{
		"_site_options": map[string]any{"purchaseKeywords": "加群,众筹"},
	})
	if len(filter.PurchaseKeywords) != 2 {
		t.Fatalf("逗号分隔的关键词应被拆分: %#v", filter.PurchaseKeywords)
	}
}
