package pipeline

import (
	"fmt"
	"regexp"
	"strconv"
	"strings"
	"sync"
)

// skipState 保存「当前这本」的跨站跳章键。
//
// 之前直接把 keys 写进任务级 request，且从来不删：一次命中残留的 no:1..5 会把后续
// 每一本书的前几章在保存前过滤掉（Pixiv 整本漏前 1–5 章的根因，见 §B3.10 / R8）。
// 改成 per-ref 状态 + 用完即清，并发 >1 也不会出现 concurrent map read/write。
type skipState struct {
	mu   sync.RWMutex
	keys map[string]bool
}

func newSkipState() *skipState {
	return &skipState{}
}

func (s *skipState) Set(keys map[string]bool) {
	if s == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.keys = keys
}

func (s *skipState) Clear() {
	if s == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.keys = nil
}

func (s *skipState) Keys() map[string]bool {
	if s == nil {
		return nil
	}
	s.mu.RLock()
	defer s.mu.RUnlock()
	if len(s.keys) == 0 {
		return nil
	}
	return s.keys
}

func (s *skipState) Len() int {
	return len(s.Keys())
}

// skipStateOf 取出 request 上的跳章状态；没有就补一个，保证老代码路径也不会 nil 崩溃。
func skipStateOf(request map[string]any) *skipState {
	if state, ok := request["_skip_state"].(*skipState); ok && state != nil {
		return state
	}
	state := newSkipState()
	request["_skip_state"] = state
	return state
}

var (
	chapterPrefixRe = regexp.MustCompile(`^第[0-9零一二三四五六七八九十百千两]+[章节话回]`)
	chapterNoOnlyRe = regexp.MustCompile(`^[0-9]+[章节话回]?$`)
	chineseDigits   = map[rune]int{'零': 0, '一': 1, '二': 2, '两': 2, '三': 3, '四': 4,
		'五': 5, '六': 6, '七': 7, '八': 8, '九': 9}
)

// chapterTitleKey 返回跨站可比的章节标题键：
// 去标点/空白/前导零，并去掉「第N章」前缀；去掉前缀后没有实际内容（纯章号）时返回空，
// 避免「第1章」这类通用标题把别的书同名章节误判成重复。
func chapterTitleKey(title string) string {
	normalized := normalizeChapterTitle(title)
	if normalized == "" {
		return ""
	}
	stripped := chapterPrefixRe.ReplaceAllString(normalized, "")
	stripped = strings.TrimLeft(stripped, "-—_:：")
	stripped = strings.TrimSpace(stripped)
	if stripped == "" || chapterNoOnlyRe.MatchString(stripped) {
		return ""
	}
	return stripped
}

// normalizeChapterNumberText 去掉章号前导零：第01章 -> 第1章。
func normalizeChapterNumberText(title string) string {
	return regexp.MustCompile(`第0+([0-9]+)`).ReplaceAllString(title, "第$1")
}

// parseChineseNumber 把「十二」「一百零三」这类中文数字转成阿拉伯数字，无法解析返回 0。
func parseChineseNumber(text string) int {
	text = strings.TrimSpace(text)
	if text == "" {
		return 0
	}
	if value, err := strconv.Atoi(text); err == nil {
		return value
	}
	total, section, number := 0, 0, 0
	for _, char := range text {
		switch char {
		case '十':
			if number == 0 {
				number = 1
			}
			section += number * 10
			number = 0
		case '百':
			if number == 0 {
				number = 1
			}
			section += number * 100
			number = 0
		case '千':
			if number == 0 {
				number = 1
			}
			section += number * 1000
			number = 0
		case '万':
			total += (section + number) * 10000
			section, number = 0, 0
		default:
			digit, ok := chineseDigits[char]
			if !ok {
				return 0
			}
			number = digit
		}
	}
	return total + section + number
}

// chapterNoFromTitle 从标题里解析章号（支持「第12章」「第十二章」）；解析不到返回 0。
func chapterNoFromTitle(title string) int {
	match := regexp.MustCompile(`第([0-9零一二三四五六七八九十百千两]+)[章节话回]`).FindStringSubmatch(title)
	if len(match) < 2 {
		return 0
	}
	return parseChineseNumber(match[1])
}

func chapterNoKey(chapterNo int) string {
	if chapterNo <= 0 {
		return ""
	}
	return fmt.Sprintf("no:%d", chapterNo)
}
