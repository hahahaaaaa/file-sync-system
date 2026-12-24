package pixiv

import "errors"

var (
	ErrLoginRequired = errors.New("Pixiv 未登录或 cookie 已失效")
	ErrR18Disabled   = errors.New("Pixiv 账号未开启 R-18 或无权访问")
	ErrChallenge     = errors.New("Pixiv 触发 Cloudflare 挑战")
	ErrRateLimited   = errors.New("Pixiv 请求被限流")
	// ErrNotFound 作品/系列已被删除或不再公开（HTTP 404，body 是 {"error":true,"body":[]}）。
	// 这类资源补不回来，按「跳过」处理，不能让整个任务判失败。
	ErrNotFound = errors.New("Pixiv 资源不存在（404）")
)
