package device

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestDevToolsPort(t *testing.T) {
	dir := t.TempDir()
	if _, err := devToolsPort(dir); err == nil {
		t.Fatal("no file: want an error")
	}
	os.WriteFile(filepath.Join(dir, "DevToolsActivePort"), []byte("54321\n/devtools/browser/x\n"), 0o644)
	if p, err := devToolsPort(dir); err != nil || p != 54321 {
		t.Fatalf("got %d, %v", p, err)
	}
}

// fakeChrome serves /json/list and answers one DevTools call on a WebSocket.
func fakeChrome(t *testing.T, png []byte) *httptest.Server {
	var srv *httptest.Server
	srv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		host := strings.TrimPrefix(srv.URL, "http://")
		if r.URL.Path == "/json/list" {
			fmt.Fprintf(w, `[{"type":"service_worker","url":"http://localhost:1/","webSocketDebuggerUrl":"ws://%s/sw"},
				{"type":"page","url":"http://localhost:1/","webSocketDebuggerUrl":"ws://%s/page"}]`, host, host)
			return
		}
		conn, rw, err := w.(http.Hijacker).Hijack()
		if err != nil {
			t.Error(err)
			return
		}
		defer conn.Close()
		rw.WriteString("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n")
		rw.Flush()
		c := &wsConn{Conn: conn, r: rw.Reader}
		req, err := c.readMessage()
		if err != nil {
			t.Error(err)
			return
		}
		var call struct {
			ID     int    `json:"id"`
			Method string `json:"method"`
		}
		json.Unmarshal(req, &call)
		if call.Method != "Page.captureScreenshot" {
			t.Errorf("method %q", call.Method)
		}
		// An event first, then a reply larger than 64 KiB, unmasked like a server's.
		writeServerFrame(rw.Writer, []byte(`{"method":"Page.frameNavigated","params":{}}`))
		reply, _ := json.Marshal(map[string]any{"id": call.ID, "result": map[string]string{"data": base64.StdEncoding.EncodeToString(png)}})
		writeServerFrame(rw.Writer, reply)
		rw.Flush()
	}))
	return srv
}

func writeServerFrame(w io.Writer, p []byte) {
	head := []byte{0x81}
	switch n := len(p); {
	case n < 126:
		head = append(head, byte(n))
	case n <= 0xffff:
		head = append(head, 126, byte(n>>8), byte(n))
	default:
		head = append(head, 127, 0, 0, 0, 0, byte(n>>24), byte(n>>16), byte(n>>8), byte(n))
	}
	w.Write(head)
	w.Write(p)
}

func TestScreenshotWeb(t *testing.T) {
	png := []byte(strings.Repeat("png!", 40000))
	srv := fakeChrome(t, png)
	defer srv.Close()
	profile := t.TempDir()
	_, port, _ := net.SplitHostPort(strings.TrimPrefix(srv.URL, "http://"))
	os.WriteFile(filepath.Join(profile, "DevToolsActivePort"), []byte(port+"\n"), 0o644)

	file := filepath.Join(t.TempDir(), "shot.png")
	l := Launched{Platform: "web", URL: "http://localhost:1/", Profile: profile}
	if err := screenshotWeb(context.Background(), l, file); err != nil {
		t.Fatal(err)
	}
	got, _ := os.ReadFile(file)
	if string(got) != string(png) {
		t.Fatalf("got %d bytes, want %d", len(got), len(png))
	}
}
