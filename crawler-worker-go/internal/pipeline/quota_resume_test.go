package pipeline

import (
	"context"
	"errors"
	"testing"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/checkpoint"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/model"
)

type quotaResumeAdapter struct {
	fakePlainAdapter
	exhausted bool
}

func (quotaResumeAdapter) Metadata() model.Metadata { return model.Metadata{Code: "uaa"} }

func (a quotaResumeAdapter) ParseDetail(_ context.Context, _ playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	if a.exhausted {
		request["_uaa_member_quota_pause"] = "有 86 个会员章因会员账户今日额度用尽未采到"
	}
	return []model.Article{{SiteCode: "uaa", SourceID: ref.SourceID, Title: "测试书"}}, nil
}

func TestQuotaPauseReopensOnlyIncompleteBook(t *testing.T) {
	for _, legacy := range []bool{false, true} {
		t.Run(map[bool]string{true: "legacy", false: "current"}[legacy], func(t *testing.T) {
			ctx := context.Background()
			cfg := config.Config{CheckpointPrefix: "test"}
			store := newFakeCheckpointStore()
			b := &fakeBackend{task: backend.TaskState{Status: "RUNNING"}, ok: true}
			r := NewRunner(cfg, b, &fakeQueue{}, store)
			cp := checkpoint.New(cfg, "39", store)
			refs := []model.DetailRef{{SiteCode: "uaa", SourceID: "first"}, {SiteCode: "uaa", SourceID: "11302910"}, {SiteCode: "uaa", SourceID: "next"}}
			must := func(err error) {
				t.Helper()
				if err != nil {
					t.Fatal(err)
				}
			}
			must(cp.SaveRefs(ctx, refs, true))
			must(cp.MarkSuccess(ctx, 0, refs[0], 1))
			run := func(exhausted bool) error {
				return r.processDetailItem(ctx, cp, nil, "39", quotaResumeAdapter{exhausted: exhausted},
					map[string]any{}, nil, detailItem{index: 1, ref: refs[1]}, len(refs), nil)
			}
			if legacy {
				must(cp.MarkRunning(ctx, 1, refs[1]))
				must(cp.MarkSuccess(ctx, 1, refs[1], 1))
				must(cp.SaveProgress(ctx, "saving", 50, "已保存 2/3", nil, nil, nil, ""))
			} else if err := run(true); !errors.Is(err, errTaskPaused) {
				t.Fatalf("expected quota pause, got %v", err)
			}
			cp = checkpoint.New(cfg, "39", store)
			must(cp.Load(ctx))
			if cp.ReopenLastSuccess() != legacy || cp.ReopenLastSuccess() {
				t.Fatal("only the legacy checkpoint should need a single repair")
			}
			items := pendingDetailItems(cp, cp.Refs(), cp.NextIndex())
			if len(items) != 2 || items[0].ref.SourceID != "11302910" || cp.State.SuccessCount != 1 {
				t.Fatalf("wrong resume point: %+v", cp.State)
			}
			must(run(false))
			items = pendingDetailItems(cp, cp.Refs(), cp.NextIndex())
			if len(items) != 1 || items[0].ref.SourceID != "next" || cp.State.SuccessCount != 2 {
				t.Fatalf("wrong completion: %+v", cp.State)
			}
		})
	}
}
