package pipeline

import (
	"context"
	"fmt"
	"strings"
	"testing"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/adapter"
	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/checkpoint"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/model"
)

// savingBackend 记录 pipeline 写库的章节、日志与收尾调用。
// 记录字段只在单 goroutine 测试里使用，避免与 fakeBackend 的并发用例互相干扰。
type savingBackend struct {
	fakeBackend
	chapterSaves []string
	articleSaves int
	finalized    []string
	logs         []string
}

func (b *savingBackend) SaveArticle(_ context.Context, _ model.Article) error {
	b.articleSaves++
	return nil
}

func (b *savingBackend) SaveArticleChapter(_ context.Context, _ model.Article, chapter model.Chapter) (bool, error) {
	b.chapterSaves = append(b.chapterSaves, chapter.SourceID)
	return true, nil
}

func (b *savingBackend) FinalizeArticle(_ context.Context, _, sourceID string, _ bool) error {
	b.finalized = append(b.finalized, sourceID)
	return nil
}

func (b *savingBackend) Logs(_ context.Context, _ string, entries []map[string]string) error {
	for _, entry := range entries {
		b.logs = append(b.logs, entry["message"])
	}
	return nil
}

// hookProbeAdapter 记录 ParseDetail 拿到的回调，并走一遍真实适配器的「抓一章存一章」调用序列；
// 返回不含章节的文章头（pixiv 逐章落库后的返回形态）。
type hookProbeAdapter struct {
	fakePlainAdapter
	onParse      func(request map[string]any)
	chapterCount int
	// savedLogCount 返回当前已写出的任务日志条数；用来断言「落库一章、日志立刻写出」。
	savedLogCount func() int
}

// UseDirectHTTP 声明走 HTTP 直连：真实的 pixiv 适配器实现了 adapter.DirectHTTPAdapter，
// 这里不声明的话 RunCrawlTask 会判定需要浏览器，去连 CloakBrowser Manager（单测环境不可达）。
func (a *hookProbeAdapter) UseDirectHTTP(map[string]any) bool {
	return true
}

// FetchHTTP 在这个用例里不应被调用（列表与详情都由下面的替身方法直接返回数据）。
func (a *hookProbeAdapter) FetchHTTP(context.Context, string, map[string]any) (string, error) {
	return "", nil
}

func (a *hookProbeAdapter) BuildListURLs(map[string]any) ([]string, error) {
	return []string{"https://example.test/list"}, nil
}

func (a *hookProbeAdapter) DiscoverDetails(context.Context, playwright.Page, string, map[string]any) ([]model.DetailRef, error) {
	return []model.DetailRef{{SiteCode: "fake", SourceID: "book-1", Title: "书"}}, nil
}

func (a *hookProbeAdapter) ParseDetail(_ context.Context, _ playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	if a.onParse != nil {
		a.onParse(request)
	}
	save, ok := request["_save_chapter"].(func(model.Article, model.Chapter) error)
	if !ok {
		return nil, nil
	}
	header := model.Article{SiteCode: ref.SiteCode, SourceID: ref.SourceID, Title: ref.Title}
	for index := 0; index < a.chapterCount; index++ {
		chapter := model.Chapter{
			SourceID:    "chapter-" + itoa(index+1),
			ChapterNo:   index + 1,
			Title:       "第" + itoa(index+1) + "章",
			ContentText: "正文",
		}
		if err := save(header, chapter); err != nil {
			return nil, err
		}
		// 抓一章、落库一章、写一行日志：save 返回时这一章的入库日志必须已经写出，
		// 不能等整本 ParseDetail 结束才补。
		if a.savedLogCount != nil && a.savedLogCount() != index+1 {
			return nil, fmt.Errorf("第 %d 章落库后应已写出 %d 条入库日志，实际 %d 条",
				index+1, index+1, a.savedLogCount())
		}
	}
	return []model.Article{header}, nil
}

func itoa(value int) string {
	if value == 0 {
		return "0"
	}
	digits := ""
	for value > 0 {
		digits = string(rune('0'+value%10)) + digits
		value /= 10
	}
	return digits
}

func newEmptyCheckpoint(t *testing.T, siteCode, sourceID string) *checkpoint.TaskCheckpoint {
	t.Helper()
	cp := checkpoint.New(config.Config{CheckpointPrefix: "crawler:task"}, "1", newFakeCheckpointStore())
	if err := cp.SaveRefs(context.Background(), []model.DetailRef{{SiteCode: siteCode, SourceID: sourceID}}, true); err != nil {
		t.Fatalf("checkpoint 保存引用失败: %v", err)
	}
	return cp
}

// 端到端（无浏览器）：pixiv 这类适配器在 ParseDetail 里抓一章、存一章，pipeline 不应再整本重复保存；
// 每章落库时立刻写一条入库日志（实时，不等整本抓完），整本写完后跑一次 finalize。
func TestRunCrawlTaskSavesPixivStyleChaptersIncrementally(t *testing.T) {
	ctx := context.Background()
	sink := &savingBackend{fakeBackend: fakeBackend{task: backend.TaskState{Status: "RUNNING"}, ok: true}}
	runner := NewRunner(config.Config{RequestDelay: 0, CloakManagerURL: config.DefaultCloakManagerURL}, sink, &fakeQueue{}, newFakeCheckpointStore())
	probe := &hookProbeAdapter{chapterCount: 3, savedLogCount: func() int { return len(sink.logs) }}

	// minChapterWords=0：本用例验证的是「逐章落库」链路，正文只有 2 个字，不能被短章过滤拦掉
	if err := runner.RunCrawlTask(ctx, "1", probe, map[string]any{
		"options": map[string]any{"minChapterWords": 0},
	}); err != nil {
		t.Fatalf("RunCrawlTask() error = %v", err)
	}
	if len(sink.chapterSaves) != 3 {
		t.Fatalf("三章都应落库，实际 %v", sink.chapterSaves)
	}
	if sink.articleSaves != 0 {
		t.Fatalf("逐章落库后不应再整本保存，实际 articleSaves=%d", sink.articleSaves)
	}
	if len(sink.finalized) != 1 || sink.finalized[0] != "book-1" {
		t.Fatalf("整本写完后必须跑一次 finalize，实际 %v", sink.finalized)
	}
	if len(sink.logs) != 3 || !strings.Contains(sink.logs[0], "抓取并入库第 1 章") {
		t.Fatalf("每章应补一条入库日志，实际 %#v", sink.logs)
	}
}

