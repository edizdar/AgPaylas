//go:build darwin

package main

import "os/exec"

func openAppWindow(url string) {
	_ = exec.Command("open", url).Start()
}
