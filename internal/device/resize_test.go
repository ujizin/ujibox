package device

import (
	"context"
	"image"
	"image/png"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

func TestSizeFit(t *testing.T) {
	cases := []struct {
		size         Size
		w, h         int
		wantW, wantH int
	}{
		{Size{}, 1080, 2400, 1080, 2400},
		{Size{Width: 540}, 1080, 2400, 540, 1200},
		{Size{Height: 600}, 1080, 2400, 270, 600},
		{Size{Width: 540, Height: 600}, 1080, 2400, 270, 600},
		{Size{Width: 540, Height: 2000}, 1080, 2400, 540, 1200},
		{Size{Width: 2160}, 1080, 2400, 2160, 4800},
	}
	for _, c := range cases {
		w, h := c.size.fit(c.w, c.h)
		if w != c.wantW || h != c.wantH {
			t.Errorf("%+v.fit(%d, %d) = %d×%d, want %d×%d", c.size, c.w, c.h, w, h, c.wantW, c.wantH)
		}
	}
}

func TestResizeImage(t *testing.T) {
	if _, err := exec.LookPath("sips"); err != nil {
		t.Skip("no sips")
	}
	file := filepath.Join(t.TempDir(), "shot.png")
	f, err := os.Create(file)
	if err != nil {
		t.Fatal(err)
	}
	if err := png.Encode(f, image.NewRGBA(image.Rect(0, 0, 100, 200))); err != nil {
		t.Fatal(err)
	}
	f.Close()

	if err := ResizeImage(context.Background(), file, Size{Width: 50}); err != nil {
		t.Fatal(err)
	}
	if w, h := pngSize(t, file); w != 50 || h != 100 {
		t.Errorf("size = %d×%d, want 50×100", w, h)
	}
}

func TestResizeVideo(t *testing.T) {
	ffmpeg, err := exec.LookPath("ffmpeg")
	if err != nil {
		t.Skip("no ffmpeg")
	}
	file := filepath.Join(t.TempDir(), "rec.mp4")
	if out, err := exec.Command(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc=size=1080x2400:duration=1",
		"-pix_fmt", "yuv420p", file).CombinedOutput(); err != nil {
		t.Fatalf("make the test video: %v: %s", err, out)
	}
	if err := ResizeVideo(context.Background(), ffmpeg, file, Size{Width: 541, Height: 600}); err != nil {
		t.Fatal(err)
	}
	out, err := exec.Command(filepath.Join(filepath.Dir(ffmpeg), "ffprobe"), "-v", "error", "-select_streams", "v:0",
		"-show_entries", "stream=width,height", "-of", "csv=p=0", file).Output()
	if err != nil {
		t.Skip("no ffprobe")
	}
	if got := strings.TrimSpace(string(out)); got != "270,600" {
		t.Errorf("size = %s, want 270,600", got)
	}
}

func pngSize(t *testing.T, file string) (int, int) {
	t.Helper()
	f, err := os.Open(file)
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	cfg, err := png.DecodeConfig(f)
	if err != nil {
		t.Fatal(err)
	}
	return cfg.Width, cfg.Height
}
