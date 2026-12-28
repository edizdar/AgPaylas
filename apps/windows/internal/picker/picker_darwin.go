//go:build darwin

package picker

import (
	"os/exec"
	"strings"
)

func PickFolder(initial string) (string, error) {
	script := `POSIX path of (choose folder with prompt "AğPaylaş — Paylaşılacak klasörü seçin / Choose folder to share")`
	out, err := exec.Command("osascript", "-e", script).Output()
	if err != nil {
		return "", nil
	}
	return strings.TrimSpace(string(out)), nil
}

func OpenFolder(path string) error {
	return exec.Command("open", path).Start()
}
