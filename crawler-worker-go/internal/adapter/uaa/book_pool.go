package uaa

import (
	"context"
	"errors"
	"fmt"
	"log"
	"maps"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/uaaschedule"
)

// HasChapterPool reports whether this task has the scheduler and per-account
// quota hooks installed by the authenticated UAA novel API pipeline.
func HasChapterPool(request map[string]any) bool {
	task, _ := request["_uaa_schedule"].(*uaaschedule.Task)
	return task != nil && request["_uaa_attempt"] != nil
}

// Only the coordinator mutates the task request, book metadata and checkpoint.
// A worker receives an immutable account and its own API session.
type bookPool struct {
	task         *uaaschedule.Task
	request      map[string]any
	refs         []uaaAPIChapterRef
	ready        map[string]bool
	recheck      func() map[string]bool
	commit       func(int, uaaAPIChapter) (bool, error)
	skip         func(int, string)
	progress     func(int)
	clients      map[int64]*uaaAPIClient
	singlePolicy chapterAccountPolicy
}

type chapterResult struct {
	index   int
	account model.AccountItem
	lease   *uaaschedule.ChapterLease
	client  *uaaAPIClient
	data    uaaAPIChapter
	err     error
}

func (p *bookPool) start(ctx context.Context, work chapterResult, results chan<- chapterResult) {
	account := work.account
	attempt := p.request["_uaa_attempt"].(func(model.AccountItem) (func(context.Context) error, func(context.Context)))
	reserve, refund := attempt(account)
	local := maps.Clone(p.request)
	delete(local, "_uaa_api_client")
	local["_uaa_api_login"], local["_uaa_api_password"] = account.LoginName, account.Password
	work.client = p.clients[account.ID]
	ref := p.refs[work.index]
	go func() {
		start := time.Now()
		reserved := false
		work.err = p.task.Read(ctx, account.ID, func(readCtx context.Context) error {
			if work.client == nil {
				client, err := newUAAClient(readCtx, local)
				if err != nil {
					return err
				}
				work.client = client
			}
			if err := reserve(readCtx); err != nil {
				return err
			}
			reserved = true
			fetch := time.Now()
			var err error
			work.data, err = work.client.chapter(readCtx, ref.ID)
			log.Printf("uaa chapter=%s account=%d waitAndLogin=%v request=%v", ref.ID, account.ID, fetch.Sub(start), time.Since(fetch))
			return err
		})
		if reserved && !IsQuotaError(work.err) && (work.err != nil || !hasAPIChapterContent(work.data)) {
			refundCtx, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
			refund(refundCtx)
			cancel()
		}
		results <- work
	}()
}

// Keep the earliest gap in the window. A busy eligible account is different
// from an exhausted one. Free accounts never receive a members-only chapter.
func (p *bookPool) offers(done, running []bool, prefix, window int, busy, disabled map[int64]bool) ([]int64, map[int64]chapterResult, error) {
	offers := map[int64]chapterResult{}
	var ids []int64
	for i := prefix; i < min(len(p.refs), prefix+window); i++ {
		if done[i] || running[i] {
			continue
		}
		groups := []bool{false}
		if p.refs[i].Free {
			groups = []bool{true, false}
		} else if p.singlePolicy == chapterPolicyAnyFirst {
			groups = []bool{false, true}
		}
		eligible := false
		for _, free := range groups {
			for _, account := range accountsForKind(p.request, free) {
				id := account.ID
				if id <= 0 || disabled[id] || account.CaptchaRequired || !AccountHasQuota(account) || isAccountExhausted(p.request, id) {
					continue
				}
				eligible = true
				if busy[id] {
					continue
				}
				if previous, exists := offers[id]; exists {
					// Reserve members for restricted work before lending spare capacity.
					if p.refs[previous.index].Free && !p.refs[i].Free {
						offers[id] = chapterResult{index: i, account: account}
					}
					continue
				}
				offers[id] = chapterResult{index: i, account: account}
				ids = append(ids, id)
			}
		}
		if !eligible {
			if i == prefix {
				if p.refs[i].Free || p.singlePolicy == chapterPolicyAnyFirst {
					return nil, nil, ErrDailyQuotaExhausted
				}
				return nil, nil, ErrMemberQuotaExhausted
			}
			break
		}
	}
	return ids, offers, nil
}

