//go:build linux

package picker

import (
	"fmt"
	"os/exec"
	"strings"
)

func PickFolder(initial string) (string, error) {
	if _, err := exec.LookPath("zenity"); err == nil {
		args := []string{"--file-selection", "--directory", "--title=AğPaylaş"}
		if initial != "" {
			args = append(args, "--filename="+initial+"/")
		}
		out, err := exec.Command("zenity", args...).Output()
		if err != nil {
			return "", nil
		}
		return strings.TrimSpace(string(out)), nil
	}
	if _, err := exec.LookPath("kdialog"); err == nil {
		args := []string{"--getexistingdirectory"}
		if initial != "" {
			args = append(args, initial)
		}
		out, err := exec.Command("kdialog", args...).Output()
		if err != nil {
			return "", nil
		}
		return strings.TrimSpace(string(out)), nil
	}
	return "", fmt.Errorf("zenity or kdialog not found; set sharePath via config or --share flag")
}

func OpenFolder(path string) error {
	return exec.Command("xdg-open", path).Start()
}
