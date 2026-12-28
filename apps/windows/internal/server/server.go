package server

import (
	"archive/zip"
	"context"
	"crypto/sha1"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"io/fs"
	"mime"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"agpaylas/internal/config"
	"agpaylas/internal/discovery"
	"agpaylas/internal/picker"
)

type FileItem struct {
	Name         string `json:"name"`
	RelativePath string `json:"relativePath"`
	IsDir        bool   `json:"isDir"`
	Size         int64  `json:"size"`
	ModifiedAt   string `json:"modifiedAt"`
	MimeType     string `json:"mimeType"`
	Editable     bool   `json:"editable"`
}

type Server struct {
	store     *config.Store
	disc      *discovery.Manager
	httpPort  int
	webFS     fs.FS
	mux       *http.ServeMux
	sseMu     sync.Mutex
	sseClient map[chan struct{}]struct{}
}

func New(store *config.Store, disc *discovery.Manager, httpPort int, webFS fs.FS) *Server {
	s := &Server{
		store:     store,
		disc:      disc,
		httpPort:  httpPort,
		webFS:     webFS,
		mux:       http.NewServeMux(),
		sseClient: make(map[chan struct{}]struct{}),
	}
	s.routes()
	return s
}

func (s *Server) Handler() http.Handler {
	return s.mux
}

func (s *Server) routes() {
	// Shared peer protocol API (CORS enabled for LAN cross-device web dashboard)
	s.mux.HandleFunc("/api/info", s.withCORS(s.handleInfo))
	s.mux.HandleFunc("/api/peers/hello", s.withCORS(s.handleHello))
	s.mux.HandleFunc("/api/files", s.withCORS(s.handleFiles))
	s.mux.HandleFunc("/api/files/download", s.withCORS(s.handleDownload))
	s.mux.HandleFunc("/api/files/preview", s.withCORS(s.handlePreview))
	s.mux.HandleFunc("/api/files/content", s.withCORS(s.handleSaveContent))
	s.mux.HandleFunc("/api/files/upload", s.withCORS(s.handleUpload))
	s.mux.HandleFunc("/api/files/mkdir", s.withCORS(s.handleMkdir))
	s.mux.HandleFunc("/api/files/rename", s.withCORS(s.handleRename))
	s.mux.HandleFunc("/api/files/move", s.withCORS(s.handleMove))
	s.mux.HandleFunc("/api/download-zip", s.withCORS(s.handleDownloadZip))
	s.mux.HandleFunc("/api/events", s.withCORS(s.handleSSE))

	// Local-only management API (loopback strictly enforced)
	s.mux.HandleFunc("/api/local/status", s.localOnly(s.handleLocalStatus))
	s.mux.HandleFunc("/api/local/config", s.localOnly(s.handleLocalConfig))
	s.mux.HandleFunc("/api/local/pick-folder", s.localOnly(s.handleLocalPickFolder))
	s.mux.HandleFunc("/api/local/open-folder", s.localOnly(s.handleLocalOpenFolder))
	s.mux.HandleFunc("/api/local/peers/add", s.localOnly(s.handleLocalAddPeer))
	s.mux.HandleFunc("/api/local/peers/remove", s.localOnly(s.handleLocalRemovePeer))

	if s.webFS != nil {
		fileServer := http.FileServer(http.FS(s.webFS))
		s.mux.Handle("/", fileServer)
	}
}

func (s *Server) withCORS(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
		w.Header().Set("Access-Control-Allow-Headers", "Content-Type, Range")
		w.Header().Set("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		next(w, r)
	}
}

func (s *Server) localOnly(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		host, _, err := net.SplitHostPort(r.RemoteAddr)
		if err != nil {
			host = r.RemoteAddr
		}
		ip := net.ParseIP(strings.Trim(host, "[]"))
		if ip == nil || !ip.IsLoopback() {
			writeErr(w, http.StatusForbidden, "FORBIDDEN", "local access only")
			return
		}
		next(w, r)
	}
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, status int, code, msg string) {
	writeJSON(w, status, map[string]string{
		"code":  code,
		"error": msg,
	})
}

