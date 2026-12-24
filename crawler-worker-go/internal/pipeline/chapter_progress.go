package pipeline

import (
	"fmt"
	"sync"
	"time"

	"file-sync-system/crawler-worker-go/internal/checkpoint"
	"file-sync-system/crawler-worker-go/internal/model"
)

const (
	chapterRateWindow         = 20
	chapterReportMinInterval  = time.Second
	chapterMinInterval        = 2 * time.Second
	chapterMaxInterval        = 5 * time.Minute
	chapterBookOverheadSecond = 45
)

type bookChapterProgress struct {
	title        string
	total        int
	done         int
	chapterNo    int
	chapterTitle string
	completed    bool
}

type chapterSnapshot struct {
	HasBook       bool
	Title         string
	Total         int
	Done          int
	ChapterNo     int
	ChapterTitle  string
	Remaining     int
	SavedTotal    int
	// InsertedTotal：真正新插入的章数（需求 #5，与 SavedTotal「处理量」区分）
	InsertedTotal int
	EtaSeconds    int
	RatePerMinute float64
}

type chapterProgress struct {
	mu                    sync.Mutex
	totalBooks            int
	completedBooks        int
	completedBookChapters int
	books                 map[string]*bookChapterProgress
	currentKey            string
	lastChapterAt         time.Time
	intervals             []time.Duration
	lastReportAt          time.Time
}

func newChapterProgress(totalBooks, completedBooks int) *chapterProgress {
	return &chapterProgress{
		totalBooks:     max(0, totalBooks),
		completedBooks: max(0, completedBooks),
		books:          map[string]*bookChapterProgress{},
	}
}

// startBook 标记当前正在解析的书。章节总数要等 ParseDetail 解析目录后才可知，
// 所以此处先把书名和当前书切换过来，避免界面继续显示上一本书。
func (p *chapterProgress) startBook(ref model.DetailRef) {
	p.mu.Lock()
	defer p.mu.Unlock()

	key := checkpoint.RefKey(ref)
	book := p.books[key]
	if book == nil {
		book = &bookChapterProgress{}
		p.books[key] = book
	}
	book.title = ref.Title
	book.total = 0
	book.done = 0
	book.chapterNo = 0
	book.chapterTitle = ""
	book.completed = false
	p.currentKey = key
}

// update 记录章节处理进度。done 是当前书已处理的章数（包含已存在而跳过的章节），
// 返回 true 表示这次变化需要立即推送给后端。
func (p *chapterProgress) update(ref model.DetailRef, bookTitle string, total, done, chapterNo int, chapterTitle string) bool {
	p.mu.Lock()
	defer p.mu.Unlock()

	key := checkpoint.RefKey(ref)
	book := p.books[key]
	if book == nil {
		book = &bookChapterProgress{}
		p.books[key] = book
	}
	if bookTitle != "" {
		book.title = bookTitle
	}
	if total > 0 {
		book.total = total
	}
	// 断点续跑时已完成书的章节数不在本次 chapterProgress 里，用当前书章节数
	// 作为已完成书的平均章节数初值，保证整批 ETA 一开始就能给出估算。
	if p.completedBookChapters == 0 && p.completedBooks > 0 && book.total > 0 {
		p.completedBookChapters = p.completedBooks * book.total
	}

	if done > book.done {
		now := time.Now()
		if !p.lastChapterAt.IsZero() {
			delta := now.Sub(p.lastChapterAt)
			if delta >= chapterMinInterval && delta <= chapterMaxInterval {
				p.intervals = append(p.intervals, delta)
				if len(p.intervals) > chapterRateWindow {
					p.intervals = p.intervals[len(p.intervals)-chapterRateWindow:]
				}
			}
		}
		p.lastChapterAt = now
		book.done = done
	}
	if done == 0 {
		book.done = 0
	}
	book.chapterNo = chapterNo
	if chapterTitle != "" {
		book.chapterTitle = chapterTitle
	}
	p.currentKey = key

	now := time.Now()
	report := p.lastReportAt.IsZero() ||
		done == 0 ||
		(book.total > 0 && done >= book.total) ||
		now.Sub(p.lastReportAt) >= chapterReportMinInterval
	if report {
		p.lastReportAt = now
	}
	return report
}

func (p *chapterProgress) completeBook(ref model.DetailRef) {
	p.mu.Lock()
	defer p.mu.Unlock()

	key := checkpoint.RefKey(ref)
	book := p.books[key]
	if book == nil || book.completed {
		return
	}
	book.completed = true
	if book.total > book.done {
		book.done = book.total
	}
	p.completedBooks++
	p.completedBookChapters += book.total
	p.currentKey = key
}

func (p *chapterProgress) percent() int {
	p.mu.Lock()
	defer p.mu.Unlock()

	if p.totalBooks <= 0 {
		return 35
	}
	fraction := float64(p.completedBooks) / float64(p.totalBooks)
	if book := p.books[p.currentKey]; book != nil && book.total > 0 && !book.completed {
		fraction += float64(book.done) / float64(book.total) / float64(p.totalBooks)
	}
	if fraction < 0 {
		fraction = 0
	}
	if fraction > 1 {
		fraction = 1
	}
	return 35 + int(63*fraction)
}

func (p *chapterProgress) snapshot() chapterSnapshot {
	p.mu.Lock()
	defer p.mu.Unlock()

	book := p.books[p.currentKey]
	if book == nil {
		return chapterSnapshot{}
	}

	snapshot := chapterSnapshot{
		HasBook:      true,
		Title:        book.title,
		Total:        book.total,
		Done:         book.done,
		ChapterNo:    book.chapterNo,
		ChapterTitle: book.chapterTitle,
	}
	for _, current := range p.books {
		snapshot.SavedTotal += current.done
	}
	if book.total > 0 {
		snapshot.Remaining = max(0, book.total-book.done)
	}

	remainingBooks := max(0, p.totalBooks-p.completedBooks)
	if !book.completed {
		remainingBooks = max(0, remainingBooks-1)
	}
	if remainingBooks > 0 {
		averageChapters := book.total
		if p.completedBooks > 0 && p.completedBookChapters > 0 {
			averageChapters = p.completedBookChapters / p.completedBooks
		}
		snapshot.Remaining += remainingBooks * max(0, averageChapters)
	}

	if len(p.intervals) > 0 {
		var total time.Duration
		for _, interval := range p.intervals {
			total += interval
		}
		averageInterval := total / time.Duration(len(p.intervals))
		if averageInterval > 0 {
			snapshot.RatePerMinute = 60 / averageInterval.Seconds()
			snapshot.EtaSeconds = int(float64(snapshot.Remaining)*averageInterval.Seconds()) + remainingBooks*chapterBookOverheadSecond
		}
	}
	return snapshot
}

func chapterMessage(snapshot chapterSnapshot) string {
	if !snapshot.HasBook {
		return "抓取章节"
	}
	if snapshot.Total <= 0 {
		return fmt.Sprintf("《%s》正在解析章节", snapshot.Title)
	}
	if snapshot.Done <= 0 {
		return fmt.Sprintf("《%s》共 %d 章，开始采集", snapshot.Title, snapshot.Total)
	}
	chapter := snapshot.ChapterTitle
	if chapter == "" {
		chapter = fmt.Sprintf("第 %d 章", snapshot.Done)
	}
	return fmt.Sprintf("《%s》已处理 %s · 本书 %d/%d · 剩余 %d 章",
		snapshot.Title, chapter, snapshot.Done, snapshot.Total, max(0, snapshot.Total-snapshot.Done))
}
