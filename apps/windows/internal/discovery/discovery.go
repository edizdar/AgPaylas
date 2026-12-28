package discovery

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"sort"
	"strings"
	"sync"
	"time"

	"agpaylas/internal/config"
)

type Beacon struct {
	App        string            `json:"app"`
	Proto      int               `json:"proto"`
	ID         string            `json:"id"`
	Name       string            `json:"name"`
	Platform   string            `json:"platform"`
	HTTPPort   int               `json:"httpPort"`
	ShareLabel string            `json:"shareLabel"`
	AccessMode config.AccessMode `json:"accessMode"`
	Version    string            `json:"version"`
}

type PeerView struct {
	ID         string            `json:"id"`
	Name       string            `json:"name"`
	Platform   string            `json:"platform"`
	Host       string            `json:"host"`
	HTTPPort   int               `json:"httpPort"`
	BaseURL    string            `json:"baseUrl"`
	ShareLabel string            `json:"shareLabel"`
	AccessMode config.AccessMode `json:"accessMode"`
	Version    string            `json:"version"`
	Online     bool              `json:"online"`
	LastSeen   time.Time         `json:"lastSeen"`
	PairedAt   time.Time         `json:"pairedAt"`
	Manual     bool              `json:"manual,omitempty"`
}

type Manager struct {
	store    *config.Store
	httpPort int
	mu       sync.RWMutex
	peers    map[string]PeerView
	client   *http.Client
}

func NewManager(store *config.Store, httpPort int) *Manager {
	m := &Manager{
		store:    store,
		httpPort: httpPort,
		peers:    make(map[string]PeerView),
		client:   &http.Client{Timeout: 3 * time.Second},
	}
	cfg := store.Get()
	for _, kp := range cfg.KnownPeers {
		if kp.ID == "" || kp.ID == cfg.DeviceID {
			continue
		}
		m.peers[kp.ID] = PeerView{
			ID:         kp.ID,
			Name:       kp.Name,
			Platform:   kp.Platform,
			Host:       kp.Host,
			HTTPPort:   kp.HTTPPort,
			BaseURL:    fmt.Sprintf("http://%s:%d", kp.Host, kp.HTTPPort),
			ShareLabel: kp.ShareLabel,
			AccessMode: kp.AccessMode,
			Version:    kp.Version,
			Online:     false,
			LastSeen:   kp.LastSeen,
			PairedAt:   kp.PairedAt,
			Manual:     kp.Manual,
		}
	}
	return m
}

func (m *Manager) LocalBeacon() Beacon {
	cfg := m.store.Get()
	return Beacon{
		App:        "agpaylas",
		Proto:      config.ProtocolVersion,
		ID:         cfg.DeviceID,
		Name:       cfg.Name,
		Platform:   config.PlatformName(),
		HTTPPort:   m.httpPort,
		ShareLabel: m.store.ShareLabel(),
		AccessMode: cfg.AccessMode,
		Version:    config.Version,
	}
}

func (m *Manager) Start(ctx context.Context) {
	go m.listenLoop(ctx)
	go m.broadcastLoop(ctx)
}

func (m *Manager) listenLoop(ctx context.Context) {
	addr := &net.UDPAddr{IP: net.IPv4zero, Port: config.DiscoveryPort}
	conn, err := net.ListenUDP("udp4", addr)
	if err != nil {
		return
	}
	defer conn.Close()

	go func() {
		<-ctx.Done()
		_ = conn.Close()
	}()

	buf := make([]byte, 4096)
	for {
		n, remote, err := conn.ReadFromUDP(buf)
		if err != nil {
			if ctx.Err() != nil {
				return
			}
			continue
		}
		var b Beacon
		if err := json.Unmarshal(buf[:n], &b); err != nil {
			continue
		}
		if b.App != "agpaylas" || b.ID == "" || b.ID == m.store.Get().DeviceID || b.HTTPPort <= 0 {
			continue
		}
		m.RegisterPeer(b, remote.IP.String(), false)
	}
}

func (m *Manager) broadcastLoop(ctx context.Context) {
	ticker := time.NewTicker(2 * time.Second)
	defer ticker.Stop()
	m.sendBeaconOnce()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			m.sendBeaconOnce()
		}
	}
}

func (m *Manager) sendBeaconOnce() {
	payload, err := json.Marshal(m.LocalBeacon())
	if err != nil {
		return
	}
	targets := broadcastTargets()
	for _, t := range targets {
		conn, err := net.DialUDP("udp4", nil, &net.UDPAddr{IP: t, Port: config.DiscoveryPort})
		if err != nil {
			continue
		}
		_, _ = conn.Write(payload)
		_ = conn.Close()
	}
}

