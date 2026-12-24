package adapter

import (
	"fmt"
	"strings"

	"file-sync-system/crawler-worker-go/internal/adapter/pixiv"
	"file-sync-system/crawler-worker-go/internal/adapter/sis001"
	"file-sync-system/crawler-worker-go/internal/adapter/smoke"
	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
)

// Resolve 按适配器注册表 key 返回实现；key 为空时由调用方回退到站点 code。
func Resolve(adapter string) (SiteAdapter, error) {
	switch strings.ToLower(strings.TrimSpace(adapter)) {
	case "sis001":
		return sis001.New(), nil
	case "uaa":
		return uaa.New(), nil
	case "pixiv":
		return pixiv.New(), nil
	case "smoke", "test":
		return smoke.New(), nil
	default:
		return nil, fmt.Errorf("unsupported crawler adapter: %s", adapter)
	}
}