func (s *Server) notifyRefresh() {
	s.sseMu.Lock()
	for ch := range s.sseClient {
		select {
		case ch <- struct{}{}:
		default:
		}
	}
	s.sseMu.Unlock()
}

// StartFolderWatcher monitors the shared directory for external OS changes
// (e.g., files pasted or deleted in Windows Explorer) and pushes SSE refreshes.
func (s *Server) StartFolderWatcher(ctx context.Context) {
	go func() {
		lastSig := ""
		lastRoot := ""
		ticker := time.NewTicker(1500 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				root := s.store.Get().SharePath
				sig := dirSignature(root)
				if lastSig != "" && (root != lastRoot || sig != lastSig) {
					s.notifyRefresh()
				}
				lastRoot = root
				lastSig = sig
			}
		}
	}()
}

func dirSignature(dir string) string {
	h := sha1.New()
	count := 0
	const maxEntries = 2000
	_ = filepath.WalkDir(dir, func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if count >= maxEntries {
			return filepath.SkipAll
		}
		count++
		info, ierr := d.Info()
		if ierr != nil {
			return nil
		}
		rel, _ := filepath.Rel(dir, path)
		_, _ = fmt.Fprintf(h, "%s|%t|%d|%d\n", rel, d.IsDir(), info.Size(), info.ModTime().UnixNano())
		return nil
	})
	return hex.EncodeToString(h.Sum(nil))
}

func (s *Server) handleInfo(w http.ResponseWriter, r *http.Request) {
	cfg := s.store.Get()
	writeJSON(w, http.StatusOK, map[string]any{
		"app":        "agpaylas",
		"proto":      config.ProtocolVersion,
		"id":         cfg.DeviceID,
		"name":       cfg.Name,
		"platform":   config.PlatformName(),
		"httpPort":   s.httpPort,
		"shareLabel": s.store.ShareLabel(),
		"accessMode": cfg.AccessMode,
		"version":    config.Version,
		"shareReady": cfg.SharePath != "",
	})
}

func (s *Server) handleHello(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	var b discovery.Beacon
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<16)).Decode(&b); err == nil {
		if b.ID != "" && b.ID != s.store.Get().DeviceID && b.HTTPPort > 0 {
			host, _, _ := net.SplitHostPort(r.RemoteAddr)
			if host != "" {
				s.disc.RegisterPeer(b, strings.Trim(host, "[]"), false)
			}
		}
	}
	writeJSON(w, http.StatusOK, s.disc.LocalBeacon())
}

func (s *Server) handleLocalStatus(w http.ResponseWriter, r *http.Request) {
	cfg := s.store.Get()
	ips := discovery.LocalIPv4s()
	urls := make([]string, 0, len(ips))
	for _, ip := range ips {
		urls = append(urls, fmt.Sprintf("http://%s:%d", ip, s.httpPort))
	}
	if len(urls) == 0 {
		urls = append(urls, fmt.Sprintf("http://127.0.0.1:%d", s.httpPort))
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"local": map[string]any{
			"id":         cfg.DeviceID,
			"name":       cfg.Name,
			"platform":   config.PlatformName(),
			"httpPort":   s.httpPort,
			"sharePath":  cfg.SharePath,
			"shareLabel": s.store.ShareLabel(),
			"accessMode": cfg.AccessMode,
			"language":   cfg.Language,
			"version":    config.Version,
			"urls":       urls,
			"online":     true,
		},
		"peers": s.disc.List(),
	})
}

