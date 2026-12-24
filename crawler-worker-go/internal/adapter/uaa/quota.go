package uaa

import "errors"

// 自有每日章节额度相关错误。与 UAA 侧 478（IsQuotaError）区分开：
// - ErrDailyQuotaExhausted：本账户今日额度已用尽 → 切号/暂停
// - ErrDailyQuotaCheckFailed：后端额度接口不可用 → 暂停，宁可停下也不静默超发
var (
	ErrDailyQuotaExhausted   = errors.New("UAA account daily chapter quota exhausted")
	ErrDailyQuotaCheckFailed = errors.New("UAA daily chapter quota check failed")
	// ErrDailyQuotaAccountUnavailable 表示所选账户已被「今日额度用尽」过滤出账户池。
	ErrDailyQuotaAccountUnavailable = errors.New("UAA account unavailable for daily quota")
	// ErrMemberQuotaExhausted 表示「会员章已经采不动了」：会员账户今日额度全用尽
	// （免费章可能已经采完）。任务应立即暂停，不要换号重整本、更不要继续下一本。
	ErrMemberQuotaExhausted = errors.New("UAA member chapter quota exhausted")
)

func IsMemberQuotaExhausted(err error) bool {
	return errors.Is(err, ErrMemberQuotaExhausted)
}

func IsDailyQuotaError(err error) bool {
	return errors.Is(err, ErrDailyQuotaExhausted)
}

func IsDailyQuotaCheckError(err error) bool {
	return errors.Is(err, ErrDailyQuotaCheckFailed)
}

func IsDailyQuotaAccountError(err error) bool {
	return errors.Is(err, ErrDailyQuotaAccountUnavailable)
}
