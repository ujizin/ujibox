package syncer

import (
	"testing"

	"github.com/ujizin/ujibox/internal/store"
)

func TestSkipDeleted(t *testing.T) {
	builds := []*store.Manifest{{ID: "a"}, {ID: "b"}, {ID: "c"}}
	ids := func(ms []*store.Manifest) (out []string) {
		for _, m := range ms {
			out = append(out, m.ID)
		}
		return out
	}

	out, n := skipDeleted(builds, []byte(`{"builds":["b","gone"]}`))
	if got := ids(out); len(got) != 2 || got[0] != "a" || got[1] != "c" || n != 1 {
		t.Fatalf("got %v, %d skipped", got, n)
	}
	for _, data := range []string{"", "not json", `{"builds":[]}`} {
		if out, n := skipDeleted(builds, []byte(data)); len(out) != 3 || n != 0 {
			t.Errorf("%q: got %d builds, %d skipped", data, len(out), n)
		}
	}
}