func (s *Server) handleLocalConfig(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	var req struct {
		Name       string            `json:"name"`
		AccessMode config.AccessMode `json:"accessMode"`
		Language   string            `json:"language"`
		SharePath  string            `json:"sharePath"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "BAD_REQUEST", err.Error())
		return
	}
	if req.SharePath != "" {
		info, err := os.Stat(req.SharePath)
		if err != nil || !info.IsDir() {
			writeErr(w, http.StatusBadRequest, "INVALID_FOLDER", "folder does not exist")
			return
		}
	}
	err := s.store.Update(func(c *config.Config) {
		if strings.TrimSpace(req.Name) != "" {
			c.Name = strings.TrimSpace(req.Name)
		}
		if req.AccessMode == config.ModeFull || req.AccessMode == config.ModeReadUpload || req.AccessMode == config.ModeReadOnly {
			c.AccessMode = req.AccessMode
		}
		if req.Language == "tr" || req.Language == "en" {
			c.Language = req.Language
		}
		if req.SharePath != "" {
			c.SharePath = filepath.Clean(req.SharePath)
		}
	})
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "SAVE_FAILED", err.Error())
		return
	}
	s.notifyRefresh()
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleLocalPickFolder(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	picked, err := picker.PickFolder(s.store.Get().SharePath)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "PICK_FAILED", err.Error())
		return
	}
	if picked != "" {
		_ = s.store.Update(func(c *config.Config) {
			c.SharePath = filepath.Clean(picked)
		})
		s.notifyRefresh()
	}
	writeJSON(w, http.StatusOK, map[string]string{"sharePath": picked})
}

func (s *Server) handleLocalOpenFolder(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	if err := picker.OpenFolder(s.store.Get().SharePath); err != nil {
		writeErr(w, http.StatusInternalServerError, "OPEN_FAILED", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleLocalAddPeer(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	var req struct {
		Address string `json:"address"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "BAD_REQUEST", err.Error())
		return
	}
	pv, err := s.disc.AddManual(req.Address)
	if err != nil {
		writeErr(w, http.StatusBadGateway, "PEER_UNREACHABLE", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, pv)
}

func (s *Server) handleLocalRemovePeer(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	var req struct {
		ID string `json:"id"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "BAD_REQUEST", err.Error())
		return
	}
	s.disc.RemovePeer(req.ID)
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) canUpload() bool {
	m := s.store.Get().AccessMode
	return m == config.ModeFull || m == config.ModeReadUpload
}

func (s *Server) canFullEdit() bool {
	return s.store.Get().AccessMode == config.ModeFull
}

func (s *Server) resolveSafe(rel string) (string, string, error) {
	root := filepath.Clean(s.store.Get().SharePath)
	evalRoot, err := filepath.EvalSymlinks(root)
	if err != nil {
		evalRoot = root
	}

	rel = strings.ReplaceAll(rel, "\\", "/")
	rel = strings.TrimSpace(rel)
	rel = strings.TrimPrefix(rel, "/")
	if rel != "" {
		if strings.HasPrefix(rel, "..") || strings.Contains("/"+rel+"/", "/../") || filepath.IsAbs(rel) {
			return "", "", fmt.Errorf("path traversal denied")
		}
		if len(rel) >= 2 && rel[1] == ':' {
			return "", "", fmt.Errorf("absolute path denied")
		}
	}

	cleanRel := filepath.ToSlash(filepath.Clean("/" + rel))
	cleanRel = strings.TrimPrefix(cleanRel, "/")
	if cleanRel == "." {
		cleanRel = ""
	}
	target := filepath.Join(root, filepath.FromSlash(cleanRel))
	if !isWithin(root, target) {
		return "", "", fmt.Errorf("path outside share root")
	}

	// Symlink escape guard on existing target or nearest existing parent
	check := target
	for {
		if eval, err := filepath.EvalSymlinks(check); err == nil {
			if !isWithin(evalRoot, eval) {
				return "", "", fmt.Errorf("symlink outside share root")
			}
			break
		}
		parent := filepath.Dir(check)
		if parent == check {
			break
		}
		check = parent
	}
	return target, cleanRel, nil
}

func isWithin(root, target string) bool {
	r := filepath.Clean(root)
	t := filepath.Clean(target)
	if runtime.GOOS == "windows" {
		r = strings.ToLower(r)
		t = strings.ToLower(t)
	}
	if t == r {
		return true
	}
	return strings.HasPrefix(t, r+string(filepath.Separator))
}

func detectMime(name string) string {
	ext := strings.ToLower(filepath.Ext(name))
	if m := mime.TypeByExtension(ext); m != "" {
		return m
	}
	switch ext {
	case ".md", ".txt", ".log", ".ini", ".cfg", ".conf", ".env", ".toml", ".yaml", ".yml", ".go", ".kt", ".java", ".py", ".ts", ".tsx", ".jsx", ".rs", ".c", ".cpp", ".h", ".sql", ".sh", ".ps1", ".bat", ".gitignore":
		return "text/plain; charset=utf-8"
	case ".mkv":
		return "video/x-matroska"
	case ".mp4":
		return "video/mp4"
	case ".webm":
		return "video/webm"
	case ".mp3":
		return "audio/mpeg"
	case ".flac":
		return "audio/flac"
	default:
		return "application/octet-stream"
	}
}

func isEditableFile(name string, size int64) bool {
	if size > 5*1024*1024 {
		return false
	}
	ext := strings.ToLower(filepath.Ext(name))
	switch ext {
	case ".txt", ".md", ".json", ".xml", ".csv", ".tsv", ".ini", ".cfg", ".conf", ".log",
		".yaml", ".yml", ".toml", ".html", ".htm", ".css", ".js", ".mjs", ".ts", ".tsx",
		".jsx", ".go", ".py", ".kt", ".java", ".cs", ".c", ".cpp", ".h", ".rs", ".sql",
		".sh", ".bat", ".ps1", ".svg", ".properties", ".gradle":
		return true
	default:
		return false
	}
}

func validateName(name string) bool {
	name = strings.TrimSpace(name)
	if name == "" || name == "." || name == ".." {
		return false
	}
	if strings.ContainsAny(name, `/\:*?"<>|`) {
		return false
	}
	return true
}

