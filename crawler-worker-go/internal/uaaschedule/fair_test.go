package uaaschedule

import (
	"context"
	"testing"
	"time"

	"github.com/alicebob/miniredis/v2"
	"github.com/redis/go-redis/v9"
)

func TestFairJoinAndResume(t *testing.T) {
	server := miniredis.RunT(t)
	ctx := context.Background()
	task := func(id string) *Task {
		client := redis.NewClient(&redis.Options{Addr: server.Addr()})
		t.Cleanup(func() { client.Close() })
		job := New(client, time.Millisecond, 0).Start(ctx, id)
		t.Cleanup(job.Close)
		if err := job.EnableFair(ctx); err != nil {
			t.Fatal(err)
		}
		return job
	}
	a, b := task("1"), task("2")
	claim := func(job *Task, want int64, ids ...int64) {
		t.Helper()
		got, err := job.Claim(ctx, ids, 5, 0, 0)
		if err != nil || got != want {
			t.Fatalf("task %s: got %d want %d err=%v", job.id, got, want, err)
		}
	}
	claim(a, 1, 1, 2)
	claim(a, 2, 1, 2)
	claim(b, 0, 1, 2)
	counts, err := sharedCounts.Run(ctx, a.s.client, []string{a.s.prefix + "dispatch"}, 1, 2).Int64Slice()
	if err != nil || len(counts) != 2 || counts[0] != 2 || counts[1] != 2 {
		t.Fatalf("task counts: %v %v", counts, err)
	}
	if err := a.Release(1); err != nil {
		t.Fatal(err)
	}
	claim(a, 0, 1)
	claim(b, 1, 1)
	if err := b.Release(1); err != nil {
		t.Fatal(err)
	}
	claim(a, 1, 1)
	lease, _, err := a.LockChapter(ctx, "42")
	if err != nil || lease == nil {
		t.Fatal(err)
	}
	duplicate, _, err := b.LockChapter(ctx, "42")
	if err != nil || duplicate != nil {
		t.Fatal("duplicate lease")
	}
	lease.Close(true)
	retry, saved, err := b.LockChapter(ctx, "42")
	if err != nil || !saved {
		t.Fatal("missing save acknowledgement", err)
	}
	retry.Close(false)
}
