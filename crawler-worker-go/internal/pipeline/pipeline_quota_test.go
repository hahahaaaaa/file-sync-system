package pipeline

import (
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestAllAccountsDailyExhausted(t *testing.T) {
	cases := []struct {
		name string
		pool model.AccountPool
		want bool
	}{
		{
			name: "有可用账号",
			pool: model.AccountPool{
				Accounts:    []model.AccountItem{{ID: 1}},
				Unavailable: []model.AccountUnavailable{{ID: 2, Reason: "DAILY_QUOTA_EXHAUSTED"}},
			},
			want: false,
		},
		{
			name: "空池且没有任何不可用账号",
			pool: model.AccountPool{},
			want: false,
		},
		{
			name: "全部因每日额度不可用",
			pool: model.AccountPool{
				Unavailable: []model.AccountUnavailable{
					{ID: 1, Reason: "DAILY_QUOTA_EXHAUSTED"},
					{ID: 2, Reason: "DAILY_QUOTA_EXHAUSTED"},
				},
			},
			want: true,
		},
		{
			name: "混合原因不算每日额度用尽",
			pool: model.AccountPool{
				Unavailable: []model.AccountUnavailable{
					{ID: 1, Reason: "DAILY_QUOTA_EXHAUSTED"},
					{ID: 2, Reason: "TOKEN_REJECTED"},
				},
			},
			want: false,
		},
		{
			name: "无理由的不可用账号",
			pool: model.AccountPool{
				Unavailable: []model.AccountUnavailable{{ID: 1}},
			},
			want: false,
		},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			if got := allAccountsDailyExhausted(c.pool); got != c.want {
				t.Fatalf("got %t want %t", got, c.want)
			}
		})
	}
}