func (s *Server) handleFiles(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		s.handleList(w, r)
	case http.MethodDelete:
		s.handleDelete(w, r)
	default:
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "GET or DELETE required")
	}
}

func (s *Server) handleList(w http.ResponseWriter, r *http.Request) {
	target, cleanRel, err := s.resolveSafe(r.URL.Query().Get("path"))
	if err != nil {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", err.Error())
		return
	}
	entries, err := os.ReadDir(target)
	if err != nil {
		writeErr(w, http.StatusNotFound, "NOT_FOUND", err.Error())
		return
	}
	items := make([]FileItem, 0, len(entries))
	for _, e := range entries {
		info, err := e.Info()
		if err != nil {
			continue
		}
		rel := e.Name()
		if cleanRel != "" {
			rel = cleanRel + "/" + e.Name()
		}
		mt := ""
		editable := false
		if !e.IsDir() {
			mt = detectMime(e.Name())
			editable = isEditableFile(e.Name(), info.Size())
		}
		items = append(items, FileItem{
			Name:         e.Name(),
			RelativePath: rel,
			IsDir:        e.IsDir(),
			Size:         info.Size(),
			ModifiedAt:   info.ModTime().UTC().Format(time.RFC3339Nano),
			MimeType:     mt,
			Editable:     editable,
		})
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"path":  cleanRel,
		"items": items,
	})
}

