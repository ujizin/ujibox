package cli

import (
	"testing"
	"time"

	"github.com/ujizin/ujibox/internal/store"
)

func TestRecentBuilds(t *testing.T) {
	now := time.Date(2026, 11, 3, 12, 0, 0, 0, time.UTC)
	builds := []*store.Manifest{
		{ID: "new", CreatedAt: now.Add(-2 * time.Hour)},
		{ID: "old", CreatedAt: now.Add(-50 * time.Hour)},
		{ID: "pinned", CreatedAt: now.Add(-500 * time.Hour), Pinned: true},
	}
	ids := func(ms []*store.Manifest) (out []string) {
		for _, m := range ms {
			out = append(out, m.ID)
		}
		return out
	}
	if got := ids(recentBuilds(builds, 0, now)); len(got) != 3 {
		t.Errorf("0 days: %v", got)
	}
	if got := ids(recentBuilds(builds, 1, now)); len(got) != 2 || got[0] != "new" || got[1] != "pinned" {
		t.Errorf("1 day: %v", got)
	}
	if got := ids(recentBuilds(builds, 3, now)); len(got) != 3 {
		t.Errorf("3 days: %v", got)
	}
}
