//go:build linux

package main

import "os/exec"

func openAppWindow(url string) {
	for _, bin := range []string{"google-chrome", "chromium", "chromium-browser"} {
		if _, err := exec.LookPath(bin); err == nil {
			_ = exec.Command(bin, "--app="+url, "--window-size=1280,820").Start()
			return
		}
	}
	_ = exec.Command("xdg-open", url).Start()
}