func (s *Server) handleDownload(w http.ResponseWriter, r *http.Request) {
	target, _, err := s.resolveSafe(r.URL.Query().Get("path"))
	if err != nil {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", err.Error())
		return
	}
	f, err := os.Open(target)
	if err != nil {
		writeErr(w, http.StatusNotFound, "NOT_FOUND", err.Error())
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil || info.IsDir() {
		writeErr(w, http.StatusBadRequest, "IS_DIR", "cannot download directory here")
		return
	}
	w.Header().Set("Content-Type", detectMime(info.Name()))
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s"`, strings.ReplaceAll(info.Name(), `"`, "")))
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}

func (s *Server) handlePreview(w http.ResponseWriter, r *http.Request) {
	target, _, err := s.resolveSafe(r.URL.Query().Get("path"))
	if err != nil {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", err.Error())
		return
	}
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		writeErr(w, http.StatusNotFound, "NOT_FOUND", "file not found")
		return
	}
	if info.Size() > 5*1024*1024 {
		writeErr(w, http.StatusRequestEntityTooLarge, "TOO_LARGE", "file exceeds 5 MB editor limit")
		return
	}
	data, err := os.ReadFile(target)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "READ_FAILED", err.Error())
		return
	}
	if !utf8.Valid(data) {
		writeErr(w, http.StatusUnsupportedMediaType, "BINARY_FILE", "file is not UTF-8 text")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"name":       info.Name(),
		"size":       info.Size(),
		"modifiedAt": info.ModTime().UTC().Format(time.RFC3339Nano),
		"mimeType":   detectMime(info.Name()),
		"content":    string(data),
	})
}

func (s *Server) handleSaveContent(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPut {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "PUT required")
		return
	}
	if !s.canFullEdit() {
		writeErr(w, http.StatusForbidden, "READ_ONLY", "editing is disabled on this device")
		return
	}
	target, _, err := s.resolveSafe(r.URL.Query().Get("path"))
	if err != nil {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", err.Error())
		return
	}
	var req struct {
		Content       string `json:"content"`
		ExpectedMtime string `json:"expectedMtime"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 10<<20)).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "BAD_REQUEST", err.Error())
		return
	}
	if info, err := os.Stat(target); err == nil {
		if info.IsDir() {
			writeErr(w, http.StatusBadRequest, "IS_DIR", "target is a directory")
			return
		}
		if req.ExpectedMtime != "" {
			actual := info.ModTime().UTC().Format(time.RFC3339Nano)
			if actual != req.ExpectedMtime {
				writeErr(w, http.StatusConflict, "CONFLICT", "file was modified on another device")
				return
			}
		}
	}
	tmp := target + ".agpaylas.tmp"
	if err := os.WriteFile(tmp, []byte(req.Content), 0o644); err != nil {
		writeErr(w, http.StatusInternalServerError, "WRITE_FAILED", err.Error())
		return
	}
	if err := os.Rename(tmp, target); err != nil {
		_ = os.Remove(tmp)
		writeErr(w, http.StatusInternalServerError, "WRITE_FAILED", err.Error())
		return
	}
	info, _ := os.Stat(target)
	mtime := ""
	if info != nil {
		mtime = info.ModTime().UTC().Format(time.RFC3339Nano)
	}
	s.notifyRefresh()
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "modifiedAt": mtime})
}

func uniqueFilePath(dir, name string) string {
	dst := filepath.Join(dir, name)
	if _, err := os.Stat(dst); os.IsNotExist(err) {
		return dst
	}
	ext := filepath.Ext(name)
	stem := strings.TrimSuffix(name, ext)
	for i := 1; i < 10000; i++ {
		cand := filepath.Join(dir, fmt.Sprintf("%s (%d)%s", stem, i, ext))
		if _, err := os.Stat(cand); os.IsNotExist(err) {
			return cand
		}
	}
	return dst
}

