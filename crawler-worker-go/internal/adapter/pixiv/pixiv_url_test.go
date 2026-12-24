package pixiv

import (
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestBuildListURLsDoesNotTreatNovelLandingAsDetail(t *testing.T) {
	request := map[string]any{
		"scope": map[string]any{
			"startUrl": "https://www.pixiv.net",
			"filters":  map[string]any{"listType": "ranking", "rankingMode": "weekly_r18"},
		},
	}
	urls, err := (&Adapter{}).BuildListURLs(request)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(urls) == 0 || !strings.Contains(urls[0], "/ajax/ranking/novel") {
		t.Fatalf("expected ranking URL, got %#v", urls)
	}
	if strings.Contains(urls[0], "show.php") {
		t.Fatalf("ranking must not become a detail URL: %s", urls[0])
	}
}

func TestBuildListURLsDefaultsToNew(t *testing.T) {
	request := map[string]any{
		"scope": map[string]any{
			"startUrl": "https://www.pixiv.net/novel",
			"filters":  map[string]any{},
		},
	}
	urls, err := (&Adapter{}).BuildListURLs(request)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(urls) == 0 || !strings.Contains(urls[0], "/ajax/novel/new") {
		t.Fatalf("expected new-list URL, got %#v", urls)
	}
}

func TestNovelIDFromURLRejectsNonNumeric(t *testing.T) {
	if id := novelIDFromURL("https://www.pixiv.net/novel/show.php?id=new"); id != "" {
		t.Fatalf("expected empty id, got %q", id)
	}
	if id := novelIDFromURL("https://www.pixiv.net/novel/show.php?id=12345"); id != "12345" {
		t.Fatalf("expected 12345, got %q", id)
	}
}

func TestIsDetailURLOnlyMatchesShowPage(t *testing.T) {
	for _, value := range []string{
		"https://www.pixiv.net/ajax/novel/new?lastId=0&limit=20",
		"https://www.pixiv.net/novel",
		"https://www.pixiv.net/ajax/ranking/novel?mode=weekly_r18&p=1",
	} {
		if isDetailURL(value) {
			t.Fatalf("must not be detail URL: %s", value)
		}
	}
	if !isDetailURL("https://www.pixiv.net/novel/show.php?id=12345") {
		t.Fatal("show.php should be a detail URL")
	}
}

func TestGroupDetailRefsDoesNotGroupZeroSeries(t *testing.T) {
	refs := []model.DetailRef{
		{SourceID: "100", SourceURL: "https://www.pixiv.net/novel/show.php?id=100", SeriesKey: "0", Title: "A"},
		{SourceID: "101", SourceURL: "https://www.pixiv.net/novel/show.php?id=101", SeriesKey: "0", Title: "B"},
	}
	grouped := (&Adapter{}).GroupDetailRefs(refs, map[string]any{})
	if len(grouped) != 2 {
		t.Fatalf("expected two standalone refs, got %#v", grouped)
	}
	for _, ref := range grouped {
		if strings.HasPrefix(ref.SourceID, "series-") {
			t.Fatalf("seriesId=0 must not become a series group: %#v", ref)
		}
	}
}
