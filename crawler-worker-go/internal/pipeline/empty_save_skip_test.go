package pipeline

import (
	"context"
	"errors"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 回归：2026-12-02——「无新增章节，但文章最近更新时间还是被刷新了」。
//
// 链路：整本解析返回 0 章（全部被额度/478/已存在跳过）→ pipeline 仍调 SaveArticle
// → 后端 saveArticleFields 无条件写 last_crawled_at=now() → 小说库按 last_crawled_at
// 倒序，这本书被顶到最前，看起来像刚更新。
//
// 本次只改 worker 侧：0 章且文章已存在时不再发 SaveArticle。
// 以下用例锁定这条策略的边界（已存在跳过、新书必存、查询失败保守保存）。

func articleRef() model.Article {
	return model.Article{SiteCode: "uaa", SourceID: "book-1", Title: "书"}
}

// 已存在的书 + 0 章 → 不发 SaveArticle。
func TestEmptyArticleSaveSkippedWhenArticleExists(t *testing.T) {
	b := &fakeBackend{articleExists: true}
	r := &Runner{backend: b}

	if !r.articleAlreadyExists(context.Background(), articleRef()) {
		t.Fatal("articleAlreadyExists 应为 true")
	}
	// 直接验证决策函数：已存在时跳过保存。
	if !r.shouldSkipEmptyArticleSave(context.Background(), articleRef(), 0, 0) {
		t.Fatal("0 章 + 已存在 时应跳过保存")
	}
	if b.saveArticleHits != 0 {
		t.Fatalf("不应调用 SaveArticle，实际 %d 次", b.saveArticleHits)
	}
}

// 新书 + 0 章 → 必须保存（目录/元信息要入库）。
func TestEmptyArticleSaveKeptForNewArticle(t *testing.T) {
	b := &fakeBackend{articleExists: false}
	r := &Runner{backend: b}

	if r.articleAlreadyExists(context.Background(), articleRef()) {
		t.Fatal("新书的 articleAlreadyExists 应为 false")
	}
	if r.shouldSkipEmptyArticleSave(context.Background(), articleRef(), 0, 0) {
		t.Fatal("新书即使 0 章也不能跳过保存")
	}
}

// 有任何章节入库 → 正常保存（不在本策略范围内）。
func TestArticleSaveKeptWhenChaptersSaved(t *testing.T) {
	b := &fakeBackend{articleExists: true}
	r := &Runner{backend: b}

	if r.shouldSkipEmptyArticleSave(context.Background(), articleRef(), 3, 0) {
		t.Fatal("本次有章节入库时不能跳过保存")
	}
	// 适配器已按章落库（adapterSaved>0）时也不算空跑。
	if r.shouldSkipEmptyArticleSave(context.Background(), articleRef(), 0, 2) {
		t.Fatal("适配器已落库章节时不能跳过保存")
	}
}

// 查询失败要保守：宁可多发一次保存，也不能把新书漏掉。
func TestArticleExistsLookupFailureIsConservative(t *testing.T) {
	b := &fakeBackend{summaryErr: errors.New("network down")}
	r := &Runner{backend: b}

	if r.articleAlreadyExists(context.Background(), articleRef()) {
		t.Fatal("查询失败时应返回 false（保守）")
	}
	if r.shouldSkipEmptyArticleSave(context.Background(), articleRef(), 0, 0) {
		t.Fatal("查询失败时不应跳过保存")
	}
}

// 没有 sourceId / siteCode 时无法判断存在性 → 不跳过。
func TestArticleExistsRequiresKeys(t *testing.T) {
	b := &fakeBackend{articleExists: true}
	r := &Runner{backend: b}

	if r.articleAlreadyExists(context.Background(), model.Article{SiteCode: "uaa"}) {
		t.Fatal("缺 sourceId 时不应判定为已存在")
	}
	if r.articleAlreadyExists(context.Background(), model.Article{SourceID: "book-1"}) {
		t.Fatal("缺 siteCode 时不应判定为已存在")
	}
}
