package sis001

import "testing"

func TestParseForumPageURL(t *testing.T) {
	forumID, pageNo, ok := parseForumPageURL("https://sis001.com/forum/forum-334-12.html")
	if !ok || forumID != "334" || pageNo != 12 {
		t.Fatalf("unexpected parse result: id=%q page=%d ok=%v", forumID, pageNo, ok)
	}
	if _, _, ok := parseForumPageURL("https://sis001.com/forum/thread-11380376-1-1.html"); ok {
		t.Fatal("thread url must not be parsed as forum list page")
	}
}

func TestMaxForumPageNoTakesLastPageLink(t *testing.T) {
	pageHTML := `<div class="pg">
		<a href="forum-334-1.html">1</a>
		<a href="forum-334-2.html">2</a>
		<a href="forum-334-45.html">45</a>
	</div>`
	if got := maxForumPageNo(pageHTML, "334"); got != 45 {
		t.Fatalf("expected last page 45, got %d", got)
	}
}

func TestMaxForumPageNoIgnoresOtherForums(t *testing.T) {
	pageHTML := `<div class="pg">
		<a href="forum-322-9.html">9</a>
		<a href="forum-334-3.html">3</a>
	</div>`
	if got := maxForumPageNo(pageHTML, "334"); got != 3 {
		t.Fatalf("expected page 3 for forum 334, got %d", got)
	}
}

func TestMaxForumPageNoWithoutPagination(t *testing.T) {
	pageHTML := `<table id="threadlist"><a href="thread-1-1-1.html">t</a></table>`
	if got := maxForumPageNo(pageHTML, "334"); got != 1 {
		t.Fatalf("expected single page fallback, got %d", got)
	}
}