func (s *Server) handleUpload(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	if !s.canUpload() {
		writeErr(w, http.StatusForbidden, "READ_ONLY", "uploading is disabled on this device")
		return
	}
	dir, _, err := s.resolveSafe(r.URL.Query().Get("path"))
	if err != nil {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", err.Error())
		return
	}
	if info, err := os.Stat(dir); err != nil || !info.IsDir() {
		writeErr(w, http.StatusNotFound, "NOT_FOUND", "target folder not found")
		return
	}
	conflict := r.URL.Query().Get("conflict")
	if conflict == "" {
		conflict = "rename"
	}

	mr, err := r.MultipartReader()
	if err != nil {
		writeErr(w, http.StatusBadRequest, "BAD_MULTIPART", err.Error())
		return
	}
	saved := make([]string, 0)
	for {
		part, err := mr.NextPart()
		if err == io.EOF {
			break
		}
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "UPLOAD_FAILED", err.Error())
			return
		}
		if part.FormName() != "file" {
			_ = part.Close()
			continue
		}
		name := filepath.Base(strings.ReplaceAll(part.FileName(), "\\", "/"))
		if !validateName(name) {
			_ = part.Close()
			continue
		}
		dst := filepath.Join(dir, name)
		if _, err := os.Stat(dst); err == nil {
			if conflict == "skip" {
				_ = part.Close()
				continue
			}
			if conflict == "rename" {
				dst = uniqueFilePath(dir, name)
			}
		}
		tmp := dst + ".agpaylas.part"
		out, err := os.Create(tmp)
		if err != nil {
			_ = part.Close()
			writeErr(w, http.StatusInternalServerError, "CREATE_FAILED", err.Error())
			return
		}
		_, copyErr := io.Copy(out, part)
		_ = out.Close()
		_ = part.Close()
		if copyErr != nil {
			_ = os.Remove(tmp)
			writeErr(w, http.StatusInternalServerError, "WRITE_FAILED", copyErr.Error())
			return
		}
		if err := os.Rename(tmp, dst); err != nil {
			_ = os.Remove(tmp)
			writeErr(w, http.StatusInternalServerError, "RENAME_FAILED", err.Error())
			return
		}
		saved = append(saved, filepath.Base(dst))
	}
	s.notifyRefresh()
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "files": saved})
}

