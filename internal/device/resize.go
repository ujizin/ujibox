package device

import (
	"context"
	"fmt"
	"image"
	_ "image/png"
	"math"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
)

// Size is the largest output size of a screenshot or a recording. A zero
// value has no limit. With one value, the other follows the ratio of the
// screen. With both, the image fits in the box and keeps its ratio.
type Size struct {
	Width, Height int
}

func (s Size) IsZero() bool { return s.Width <= 0 && s.Height <= 0 }

// fit returns the size of a w×h image scaled to s.
func (s Size) fit(w, h int) (int, int) {
	if w <= 0 || h <= 0 || s.IsZero() {
		return w, h
	}
	scale := math.Inf(1)
	if s.Width > 0 {
		scale = float64(s.Width) / float64(w)
	}
	if s.Height > 0 {
		scale = math.Min(scale, float64(s.Height)/float64(h))
	}
	return max(1, int(math.Round(float64(w)*scale))), max(1, int(math.Round(float64(h)*scale)))
}

// ResizeImage scales the PNG in file to s, with sips.
func ResizeImage(ctx context.Context, file string, s Size) error {
	if s.IsZero() {
		return nil
	}
	f, err := os.Open(file)
	if err != nil {
		return err
	}
	cfg, _, err := image.DecodeConfig(f)
	f.Close()
	if err != nil {
		return fmt.Errorf("read the screenshot size: %w", err)
	}
	w, h := s.fit(cfg.Width, cfg.Height)
	if w == cfg.Width && h == cfg.Height {
		return nil
	}
	out, err := exec.CommandContext(ctx, "sips", "-z", strconv.Itoa(h), strconv.Itoa(w), file).CombinedOutput()
	if err != nil {
		return fmt.Errorf("sips: %s", lastLine(strings.TrimSpace(string(out))))
	}
	return nil
}

// ResizeVideo scales the movie in file to s, with ffmpeg. H.264 needs even
// dimensions, so ffmpeg rounds each one to a multiple of 2.
func ResizeVideo(ctx context.Context, ffmpeg, file string, s Size) error {
	if s.IsZero() {
		return nil
	}
	if ffmpeg == "" {
		return fmt.Errorf("ffmpeg not found: `brew install ffmpeg` to resize recordings")
	}
	w, h := s.Width, s.Height
	scale := fmt.Sprintf("scale=w=%d:h=%d:force_original_aspect_ratio=decrease:force_divisible_by=2", w, h)
	switch {
	case h <= 0:
		scale = fmt.Sprintf("scale=w=%d:h=-2", w)
	case w <= 0:
		scale = fmt.Sprintf("scale=w=-2:h=%d", h)
	}
	tmp := filepath.Join(filepath.Dir(file), ".uji-resize-"+filepath.Base(file))
	defer os.Remove(tmp)
	cmd := exec.CommandContext(ctx, ffmpeg, "-y", "-v", "error", "-i", file,
		"-map", "0", "-vf", scale, "-c:v", "libx264", "-crf", "18", "-pix_fmt", "yuv420p",
		"-c:a", "copy", "-movflags", "+faststart", tmp)
	if out, err := cmd.CombinedOutput(); err != nil {
		return fmt.Errorf("ffmpeg: %s", lastLine(strings.TrimSpace(string(out))))
	}
	return os.Rename(tmp, file)
}