func (p *bookPool) run(parent context.Context) error {
	ctx, cancel := context.WithCancel(parent)
	defer cancel()
	stop := context.AfterFunc(p.task.Context(), cancel)
	defer stop()
	if p.clients == nil {
		p.clients = map[int64]*uaaAPIClient{}
	}
	defer func() {
		for _, client := range p.clients {
			client.httpClient.CloseIdleConnections()
		}
	}()
	total := len(p.refs)
	window := max(1, len(accountsForKind(p.request, true))+len(accountsForKind(p.request, false)))
	results := make(chan chapterResult, window)
	busy, disabled := map[int64]bool{}, map[int64]bool{}
	done, running := make([]bool, total), make([]bool, total)
	seen := map[string]bool{}
	pending, prefix, saved := total, 0, 0
	noMembers := !hasMemberAccounts(p.request)
	for i, ref := range p.refs {
		if p.ready[ref.ID] || seen[ref.ID] {
			done[i] = true
			pending--
		}
		seen[ref.ID] = true
	}
	var failure, unavailable error
	defer func() {
		cleanup, stop := context.WithTimeout(context.WithoutCancel(ctx), 3*time.Second)
		defer stop()
		p.task.Claim(cleanup, nil, pending, saved, prefix)
	}()
	for {
		if ctx.Err() != nil && failure == nil {
			failure = ctx.Err()
		}
		if failure == nil {
			before := prefix
			for prefix < total {
				if !done[prefix] && noMembers && !p.refs[prefix].Free && p.singlePolicy != chapterPolicyAnyFirst && p.skip != nil {
					p.skip(prefix, SkipReasonNoMemberAccount)
					done[prefix] = true
					pending--
				}
				if !done[prefix] {
					break
				}
				prefix++
			}
			if prefix != before && p.progress != nil {
				p.progress(prefix)
			}
			if prefix == total {
				return nil
			}
		}
		if failure != nil && len(busy) == 0 {
			return failure
		}
		var poll <-chan time.Time
		if failure == nil {
			ids, choices, err := p.offers(done, running, prefix, window, busy, disabled)
			if err != nil {
				failure = err
				if unavailable != nil {
					failure = unavailable
				}
				continue
			}
			id, err := p.task.Claim(ctx, ids, pending, saved, prefix)
			if err != nil {
				failure = fmt.Errorf("UAA 正文调度失败: %w", err)
				continue
			}
			if id > 0 {
				work := choices[id]
				ref := p.refs[work.index]
				lease, recent, lockErr := p.task.LockChapter(ctx, ref.ID)
				if lockErr != nil || lease == nil {
					failure = errors.Join(lockErr, p.task.Release(id))
				} else if recent && p.recheck != nil && p.recheck()[ref.ID] {
					lease.Close(false)
					failure = p.task.Release(id)
					done[work.index] = true
					pending--
					continue
				} else {
					work.lease = lease
					busy[id], running[work.index] = true, true
					p.start(ctx, work, results)
					continue
				}
			}
			if len(ids) > 0 || len(busy) == 0 {
				poll = time.After(150 * time.Millisecond)
			}
		}
		if failure != nil && len(busy) == 0 {
			return failure
		}
		select {
		case <-poll:
			continue
		case work := <-results:
			id, i := work.account.ID, work.index
			delete(busy, id)
			running[i] = false
			if work.client != nil {
				p.clients[id] = work.client
			}
			if err := p.task.Release(id); err != nil && failure == nil {
				failure = err
			}
			stored := false
			outcome := ""
			switch {
			case IsDailyQuotaError(work.err):
				addExhaustedAccount(p.request, id)
				outcome = "DAILY_QUOTA_EXHAUSTED"
			case IsCaptchaRequired(work.err):
				disabled[id] = true
				disableAccountForTask(p.request, id)
				unavailable = markCaptchaRequired(work.err)
				outcome = "VERIFICATION_REQUIRED"
			case IsFatal(work.err):
				disabled[id] = true
				unavailable = fmt.Errorf("UAA 账号登录失败: %v", work.err)
				outcome = "LOGIN_FAILED"
			case work.err != nil:
				failure = work.err
			case ctx.Err() != nil:
				failure = ctx.Err()
			default:
				if hasAPIChapterContent(work.data) {
					consumeChapterQuota(p.request, id)
					outcome = "SUCCESS"
					stored, work.err = p.commit(i, work.data)
				} else if p.skip != nil {
					p.skip(i, SkipReasonEmptyContent)
				}
				if work.err != nil {
					failure = work.err
				} else {
					done[i] = true
					pending--
					if stored {
						saved++
					}
				}
			}
			work.lease.Close(stored)
			if report, ok := p.request["_uaa_usage"].(func(model.AccountItem, string)); ok && outcome != "" {
				report(work.account, outcome)
			}
		}
	}
}