func (s *Server) handleMkdir(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	if !s.canUpload() {
		writeErr(w, http.StatusForbidden, "READ_ONLY", "creating folders is disabled on this device")
		return
	}
	var req struct {
		Path string `json:"path"`
		Name string `json:"name"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "BAD_REQUEST", err.Error())
		return
	}
	if !validateName(req.Name) {
		writeErr(w, http.StatusBadRequest, "INVALID_NAME", "invalid folder name")
		return
	}
	parent, _, err := s.resolveSafe(req.Path)
	if err != nil {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", err.Error())
		return
	}
	dst := filepath.Join(parent, strings.TrimSpace(req.Name))
	if !isWithin(s.store.Get().SharePath, dst) {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", "path outside root")
		return
	}
	if err := os.MkdirAll(dst, 0o755); err != nil {
		writeErr(w, http.StatusInternalServerError, "MKDIR_FAILED", err.Error())
		return
	}
	s.notifyRefresh()
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleRename(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	if !s.canFullEdit() {
		writeErr(w, http.StatusForbidden, "READ_ONLY", "renaming is disabled on this device")
		return
	}
	var req struct {
		Path    string `json:"path"`
		NewName string `json:"newName"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "BAD_REQUEST", err.Error())
		return
	}
	if !validateName(req.NewName) {
		writeErr(w, http.StatusBadRequest, "INVALID_NAME", "invalid name")
		return
	}
	src, cleanRel, err := s.resolveSafe(req.Path)
	if err != nil || cleanRel == "" {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", "cannot rename root or invalid path")
		return
	}
	dst := filepath.Join(filepath.Dir(src), strings.TrimSpace(req.NewName))
	if !isWithin(s.store.Get().SharePath, dst) {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", "target outside root")
		return
	}
	if err := os.Rename(src, dst); err != nil {
		writeErr(w, http.StatusInternalServerError, "RENAME_FAILED", err.Error())
		return
	}
	s.notifyRefresh()
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleMove(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "POST required")
		return
	}
	if !s.canFullEdit() {
		writeErr(w, http.StatusForbidden, "READ_ONLY", "moving is disabled on this device")
		return
	}
	var req struct {
		SourcePath string `json:"sourcePath"`
		TargetDir  string `json:"targetDir"`
		Copy       bool   `json:"copy"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "BAD_REQUEST", err.Error())
		return
	}
	src, cleanSrc, err := s.resolveSafe(req.SourcePath)
	if err != nil || cleanSrc == "" {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", "invalid source path")
		return
	}
	dstDir, _, err := s.resolveSafe(req.TargetDir)
	if err != nil {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", "invalid target directory")
		return
	}
	dst := filepath.Join(dstDir, filepath.Base(src))
	if req.Copy {
		if err := copyPath(src, dst); err != nil {
			writeErr(w, http.StatusInternalServerError, "COPY_FAILED", err.Error())
			return
		}
	} else {
		if err := os.Rename(src, dst); err != nil {
			writeErr(w, http.StatusInternalServerError, "MOVE_FAILED", err.Error())
			return
		}
	}
	s.notifyRefresh()
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func copyPath(src, dst string) error {
	info, err := os.Stat(src)
	if err != nil {
		return err
	}
	if info.IsDir() {
		if err := os.MkdirAll(dst, 0o755); err != nil {
			return err
		}
		entries, err := os.ReadDir(src)
		if err != nil {
			return err
		}
		for _, e := range entries {
			if err := copyPath(filepath.Join(src, e.Name()), filepath.Join(dst, e.Name())); err != nil {
				return err
			}
		}
		return nil
	}
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	defer out.Close()
	_, err = io.Copy(out, in)
	return err
}

func (s *Server) handleDelete(w http.ResponseWriter, r *http.Request) {
	if !s.canFullEdit() {
		writeErr(w, http.StatusForbidden, "READ_ONLY", "deleting is disabled on this device")
		return
	}
	target, cleanRel, err := s.resolveSafe(r.URL.Query().Get("path"))
	if err != nil || cleanRel == "" {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", "cannot delete root or invalid path")
		return
	}
	if err := os.RemoveAll(target); err != nil {
		writeErr(w, http.StatusInternalServerError, "DELETE_FAILED", err.Error())
		return
	}
	s.notifyRefresh()
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleDownloadZip(w http.ResponseWriter, r *http.Request) {
	target, cleanRel, err := s.resolveSafe(r.URL.Query().Get("path"))
	if err != nil {
		writeErr(w, http.StatusForbidden, "FORBIDDEN", err.Error())
		return
	}
	info, err := os.Stat(target)
	if err != nil {
		writeErr(w, http.StatusNotFound, "NOT_FOUND", err.Error())
		return
	}
	name := info.Name()
	if cleanRel == "" {
		name = s.store.ShareLabel()
	}
	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s.zip"`, strings.ReplaceAll(name, `"`, "")))
	zw := zip.NewWriter(w)
	defer zw.Close()

	_ = filepath.Walk(target, func(path string, fi os.FileInfo, walkErr error) error {
		if walkErr != nil || fi.IsDir() {
			return nil
		}
		rel, err := filepath.Rel(target, path)
		if err != nil {
			return nil
		}
		zf, err := zw.Create(filepath.ToSlash(rel))
		if err != nil {
			return nil
		}
		f, err := os.Open(path)
		if err != nil {
			return nil
		}
		defer f.Close()
		_, _ = io.Copy(zf, f)
		return nil
	})
}

func (s *Server) handleSSE(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeErr(w, http.StatusInternalServerError, "NO_STREAM", "streaming unsupported")
		return
	}
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")

	ch := make(chan struct{}, 2)
	s.sseMu.Lock()
	s.sseClient[ch] = struct{}{}
	s.sseMu.Unlock()
	defer func() {
		s.sseMu.Lock()
		delete(s.sseClient, ch)
		s.sseMu.Unlock()
	}()

	_, _ = fmt.Fprintf(w, ": connected\n\n")
	flusher.Flush()

	keepAlive := time.NewTicker(25 * time.Second)
	defer keepAlive.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-ch:
			_, _ = fmt.Fprintf(w, "event: refresh\ndata: now\n\n")
			flusher.Flush()
		case <-keepAlive.C:
			_, _ = fmt.Fprintf(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}
