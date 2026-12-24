package uaa

import "testing"

func TestComicCoverRequiresAPIHost(t *testing.T) {
	if got := comicCoverURL("image/cover/a.jpg", "/image/cover/a.jpg"); got != "" {
		t.Fatal(got)
	}
	if got := comicCoverURL("/image/cover/a.jpg", "//cdn.example.org/a.jpg"); got != "https://cdn.example.org/a.jpg" {
		t.Fatal(got)
	}
}

func TestComicSearchPrefersAPICoverURL(t *testing.T) {
	want := "https://cdn.example.org/a.jpg?size=2"
	if got := comicSearchCover(map[string]any{"coverUrl": want, "cover": "/image/cover/a.jpg"}); got != want {
		t.Fatal(got)
	}
}
