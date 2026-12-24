package uaaschedule

import (
	"context"
	"crypto/rand"
	"encoding/json"
	"errors"
	"os"
	"testing"
	"time"

	"github.com/redis/go-redis/v9"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestAccountSharingAndOnlineQueue(t *testing.T) {
	addr := os.Getenv("UAA_TEST_REDIS")
	if addr == "" {
		t.Skip("set UAA_TEST_REDIS to run the Redis integration test")
	}
	client := redis.NewClient(&redis.Options{Addr: addr})
	defer client.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	s := New(client, 40*time.Millisecond, 0)
	s.prefix += rand.Text() + ":"
	a, b := s.Start(ctx, "1"), s.Start(ctx, "2")
	defer a.Close()
	defer b.Close()
	pool := []model.AccountItem{
		{ID: 1, DailyChapterLimit: 100, TodayRemaining: 100},
		{ID: 2, DailyChapterLimit: 100, TodayRemaining: 90},
	}
	choose := func(task *Task, candidates []model.AccountItem, want int64) {
		t.Helper()
		account, err := task.Choose(ctx, candidates)
		if err != nil || account.ID != want {
			t.Fatalf("wanted account %d, got %d, err=%v", want, account.ID, err)
		}
	}
	choose(a, pool, 1)
	choose(b, pool, 2)
	choose(b, pool, 2)
	choose(a, pool[1:], 2)
	choose(b, pool, 2)
	if client.ZCard(ctx, a.members(1)).Val() != 0 {
		t.Fatal("old assignment retained")
	}
	start, release := make(chan struct{}), make(chan struct{})
	results := make(chan error, 3)
	go func() {
		results <- a.Read(ctx, 2, func(ctx context.Context) error {
			close(start)
			select {
			case <-release:
				return nil
			case <-ctx.Done():
				return ctx.Err()
			}
		})
	}()
	select {
	case <-start:
	case err := <-results:
		t.Fatalf("first read failed: %v", err)
	}
	if err := s.Online(ctx, 1, func(context.Context) error { return nil }); err != nil {
		t.Fatal(err)
	}
	waitFor := func(n int64) {
		t.Helper()
		for client.ZCard(ctx, s.prefix+"2:queue").Val() != n {
			if ctx.Err() != nil {
				t.Fatalf("expected queue size %d", n)
			}
			time.Sleep(5 * time.Millisecond)
		}
	}
	waitCtx, stop := context.WithCancel(ctx)
	defer stop()
	go func() {
		results <- s.Online(waitCtx, 2, func(context.Context) error { return errors.New("unexpected grant") })
	}()
	waitFor(1)
	stop()
	if err := <-results; !errors.Is(err, context.Canceled) {
		t.Fatalf("cancel waiter: %v", err)
	}
	waitFor(0)
	order := make(chan string, 2)
	times := make(chan time.Time, 2)
	go func() {
		results <- b.Read(ctx, 2, func(context.Context) error {
			order <- "task"
			times <- time.Now()
			return nil
		})
	}()
	waitFor(1)
	go func() {
		results <- s.Online(ctx, 2, func(context.Context) error {
			order <- "online"
			times <- time.Now()
			return nil
		})
	}()
	waitFor(2)
	var snapshot struct {
		State    string
		Tasks    int
		Position int
	}
	for snapshot.State != "WAITING" {
		data, err := client.Get(ctx, s.prefix+"task:2").Bytes()
		if err != nil || json.Unmarshal(data, &snapshot) != nil {
			t.Fatalf("missing snapshot: %v", err)
		}
	}
	if snapshot.Tasks != 2 || snapshot.Position != 1 {
		t.Fatalf("unexpected snapshot %+v", snapshot)
	}
	last := time.Now()
	close(release)
	for range 3 {
		if err := <-results; err != nil {
			t.Fatal(err)
		}
	}
	for _, want := range []string{"task", "online"} {
		got, at := <-order, <-times
		if got != want || at.Sub(last) < s.delay {
			t.Fatalf("got %s after %s, want %s after at least %s", got, at.Sub(last), want, s.delay)
		}
		last = at
	}
}
