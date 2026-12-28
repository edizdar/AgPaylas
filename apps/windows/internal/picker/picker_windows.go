//go:build windows

package picker

import (
	"fmt"
	"os/exec"
	"strings"
)

func PickFolder(initial string) (string, error) {
	escaped := strings.ReplaceAll(initial, "'", "''")
	ps := fmt.Sprintf(`Add-Type -AssemblyName System.Windows.Forms; $d = New-Object System.Windows.Forms.FolderBrowserDialog; $d.Description = 'AğPaylaş — Paylaşılacak klasörü seçin / Choose folder to share'; $d.ShowNewFolderButton = $true; if ('%s' -and (Test-Path '%s')) { $d.SelectedPath = '%s' }; if ($d.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { Write-Output $d.SelectedPath }`, escaped, escaped, escaped)
	cmd := exec.Command("powershell", "-NoProfile", "-STA", "-Command", ps)
	out, err := cmd.Output()
	if err != nil {
		return "", err
	}
	return strings.TrimSpace(string(out)), nil
}

func OpenFolder(path string) error {
	return exec.Command("explorer.exe", path).Start()
}
