package timeutil

import (
	"fmt"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var (
	ShanghaiLocation = time.FixedZone("Asia/Shanghai", 8*60*60)
	relativeRe       = regexp.MustCompile(`(?P<num>\d+)\s*(?P<unit>分钟|分|小时|天|日|周|星期|月|年)前`)
	absoluteRe       = regexp.MustCompile(`(?P<year>\d{4})-(?P<month>\d{1,2})-(?P<day>\d{1,2})(?:\s+(?P<hour>\d{1,2}):(?P<minute>\d{2}))?`)
	relativeSpaceRe  = regexp.MustCompile(`\s+`)
)

func NowShanghai() time.Time {
	now := time.Now().In(ShanghaiLocation)
	return now.Truncate(time.Minute)
}

func ParseUAARelativeDatetime(text string, base time.Time) string {
	value := NormalizeRelativeText(text)
	if value == "" {
		return ""
	}
	if base.IsZero() {
		base = NowShanghai()
	}
	base = base.In(ShanghaiLocation).Truncate(time.Minute)
	if value == "刚刚" || value == "刚才" {
		return base.Format("2006-01-02T15:04-07:00")
	}
	if match := relativeRe.FindStringSubmatch(value); match != nil {
		amount, _ := strconv.Atoi(match[1])
		unit := match[2]
		var delta time.Duration
		switch unit {
		case "分钟", "分":
			delta = time.Duration(amount) * time.Minute
		case "小时":
			delta = time.Duration(amount) * time.Hour
		case "天", "日":
			delta = time.Duration(amount) * 24 * time.Hour
		case "周", "星期":
			delta = time.Duration(amount) * 7 * 24 * time.Hour
		case "月":
			delta = time.Duration(amount) * 30 * 24 * time.Hour
		default:
			delta = time.Duration(amount) * 365 * 24 * time.Hour
		}
		return base.Add(-delta).Format("2006-01-02T15:04-07:00")
	}
	return ParseListDatetime(value)
}

func ParseListDatetime(text string) string {
	match := absoluteRe.FindStringSubmatch(strings.TrimSpace(text))
	if match == nil {
		return ""
	}
	year := mustAtoi(match[1])
	month := mustAtoi(match[2])
	day := mustAtoi(match[3])
	hour := 0
	minute := 0
	if len(match) > 4 && match[4] != "" {
		hour = mustAtoi(match[4])
	}
	if len(match) > 5 && match[5] != "" {
		minute = mustAtoi(match[5])
	}
	parsed := time.Date(year, time.Month(month), day, hour, minute, 0, 0, ShanghaiLocation)
	if parsed.Year() != year || int(parsed.Month()) != month || parsed.Day() != day {
		return ""
	}
	return parsed.Format("2006-01-02T15:04-07:00")
}

func ToNaiveLocalISO(value string) string {
	if value == "" {
		return ""
	}
	parsed, err := time.Parse(time.RFC3339, value)
	if err != nil {
		return ""
	}
	return parsed.In(ShanghaiLocation).Format("2006-01-02T15:04:05")
}

// ParsePixivTime 统一 Pixiv 的三种时间形态，输出 Asia/Shanghai 的 naive local ISO。
// 有偏移量的按偏移量解析；无偏移量的按 JST（排行榜）解析。
func ParsePixivTime(value string) string {
	text := strings.TrimSpace(value)
	if text == "" {
		return ""
	}
	layouts := []string{
		time.RFC3339,
		"2006-01-02T15:04:05Z07:00",
		"2006-01-02T15:04:05",
		"2006-01-02 15:04",
	}
	tokyo := time.FixedZone("Asia/Tokyo", 9*60*60)
	for _, layout := range layouts {
		if parsed, err := time.Parse(layout, text); err == nil {
			return parsed.In(ShanghaiLocation).Format("2006-01-02T15:04:05")
		}
		if parsed, err := time.ParseInLocation(layout, text, tokyo); err == nil {
			return parsed.In(ShanghaiLocation).Format("2006-01-02T15:04:05")
		}
	}
	return ""
}

func NormalizeRelativeText(text string) string {
	value := strings.TrimSpace(text)
	value = strings.Trim(value, "()（）[]【】")
	return relativeSpaceRe.ReplaceAllString(value, "")
}

func mustAtoi(value string) int {
	parsed, err := strconv.Atoi(value)
	if err != nil {
		panic(fmt.Sprintf("invalid integer after regexp match: %s", value))
	}
	return parsed
}
