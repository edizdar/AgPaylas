package server

import (
	"archive/zip"
	"bytes"
	"encoding/json"
	"io"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"agpaylas/internal/config"
	"agpaylas/internal/discovery"
)

func setupTestServer(t *testing.T) (*Server, string, *config.Store) {
	t.Helper()
	tmp := t.TempDir()
	share := filepath.Join(tmp, "shared")
	if err := os.MkdirAll(share, 0o755); err != nil {
		t.Fatal(err)
	}
	store, err := config.Load(filepath.Join(tmp, "config.json"))
	if err != nil {
		t.Fatal(err)
	}
	_ = store.Update(func(c *config.Config) {
		c.SharePath = share
		c.Name = "Test-PC"
		c.AccessMode = config.ModeFull
	})
	disc := discovery.NewManager(store, 45455)
	return New(store, disc, 45455, nil), share, store
}

func TestAutoPairHelloAndInfo(t *testing.T) {
	srv, _, _ := setupTestServer(t)
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

	resp, err := http.Get(ts.URL + "/api/info")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("expected 200, got %d", resp.StatusCode)
	}
	var info map[string]any
	if err := json.NewDecoder(resp.Body).Decode(&info); err != nil {
		t.Fatal(err)
	}
	if info["name"] != "Test-PC" {
		t.Fatalf("unexpected name: %v", info["name"])
	}

	// Simulate Android TV auto-pairing hello
	hello := discovery.Beacon{
		App:        "agpaylas",
		Proto:      1,
		ID:         "tv-uuid-1234",
		Name:       "Salon-TV",
		Platform:   "android_tv",
		HTTPPort:   45455,
		ShareLabel: "Movies",
		AccessMode: config.ModeFull,
		Version:    "1.0.0",
	}
	b, _ := json.Marshal(hello)
	hResp, err := http.Post(ts.URL+"/api/peers/hello", "application/json", bytes.NewReader(b))
	if err != nil {
		t.Fatal(err)
	}
	defer hResp.Body.Close()
	if hResp.StatusCode != 200 {
		t.Fatalf("hello failed: %d", hResp.StatusCode)
	}

	peers := srv.disc.List()
	if len(peers) != 1 || peers[0].Name != "Salon-TV" || !peers[0].Online {
		t.Fatalf("expected Salon-TV to be auto-paired and online, got %+v", peers)
	}
}

func TestFileCRUDConflictRangeZipAndSecurity(t *testing.T) {
	srv, share, store := setupTestServer(t)
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

	// 1. Path traversal rejected
	res, err := http.Get(ts.URL + "/api/files?path=../secret")
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()
	if res.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for traversal, got %d", res.StatusCode)
	}

	// 2. Mkdir
	res, err = http.Post(ts.URL+"/api/files/mkdir", "application/json", strings.NewReader(`{"path":"","name":"docs"}`))
	if err != nil || res.StatusCode != 200 {
		t.Fatalf("mkdir failed: %v %v", res, err)
	}
	res.Body.Close()

	// 3. Upload file
	var buf bytes.Buffer
	mw := multipart.NewWriter(&buf)
	fw, _ := mw.CreateFormFile("file", "hello.txt")
	content := "Merhaba AgPaylas 0123456789"
	_, _ = fw.Write([]byte(content))
	_ = mw.Close()

	res, err = http.Post(ts.URL+"/api/files/upload?path=docs", mw.FormDataContentType(), &buf)
	if err != nil || res.StatusCode != 200 {
		t.Fatalf("upload failed: %v %v", res, err)
	}
	res.Body.Close()

	// 4. Download byte-for-byte & Range request
	req, _ := http.NewRequest("GET", ts.URL+"/api/files/download?path=docs/hello.txt", nil)
	req.Header.Set("Range", "bytes=0-6")
	res, err = http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	partBytes, _ := io.ReadAll(res.Body)
	res.Body.Close()
	if res.StatusCode != http.StatusPartialContent || string(partBytes) != "Merhaba" {
		t.Fatalf("range download mismatch: %d %q", res.StatusCode, string(partBytes))
	}

	// 5. Preview & Edit & Conflict check
	res, err = http.Get(ts.URL + "/api/files/preview?path=docs/hello.txt")
	if err != nil || res.StatusCode != 200 {
		t.Fatalf("preview failed: %v", err)
	}
	var pv struct {
		Content    string `json:"content"`
		ModifiedAt string `json:"modifiedAt"`
	}
	_ = json.NewDecoder(res.Body).Decode(&pv)
	res.Body.Close()
	if pv.Content != content {
		t.Fatalf("unexpected preview content: %q", pv.Content)
	}

	// Wrong mtime => 409 conflict
	putBody, _ := json.Marshal(map[string]string{"content": "bad", "expectedMtime": "2000-01-01T00:00:00Z"})
	req, _ = http.NewRequest(http.MethodPut, ts.URL+"/api/files/content?path=docs/hello.txt", bytes.NewReader(putBody))
	res, err = http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()
	if res.StatusCode != http.StatusConflict {
		t.Fatalf("expected 409 conflict, got %d", res.StatusCode)
	}

	// Correct mtime => 200 saved
	putBody, _ = json.Marshal(map[string]string{"content": "Updated content", "expectedMtime": pv.ModifiedAt})
	req, _ = http.NewRequest(http.MethodPut, ts.URL+"/api/files/content?path=docs/hello.txt", bytes.NewReader(putBody))
	res, err = http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()
	if res.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 save, got %d", res.StatusCode)
	}

	// 6. Rename
	res, err = http.Post(ts.URL+"/api/files/rename", "application/json", strings.NewReader(`{"path":"docs/hello.txt","newName":"renamed.txt"}`))
	if err != nil || res.StatusCode != 200 {
		t.Fatalf("rename failed: %v", err)
	}
	res.Body.Close()

	// 7. Download ZIP
	res, err = http.Get(ts.URL + "/api/download-zip?path=docs")
	if err != nil || res.StatusCode != 200 {
		t.Fatalf("zip failed: %v", err)
	}
	zipData, _ := io.ReadAll(res.Body)
	res.Body.Close()
	zr, err := zip.NewReader(bytes.NewReader(zipData), int64(len(zipData)))
	if err != nil || len(zr.File) != 1 || zr.File[0].Name != "renamed.txt" {
		t.Fatalf("unexpected zip contents: %v", err)
	}

	// 8. Read-only blocks mutations
	_ = store.Update(func(c *config.Config) { c.AccessMode = config.ModeReadOnly })
	req, _ = http.NewRequest(http.MethodDelete, ts.URL+"/api/files?path=docs/renamed.txt", nil)
	res, err = http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()
	if res.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 in read_only mode, got %d", res.StatusCode)
	}

	// 9. Restore full and delete
	_ = store.Update(func(c *config.Config) { c.AccessMode = config.ModeFull })
	req, _ = http.NewRequest(http.MethodDelete, ts.URL+"/api/files?path=docs/renamed.txt", nil)
	res, err = http.DefaultClient.Do(req)
	if err != nil || res.StatusCode != 200 {
		t.Fatalf("delete failed: %v", err)
	}
	res.Body.Close()

	if _, err := os.Stat(filepath.Join(share, "docs", "renamed.txt")); !os.IsNotExist(err) {
		t.Fatal("file should be deleted")
	}
}