func broadcastTargets() []net.IP {
	seen := map[string]bool{"255.255.255.255": true}
	ips := []net.IP{net.IPv4bcast}
	ifaces, err := net.Interfaces()
	if err != nil {
		return ips
	}
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipNet, ok := a.(*net.IPNet)
			if !ok {
				continue
			}
			ip4 := ipNet.IP.To4()
			if ip4 == nil || len(ipNet.Mask) != 4 {
				continue
			}
			bcast := net.IPv4(
				ip4[0]|^ipNet.Mask[0],
				ip4[1]|^ipNet.Mask[1],
				ip4[2]|^ipNet.Mask[2],
				ip4[3]|^ipNet.Mask[3],
			)
			key := bcast.String()
			if !seen[key] {
				seen[key] = true
				ips = append(ips, bcast)
			}
		}
	}
	return ips
}

func (m *Manager) RegisterPeer(b Beacon, host string, manual bool) PeerView {
	host = strings.TrimSpace(host)
	now := time.Now().UTC()

	m.mu.Lock()
	existing, ok := m.peers[b.ID]
	pairedAt := now
	if ok && !existing.PairedAt.IsZero() {
		pairedAt = existing.PairedAt
	}
	pv := PeerView{
		ID:         b.ID,
		Name:       b.Name,
		Platform:   b.Platform,
		Host:       host,
		HTTPPort:   b.HTTPPort,
		BaseURL:    fmt.Sprintf("http://%s:%d", host, b.HTTPPort),
		ShareLabel: b.ShareLabel,
		AccessMode: b.AccessMode,
		Version:    b.Version,
		Online:     true,
		LastSeen:   now,
		PairedAt:   pairedAt,
		Manual:     manual || (ok && existing.Manual),
	}
	m.peers[b.ID] = pv
	isNewOrChanged := !ok || existing.Name != pv.Name || existing.Host != pv.Host || existing.HTTPPort != pv.HTTPPort || existing.ShareLabel != pv.ShareLabel || existing.AccessMode != pv.AccessMode
	m.mu.Unlock()

	if isNewOrChanged {
		m.persistKnownPeers()
	}
	return pv
}

func (m *Manager) RemovePeer(id string) {
	m.mu.Lock()
	delete(m.peers, id)
	m.mu.Unlock()
	m.persistKnownPeers()
}

func (m *Manager) AddManual(address string) (PeerView, error) {
	address = strings.TrimSpace(address)
	address = strings.TrimPrefix(strings.TrimPrefix(address, "http://"), "https://")
	address = strings.TrimRight(address, "/")
	host, portStr, err := net.SplitHostPort(address)
	if err != nil {
		return PeerView{}, fmt.Errorf("invalid address, expected host:port")
	}
	var port int
	if _, err := fmt.Sscanf(portStr, "%d", &port); err != nil || port <= 0 || port > 65535 {
		return PeerView{}, fmt.Errorf("invalid port")
	}
	body, _ := json.Marshal(m.LocalBeacon())
	resp, err := m.client.Post(fmt.Sprintf("http://%s:%d/api/peers/hello", host, port), "application/json", bytes.NewReader(body))
	if err != nil {
		return PeerView{}, fmt.Errorf("cannot reach %s:%d", host, port)
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		return PeerView{}, fmt.Errorf("peer returned HTTP %d", resp.StatusCode)
	}
	var remote Beacon
	if err := json.NewDecoder(resp.Body).Decode(&remote); err != nil {
		return PeerView{}, fmt.Errorf("invalid peer response")
	}
	if remote.ID == "" {
		return PeerView{}, fmt.Errorf("missing peer id")
	}
	return m.RegisterPeer(remote, host, true), nil
}

func (m *Manager) List() []PeerView {
	now := time.Now().UTC()
	m.mu.RLock()
	out := make([]PeerView, 0, len(m.peers))
	for _, p := range m.peers {
		p.Online = now.Sub(p.LastSeen) <= 12*time.Second
		out = append(out, p)
	}
	m.mu.RUnlock()

	sort.Slice(out, func(i, j int) bool {
		if out[i].Online != out[j].Online {
			return out[i].Online
		}
		return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name)
	})
	return out
}

func (m *Manager) persistKnownPeers() {
	m.mu.RLock()
	list := make([]config.KnownPeer, 0, len(m.peers))
	for _, p := range m.peers {
		list = append(list, config.KnownPeer{
			ID:         p.ID,
			Name:       p.Name,
			Platform:   p.Platform,
			Host:       p.Host,
			HTTPPort:   p.HTTPPort,
			ShareLabel: p.ShareLabel,
			AccessMode: p.AccessMode,
			Version:    p.Version,
			LastSeen:   p.LastSeen,
			PairedAt:   p.PairedAt,
			Manual:     p.Manual,
		})
	}
	m.mu.RUnlock()

	_ = m.store.Update(func(c *config.Config) {
		c.KnownPeers = list
	})
}

func LocalIPv4s() []string {
	var ips []string
	ifaces, err := net.Interfaces()
	if err != nil {
		return ips
	}
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipNet, ok := a.(*net.IPNet)
			if !ok {
				continue
			}
			ip4 := ipNet.IP.To4()
			if ip4 != nil && !ip4.IsLoopback() && !ip4.IsLinkLocalUnicast() {
				ips = append(ips, ip4.String())
			}
		}
	}
	return ips
}
