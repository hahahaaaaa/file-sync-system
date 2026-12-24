package illustration

import "file-sync-system/crawler-worker-go/internal/model"

type CoverData struct {
	Base64    string
	MimeType  string
	SizeBytes int
	Hash      string
}

// Collect 每个位置都保留一条记录。同章同 URL 只下载一次，失败仍可按来源地址读取。
func Collect(sources []string, fetch func(string) (CoverData, error)) []model.ChapterImage {
	var images []model.ChapterImage
	cache := make(map[string]CoverData)
	for _, src := range sources {
		data, cached := cache[src]
		if !cached && fetch != nil {
			var err error
			data, err = fetch(src)
			if err != nil {
				data = CoverData{}
			}
			cache[src] = data
		}
		images = append(images, model.ChapterImage{Order: len(images) + 1, SourceURL: src,
			Mime: data.MimeType, SHA256: data.Hash, Base64: data.Base64})
	}
	return images
}
