package config

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"sync"
	"time"
)

const (
	AppName         = "AğPaylaş"
	Version         = "1.0.2"
	ProtocolVersion = 1
	DefaultHTTPPort = 45455
	DiscoveryPort   = 45454
)

func PlatformName() string {
	switch runtime.GOOS {
	case "darwin":
		return "macos"
	case "linux":
		return "linux"
	case "windows":
		return "windows"
	default:
		return runtime.GOOS
	}
}

type AccessMode string

const (
	ModeFull       AccessMode = "full"
	ModeReadUpload AccessMode = "read_upload"
	ModeReadOnly   AccessMode = "read_only"
)

type KnownPeer struct {
	ID         string     `json:"id"`
	Name       string     `json:"name"`
	Platform   string     `json:"platform"`
	Host       string     `json:"host"`
	HTTPPort   int        `json:"httpPort"`
	ShareLabel string     `json:"shareLabel"`
	AccessMode AccessMode `json:"accessMode"`
	Version    string     `json:"version"`
	LastSeen   time.Time  `json:"lastSeen"`
	PairedAt   time.Time  `json:"pairedAt"`
	Manual     bool       `json:"manual,omitempty"`
}

type Config struct {
	DeviceID   string      `json:"deviceId"`
	Name       string      `json:"name"`
	SharePath  string      `json:"sharePath"`
	AccessMode AccessMode  `json:"accessMode"`
	Language   string      `json:"language"`
	HTTPPort   int         `json:"httpPort"`
	KnownPeers []KnownPeer `json:"knownPeers"`
}

type Store struct {
	mu       sync.RWMutex
	filePath string
	cfg      Config
}

func DefaultConfigPath() string {
	base, err := os.UserConfigDir()
	if err != nil || base == "" {
		base = "."
	}
	return filepath.Join(base, "AgPaylas", "config.json")
}

func DefaultSharePath() string {
	home, err := os.UserHomeDir()
	if err != nil || home == "" {
		return filepath.Join(".", "AgPaylas_Shared")
	}
	return filepath.Join(home, "Documents", "AgPaylas")
}

func NewUUID() string {
	b := make([]byte, 16)
	_, _ = rand.Read(b)
	b[6] = (b[6] & 0x0f) | 0x40
	b[8] = (b[8] & 0x3f) | 0x80
	return fmt.Sprintf("%s-%s-%s-%s-%s",
		hex.EncodeToString(b[0:4]),
		hex.EncodeToString(b[4:6]),
		hex.EncodeToString(b[6:8]),
		hex.EncodeToString(b[8:10]),
		hex.EncodeToString(b[10:16]),
	)
}

func Load(path string) (*Store, error) {
	if path == "" {
		path = DefaultConfigPath()
	}
	s := &Store{filePath: path}
	data, err := os.ReadFile(path)
	if err == nil {
		_ = json.Unmarshal(data, &s.cfg)
	}
	changed := false
	if s.cfg.DeviceID == "" {
		s.cfg.DeviceID = NewUUID()
		changed = true
	}
	if s.cfg.Name == "" {
		host, err := os.Hostname()
		if err != nil || host == "" {
			host = "Windows-PC"
		}
		s.cfg.Name = host
		changed = true
	}
	if s.cfg.SharePath == "" {
		s.cfg.SharePath = DefaultSharePath()
		changed = true
	}
	if s.cfg.AccessMode != ModeFull && s.cfg.AccessMode != ModeReadUpload && s.cfg.AccessMode != ModeReadOnly {
		s.cfg.AccessMode = ModeFull
		changed = true
	}
	if s.cfg.Language != "tr" && s.cfg.Language != "en" {
		s.cfg.Language = "tr"
		changed = true
	}
	if s.cfg.HTTPPort <= 0 {
		s.cfg.HTTPPort = DefaultHTTPPort
		changed = true
	}
	if err := os.MkdirAll(s.cfg.SharePath, 0o755); err != nil {
		return nil, err
	}
	if changed {
		_ = s.Save()
	}
	return s, nil
}

func (s *Store) Get() Config {
	s.mu.RLock()
	defer s.mu.RUnlock()
	cp := s.cfg
	cp.KnownPeers = append([]KnownPeer(nil), s.cfg.KnownPeers...)
	return cp
}

func (s *Store) Update(fn func(*Config)) error {
	s.mu.Lock()
	fn(&s.cfg)
	err := s.saveLocked()
	s.mu.Unlock()
	return err
}

func (s *Store) Save() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.saveLocked()
}

func (s *Store) saveLocked() error {
	dir := filepath.Dir(s.filePath)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	data, err := json.MarshalIndent(s.cfg, "", "  ")
	if err != nil {
		return err
	}
	tmp := s.filePath + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, s.filePath)
}

func (s *Store) ShareLabel() string {
	s.mu.RLock()
	defer s.mu.RUnlock()
	base := filepath.Base(s.cfg.SharePath)
	if base == "" || base == "." || base == string(filepath.Separator) {
		return "Shared"
	}
	return base
}
