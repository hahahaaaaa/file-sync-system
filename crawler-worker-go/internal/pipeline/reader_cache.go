package pipeline

import (
	"context"
	"errors"
	"fmt"
	"strconv"
	"time"

	"file-sync-system/crawler-worker-go/internal/backend"
)

type readerCacheBackend interface {
	ReaderPlan(context.Context, string, backend.ReaderBatch) (backend.ReaderPlan, error)
	CacheReaderChapter(context.Context, string, backend.ReaderBatch, int64) error
}

// Go 只调度章节 ID。规则、正文获取、解析、浏览器回退和持久化由后端 Reader 引擎完成。
func (r *Runner) runReaderCache(ctx context.Context, msg TaskMessage, request map[string]any) error {
	reader, ok := r.backend.(readerCacheBackend)
	if !ok {
		return errors.New("后端不支持 Reader 缓存")
	}
	options, _ := request["options"].(map[string]any)
	id, err := strconv.ParseInt(stringValue(options["cacheBookId"]), 10, 64)
	if err != nil || id <= 0 || msg.QueueToken == "" {
		return errors.New("Reader 缓存任务缺少书库 ID 或队列标识")
	}
	taskID := msg.TaskID
	batch := backend.ReaderBatch{ArticleID: id, QueueToken: msg.QueueToken}
	stopped := func() bool {
		if ctx.Err() != nil {
			return true
		}
		task, found, err := r.backend.GetTask(ctx, taskID)
		return err == nil && (!found || isTaskTerminal(task) || task.QueueToken != msg.QueueToken)
	}
	if stopped() {
		return nil
	}
	if err := r.backend.Progress(ctx, taskID, backend.Progress{Phase: "fetching_detail", Message: "读取未缓存章节"}); err != nil {
		return err
	}
	plan, err := reader.ReaderPlan(ctx, taskID, batch)
	if err != nil {
		if stopped() {
			return nil
		}
		return fmt.Errorf("读取 Reader 目录失败: %w", err)
	}
	if plan.Total == 0 {
		return errors.New("书架中没有章节，请先刷新目录")
	}
	saved, failed, consecutive := plan.Total-len(plan.Pending), 0, 0
	for _, chapterID := range plan.Pending {
		for attempt := 0; attempt < 2; attempt++ {
			if attempt > 0 {
				select {
				case <-ctx.Done():
					return nil
				case <-time.After(time.Second):
				}
			}
			if stopped() {
				return nil
			}
			err = reader.CacheReaderChapter(ctx, taskID, batch, chapterID)
			if err == nil {
				break
			}
		}
		if stopped() {
			return nil
		}
		if err == nil {
			saved++
			consecutive = 0
		} else {
			failed++
			consecutive++
			_ = r.backend.Logs(ctx, taskID, []map[string]string{{
				"level": "WARN", "phase": "fetching_chapter", "message": fmt.Sprintf("章节 %d 缓存失败", chapterID),
			}})
		}
		progress := backend.Progress{
			Phase: "fetching_chapter", ProgressPercent: saved * 100 / plan.Total,
			Message:    fmt.Sprintf("已缓存 %d/%d 章，失败 %d 章", saved, plan.Total, failed),
			TotalCount: &plan.Total, SuccessCount: &saved, FailedCount: &failed,
			CurrentArticleChapterTotal: &plan.Total, CurrentArticleChapterSaved: &saved,
		}
		if err := r.backend.Progress(ctx, taskID, progress); err != nil {
			return err
		}
		if consecutive >= 3 {
			return errors.New("连续 3 章缓存失败，请检查书源后重试")
		}
	}
	if stopped() {
		return nil
	}
	if failed > 0 {
		return fmt.Errorf("%d 章缓存失败，已缓存章节已保留，可重试", failed)
	}
	return r.backend.Complete(ctx, taskID)
}
