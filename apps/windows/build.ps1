$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$rootDir = Resolve-Path (Join-Path $scriptDir "..\..")
$webSrc = Join-Path $rootDir "apps\web"
$webDst = Join-Path $scriptDir "webui"
$distDir = Join-Path $rootDir "dist"

# Sync shared web UI into Go embed directory
if (Test-Path $webDst) {
    Remove-Item -Recurse -Force $webDst
}
Copy-Item -Recurse -Force $webSrc $webDst

# Read version from config.go
$cfgContent = Get-Content (Join-Path $scriptDir "internal\config\config.go") -Raw
if ($cfgContent -match 'Version\s*=\s*"([^"]+)"') {
    $version = $matches[1]
} else {
    $version = "1.0.1"
}

New-Item -ItemType Directory -Force -Path $distDir | Out-Null

$targets = @(
    @{ GOOS = "windows"; GOARCH = "amd64"; Out = "AgPaylas-v$version-windows-amd64.exe" },
    @{ GOOS = "linux";   GOARCH = "amd64"; Out = "AgPaylas-v$version-linux-amd64" },
    @{ GOOS = "linux";   GOARCH = "arm64"; Out = "AgPaylas-v$version-linux-arm64" },
    @{ GOOS = "darwin";  GOARCH = "amd64"; Out = "AgPaylas-v$version-macos-amd64" },
    @{ GOOS = "darwin";  GOARCH = "arm64"; Out = "AgPaylas-v$version-macos-arm64" }
)

Push-Location $scriptDir
try {
    go test -v ./...
    if ($LASTEXITCODE -ne 0) { throw "go test failed" }
    go vet ./...
    if ($LASTEXITCODE -ne 0) { throw "go vet failed" }

    foreach ($t in $targets) {
        $env:GOOS = $t.GOOS
        $env:GOARCH = $t.GOARCH
        $env:CGO_ENABLED = "0"
        $outPath = Join-Path $distDir $t.Out
        go build -ldflags "-s -w" -o $outPath .
        if ($LASTEXITCODE -ne 0) { throw "go build failed for $($t.GOOS)/$($t.GOARCH)" }
        Write-Output "BUILT: $outPath"
    }
    # Clear cross-compile env vars
    Remove-Item Env:GOOS, Env:GOARCH, Env:CGO_ENABLED -ErrorAction SilentlyContinue
} finally {
    Pop-Location
}

# Generate firewall helper script (run as Administrator if Windows Defender blocks LAN)
$fwScript = @"
@echo off
echo AgPaylas Windows Guvenlik Duvari kurallari ekleniyor (TCP 45455, UDP 45454)...
netsh advfirewall firewall add rule name="AgPaylas HTTP (TCP 45455)" dir=in action=allow protocol=TCP localport=45455
netsh advfirewall firewall add rule name="AgPaylas Discovery (UDP 45454)" dir=in action=allow protocol=UDP localport=45454
echo Tamamlandi!
pause
"@
Set-Content -Path (Join-Path $distDir "agpaylas-firewall.bat") -Value $fwScript -Encoding ASCII
