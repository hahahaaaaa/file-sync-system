package adapter

import (
	"fmt"
	"strings"

	"file-sync-system/crawler-worker-go/internal/adapter/sis001"
	"file-sync-system/crawler-worker-go/internal/adapter/smoke"
	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
)

func Resolve(site string) (SiteAdapter, error) {
	switch strings.ToLower(strings.TrimSpace(site)) {
	case "sis001":
		return sis001.New(), nil
	case "uaa":
		return uaa.New(), nil
	case "smoke", "test":
		return smoke.New(), nil
	default:
		return nil, fmt.Errorf("unsupported crawler site: %s", site)
	}
}
