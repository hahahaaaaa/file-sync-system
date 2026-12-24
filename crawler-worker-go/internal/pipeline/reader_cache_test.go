package pipeline

import (
	"context"
	"errors"
	"slices"
	"testing"

	"file-sync-system/crawler-worker-go/internal/backend"
)

type testReaderBackend struct {
	fakeBackend
	requested []int64
	complete  bool
	stop      bool
	retry     bool
}

func (b *testReaderBackend) ReaderPlan(_ context.Context, _ string, batch backend.ReaderBatch) (backend.ReaderPlan, error) {
	if batch.ArticleID != 88 || batch.QueueToken != "token" {
		return backend.ReaderPlan{}, errors.New("wrong batch")
	}
	return backend.ReaderPlan{Total: 4, Pending: []int64{2, 4}}, nil
}

func (b *testReaderBackend) CacheReaderChapter(_ context.Context, _ string, _ backend.ReaderBatch, chapterID int64) error {
	b.requested = append(b.requested, chapterID)
	if b.stop {
		b.task.Status = "CANCELLED"
	}
	if b.retry && len(b.requested) == 1 {
		return errors.New("busy")
	}
	return nil
}

func (b *testReaderBackend) Complete(context.Context, string) error {
	b.complete = true
	return nil
}

func TestReaderCacheDispatch(t *testing.T) {
	for _, tc := range []struct {
		name  string
		stop  bool
		retry bool
		want  []int64
	}{
		{"only pending", false, false, []int64{2, 4}},
		{"stop", true, false, []int64{2}},
		{"retry", false, true, []int64{2, 2, 4}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			b := &testReaderBackend{stop: tc.stop, retry: tc.retry}
			b.ok = true
			b.task = backend.TaskState{Status: "RUNNING", QueueToken: "token"}
			r := Runner{backend: b}
			err := r.HandleTask(context.Background(), map[string]string{
				"taskId": "10", "site": "rule", "taskSource": "READER_CACHE", "queueToken": "token",
				"requestJson": `{"options":{"cacheBookId":"88"}}`,
			})
			if err != nil || !slices.Equal(b.requested, tc.want) || b.complete == tc.stop {
				t.Fatalf("requested=%v complete=%v err=%v", b.requested, b.complete, err)
			}
		})
	}
}
