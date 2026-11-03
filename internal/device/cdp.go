package device

import (
	"bufio"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// A web screenshot comes from Chrome through the DevTools protocol. Chrome
// draws the page itself, so the terminal needs no Screen Recording
// permission, and the window can be behind other windows.

// devToolsPort reads the port that Chrome wrote into its profile. Chrome
// writes the file when it starts with --remote-debugging-port=0.
func devToolsPort(profile string) (int, error) {
	data, err := os.ReadFile(filepath.Join(profile, "DevToolsActivePort"))
	if err != nil {
		return 0, errors.New("the Chrome window has no DevTools port; stop `uji launch web` with Ctrl-C and run it again")
	}
	line, _, _ := strings.Cut(string(data), "\n")
	port, err := strconv.Atoi(strings.TrimSpace(line))
	if err != nil || port <= 0 {
		return 0, fmt.Errorf("bad DevToolsActivePort in %s", profile)
	}
	return port, nil
}

// pageTarget returns the DevTools WebSocket URL of the page at pageURL.
func pageTarget(ctx context.Context, port int, pageURL string) (string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, fmt.Sprintf("http://127.0.0.1:%d/json/list", port), nil)
	if err != nil {
		return "", err
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return "", fmt.Errorf("reach Chrome DevTools: %w", err)
	}
	defer resp.Body.Close()
	var targets []struct {
		Type  string `json:"type"`
		URL   string `json:"url"`
		WSURL string `json:"webSocketDebuggerUrl"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&targets); err != nil {
		return "", fmt.Errorf("read Chrome DevTools targets: %w", err)
	}
	first := ""
	for _, t := range targets {
		if t.Type != "page" || t.WSURL == "" {
			continue
		}
		if pageURL != "" && strings.HasPrefix(t.URL, pageURL) {
			return t.WSURL, nil
		}
		if first == "" {
			first = t.WSURL
		}
	}
	if first == "" {
		return "", errors.New("the Chrome window has no page open")
	}
	return first, nil
}

// screenshotWeb asks the Chrome page of a launched web app for a PNG.
func screenshotWeb(ctx context.Context, l Launched, file string) error {
	ctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	port, err := devToolsPort(l.Profile)
	if err != nil {
		return err
	}
	ws, err := pageTarget(ctx, port, l.URL)
	if err != nil {
		return err
	}
	var res struct {
		Data string `json:"data"`
	}
	if err := cdpCall(ctx, ws, "Page.captureScreenshot", map[string]any{"format": "png"}, &res); err != nil {
		return fmt.Errorf("Chrome screenshot: %w", err)
	}
	png, err := base64.StdEncoding.DecodeString(res.Data)
	if err != nil || len(png) == 0 {
		return errors.New("Chrome sent no image")
	}
	return os.WriteFile(file, png, 0o644)
}

// cdpCall sends one DevTools command over a WebSocket and reads its result.
func cdpCall(ctx context.Context, wsURL, method string, params any, result any) error {
	conn, err := wsDial(ctx, wsURL)
	if err != nil {
		return err
	}
	defer conn.Close()
	if dl, ok := ctx.Deadline(); ok {
		conn.SetDeadline(dl)
	}
	msg, err := json.Marshal(map[string]any{"id": 1, "method": method, "params": params})
	if err != nil {
		return err
	}
	if err := conn.writeText(msg); err != nil {
		return err
	}
	for {
		data, err := conn.readMessage()
		if err != nil {
			return err
		}
		var reply struct {
			ID     int             `json:"id"`
			Result json.RawMessage `json:"result"`
			Error  *struct {
				Message string `json:"message"`
			} `json:"error"`
		}
		if json.Unmarshal(data, &reply) != nil || reply.ID != 1 {
			continue // an event, not the reply
		}
		if reply.Error != nil {
			return errors.New(reply.Error.Message)
		}
		return json.Unmarshal(reply.Result, result)
	}
}

// wsConn is the client side of a WebSocket (RFC 6455), with only what one
// DevTools call needs.
type wsConn struct {
	net.Conn
	r *bufio.Reader
}

func wsDial(ctx context.Context, rawURL string) (*wsConn, error) {
	u, err := url.Parse(rawURL)
	if err != nil || u.Scheme != "ws" {
		return nil, fmt.Errorf("bad DevTools URL %q", rawURL)
	}
	var d net.Dialer
	c, err := d.DialContext(ctx, "tcp", u.Host)
	if err != nil {
		return nil, err
	}
	key := make([]byte, 16)
	rand.Read(key)
	fmt.Fprintf(c, "GET %s HTTP/1.1\r\nHost: %s\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n",
		u.RequestURI(), u.Host, base64.StdEncoding.EncodeToString(key))
	r := bufio.NewReader(c)
	resp, err := http.ReadResponse(r, nil)
	if err != nil {
		c.Close()
		return nil, err
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusSwitchingProtocols {
		c.Close()
		return nil, fmt.Errorf("DevTools WebSocket: %s", resp.Status)
	}
	return &wsConn{Conn: c, r: r}, nil
}

func (c *wsConn) writeText(payload []byte) error {
	// A client masks each frame.
	frame := []byte{0x81} // FIN, text
	n := len(payload)
	switch {
	case n < 126:
		frame = append(frame, 0x80|byte(n))
	case n <= 0xffff:
		frame = append(frame, 0x80|126, byte(n>>8), byte(n))
	default:
		frame = append(frame, 0x80|127)
		frame = binary.BigEndian.AppendUint64(frame, uint64(n))
	}
	mask := make([]byte, 4)
	rand.Read(mask)
	frame = append(frame, mask...)
	for i, b := range payload {
		frame = append(frame, b^mask[i%4])
	}
	_, err := c.Write(frame)
	return err
}

// readMessage returns the next text or binary message, joined from its
// fragments. It skips control frames, and fails on a close.
func (c *wsConn) readMessage() ([]byte, error) {
	var msg []byte
	for {
		head := make([]byte, 2)
		if _, err := io.ReadFull(c.r, head); err != nil {
			return nil, err
		}
		fin, op := head[0]&0x80 != 0, head[0]&0x0f
		n := uint64(head[1] & 0x7f)
		switch n {
		case 126:
			b := make([]byte, 2)
			if _, err := io.ReadFull(c.r, b); err != nil {
				return nil, err
			}
			n = uint64(binary.BigEndian.Uint16(b))
		case 127:
			b := make([]byte, 8)
			if _, err := io.ReadFull(c.r, b); err != nil {
				return nil, err
			}
			n = binary.BigEndian.Uint64(b)
		}
		if n > 256<<20 {
			return nil, errors.New("DevTools message too large")
		}
		var mask []byte
		if head[1]&0x80 != 0 {
			mask = make([]byte, 4)
			if _, err := io.ReadFull(c.r, mask); err != nil {
				return nil, err
			}
		}
		payload := make([]byte, n)
		if _, err := io.ReadFull(c.r, payload); err != nil {
			return nil, err
		}
		if mask != nil {
			for i := range payload {
				payload[i] ^= mask[i%4]
			}
		}
		switch op {
		case 0x8: // close
			return nil, errors.New("Chrome closed the DevTools connection")
		case 0x9, 0xa: // ping, pong
			continue
		}
		msg = append(msg, payload...)
		if fin {
			return msg, nil
		}
	}
}
