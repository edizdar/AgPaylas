package main

import (
	"context"
	"embed"
	"flag"
	"fmt"
	"io/fs"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"agpaylas/internal/config"
	"agpaylas/internal/discovery"
	"agpaylas/internal/server"
)

//go:embed all:webui
var embeddedWeb embed.FS

func findListener(preferred int) (net.Listener, int, error) {
	for p := preferred; p < preferred+20; p++ {
		ln, err := net.Listen("tcp", fmt.Sprintf("0.0.0.0:%d", p))
		if err == nil {
			return ln, p, nil
		}
	}
	ln, err := net.Listen("tcp", "0.0.0.0:0")
	if err != nil {
		return nil, 0, err
	}
	return ln, ln.Addr().(*net.TCPAddr).Port, nil
}

func main() {
	showVersion := flag.Bool("version", false, "Print version and exit")
	headless := flag.Bool("headless", false, "Run without opening UI window")
	portFlag := flag.Int("port", 0, "Preferred HTTP port")
	shareFlag := flag.String("share", "", "Override shared directory")
	cfgFlag := flag.String("config", "", "Custom config JSON path")
	flag.Parse()

	if *showVersion {
		fmt.Printf("AgPaylas v%s\n", config.Version)
		return
	}

	store, err := config.Load(*cfgFlag)
	if err != nil {
		log.Fatalf("config error: %v", err)
	}
	if *shareFlag != "" {
		if err := os.MkdirAll(*shareFlag, 0o755); err != nil {
			log.Fatalf("share folder error: %v", err)
		}
		_ = store.Update(func(c *config.Config) {
			c.SharePath = filepath.Clean(*shareFlag)
		})
	}
	preferred := store.Get().HTTPPort
	if *portFlag > 0 {
		preferred = *portFlag
	}

	ln, actualPort, err := findListener(preferred)
	if err != nil {
		log.Fatalf("listen error: %v", err)
	}

	webSub, err := fs.Sub(embeddedWeb, "webui")
	if err != nil {
		log.Fatalf("embed error: %v", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	disc := discovery.NewManager(store, actualPort)
	disc.Start(ctx)

	srv := server.New(store, disc, actualPort, webSub)
	srv.StartFolderWatcher(ctx)
	httpSrv := &http.Server{Handler: srv.Handler()}

	go func() {
		if err := httpSrv.Serve(ln); err != nil && err != http.ErrServerClosed {
			log.Fatalf("http server error: %v", err)
		}
	}()

	localURL := fmt.Sprintf("http://127.0.0.1:%d", actualPort)
	fmt.Printf("AğPaylaş v%s running at %s (Share: %s)\n", config.Version, localURL, store.Get().SharePath)
	for _, ip := range discovery.LocalIPv4s() {
		fmt.Printf("LAN URL: http://%s:%d\n", ip, actualPort)
	}

	if !*headless {
		go func() {
			time.Sleep(250 * time.Millisecond)
			openAppWindow(localURL)
		}()
	}

	sig := make(chan os.Signal, 1)
	signal.Notify(sig, os.Interrupt, syscall.SIGTERM)
	<-sig
	cancel()
	shutdownCtx, shutdownCancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer shutdownCancel()
	_ = httpSrv.Shutdown(shutdownCtx)
}