// 整本返回型适配器（sis001 等）：pipeline 逐章保存，每章一行日志，最后 finalize。
func TestProcessDetailItemSavesWholeBookChapterByChapter(t *testing.T) {
	ctx := context.Background()
	sink := &savingBackend{fakeBackend: fakeBackend{task: backend.TaskState{Status: "RUNNING"}, ok: true}}
	runner := NewRunner(config.Config{}, sink, &fakeQueue{}, newFakeCheckpointStore())
	ref := model.DetailRef{SiteCode: "fake", SourceID: "book-1", Title: "书"}
	request := map[string]any{"options": map[string]any{"minChapterWords": 2}}
	siteAdapter := &wholeBookAdapter{chapterIDs: []string{"c1", "c2", "c3"}}

	if err := runner.processDetailItem(ctx, newEmptyCheckpoint(t, "fake", "book-1"), nil, "1", siteAdapter, request, nil, detailItem{ref: ref}, 1, nil); err != nil {
		t.Fatalf("processDetailItem() error = %v", err)
	}
	if strings.Join(sink.chapterSaves, ",") != "c1,c2,c3" {
		t.Fatalf("应按序逐章保存，实际 %v", sink.chapterSaves)
	}
	if len(sink.logs) != 3 {
		t.Fatalf("每章应有一条入库日志，实际 %#v", sink.logs)
	}
	if len(sink.finalized) != 1 {
		t.Fatalf("整本写完后应跑一次 finalize，实际 %v", sink.finalized)
	}
}

func TestWholeBookShortChaptersDoNotBypassFilter(t *testing.T) {
	sink := &savingBackend{fakeBackend: fakeBackend{task: backend.TaskState{Status: "RUNNING"}, ok: true}}
	runner := NewRunner(config.Config{}, sink, &fakeQueue{}, newFakeCheckpointStore())
	ref := model.DetailRef{SiteCode:"fake", SourceID:"book-1", Title:"书"}
	err := runner.processDetailItem(context.Background(), newEmptyCheckpoint(t, "fake", "book-1"), nil, "1",
		&wholeBookAdapter{chapterIDs:[]string{"short"}}, map[string]any{}, nil, detailItem{ref:ref}, 1, nil)
	if err != nil || len(sink.chapterSaves) != 0 || sink.articleSaves != 0 || len(sink.logs)!=1 || !strings.Contains(sink.logs[0],"2 字 < 400 字") {
		t.Fatalf("err=%v chapters=%v logs=%v",err,sink.chapterSaves,sink.logs)
	}
}

// wholeBookAdapter 模拟 sis001 等：一次返回整本，落库全部交给 pipeline。
type wholeBookAdapter struct {
	fakePlainAdapter
	chapterIDs []string
}

func (a *wholeBookAdapter) ParseDetail(_ context.Context, _ playwright.Page, ref model.DetailRef, _ map[string]any) ([]model.Article, error) {
	article := model.Article{SiteCode: ref.SiteCode, SourceID: ref.SourceID, Title: ref.Title}
	for index, id := range a.chapterIDs {
		article.Chapters = append(article.Chapters, model.Chapter{
			SourceID: id, ChapterNo: index + 1, Title: "第" + id + "章", ContentText: "正文",
		})
	}
	return []model.Article{article}, nil
}

func TestChapterSaveProgressMarksOnlySavedChapters(t *testing.T) {
	progress := newChapterSaveProgress()
	progress.mark(model.Chapter{SourceID: "101"})
	progress.mark(model.Chapter{ContentHash: "h1"})
	progress.mark(model.Chapter{ChapterNo: 7})
	sources := progress.sources()
	if !sources["id:101"] || !sources["hash:h1"] || !sources["no:7"] || len(sources) != 3 {
		t.Fatalf("章节标识不应相邻覆盖，实际 %#v", sources)
	}
	progress.reset()
	if progress.count() != 0 {
		t.Fatal("reset 后不应残留上一本书的章节")
	}
}

var _ adapter.SiteAdapter = (*hookProbeAdapter)(nil)
var _ adapter.DirectHTTPAdapter = (*hookProbeAdapter)(nil)

func TestShortChaptersAreProcessedButNotSaved(t *testing.T) {
	p := newChapterSaveProgress()
	ch := model.Chapter{SourceID: "a"}
	p.markShort(ch)
	p.markShort(ch)
	if p.count() != 0 || !p.onlyShort() || !p.sources()[chapterKeyOf(ch)] {
		t.Fatal("short chapter should be skipped once")
	}
	p.mark(model.Chapter{SourceID: "b"})
	if p.count() != 1 || p.onlyShort() {
		t.Fatal("only the saved chapter should count")
	}
	p.mark(ch)
	if p.count() != 2 {
		t.Fatal("retry with full content was not counted")
	}
}
