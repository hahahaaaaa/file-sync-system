package uaa

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/alicebob/miniredis/v2"
	"github.com/redis/go-redis/v9"

	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/uaaschedule"
)

func TestConcurrentBookStopsAtQuotaGap(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
	defer cancel()
	client := redis.NewClient(&redis.Options{Addr: miniredis.RunT(t).Addr()})
	defer client.Close()
	task := uaaschedule.New(client, 5*time.Millisecond, 0).Start(ctx, "test")
	defer task.Close()
	if err := task.EnableFair(ctx); err != nil {
		t.Fatal(err)
	}
	secondSaved := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id := r.URL.Query().Get("id")
		if id == "1" {
			select {
			case <-secondSaved:
			case <-ctx.Done():
				return
			}
		}
		json.NewEncoder(w).Encode(map[string]any{"result": "success", "code": 0, "model": map[string]any{
			"id": id, "title": "章", "lines": []string{strings.Repeat("正文", 300)},
		}})
	}))
	defer server.Close()
	var mu sync.Mutex
	calls := map[int64]int{}
	request := map[string]any{
		"_uaa_member_accounts": []model.AccountItem{
			{ID: 1, Member: true, TodayRemaining: 1, DailyChapterLimit: 1},
			{ID: 2, Member: true, TodayRemaining: 1, DailyChapterLimit: 1},
		},
		"_uaa_attempt": func(account model.AccountItem) (func(context.Context) error, func(context.Context)) {
			return func(context.Context) error {
				mu.Lock()
				defer mu.Unlock()
				calls[account.ID]++
				return nil
			}, func(context.Context) { t.Error("unexpected refund") }
		},
	}
	clients := map[int64]*uaaAPIClient{}
	for _, id := range []int64{1, 2} {
		clients[id] = &uaaAPIClient{base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
			userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true, token: "test"}
	}
	var sequence []int
	var prefix int
	pool := bookPool{task: task, request: request, clients: clients,
		refs:     []uaaAPIChapterRef{{ID: "1"}, {ID: "2"}, {ID: "3"}},
		progress: func(n int) { prefix = n },
		commit: func(i int, data uaaAPIChapter) (bool, error) {
			sequence = append(sequence, i)
			if i == 1 {
				if prefix != 0 {
					t.Error("premature progress")
				}
				close(secondSaved)
			}
			return true, nil
		},
	}
	err := pool.run(ctx)
	if !errors.Is(err, ErrMemberQuotaExhausted) || prefix != 2 || len(sequence) != 2 || sequence[0] != 1 || calls[1] != 1 || calls[2] != 1 {
		t.Fatalf("err=%v prefix=%d order=%v quota=%v", err, prefix, sequence, calls)
	}
}

func TestMemberCapacityGoesToRestrictedChaptersFirst(t *testing.T) {
	p := bookPool{request: map[string]any{
		"_uaa_member_accounts": []model.AccountItem{{ID: 1, Member: true}},
		"_uaa_free_accounts":   []model.AccountItem{{ID: 2}},
	}, refs: []uaaAPIChapterRef{{Free: true}, {Free: false}}}
	done := make([]bool, 2)
	ids, choices, err := p.offers(done, done, 0, 2, nil, nil)
	if err != nil || len(ids) != 2 || choices[1].index != 1 || choices[2].index != 0 {
		t.Fatalf("mixed chapters: %v %v", choices, err)
	}
	p.refs[1].Free = true
	ids, choices, err = p.offers(done, done, 0, 2, map[int64]bool{2: true}, nil)
	if err != nil || len(ids) != 1 || ids[0] != 1 || choices[1].index != 0 {
		t.Fatalf("spare member: %v %v", choices, err)
	}
}
