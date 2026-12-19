# Run as Administrator on your Azure Windows GPU VM
Write-Host "=== CardboardSteamVR Azure Setup ===" -ForegroundColor Cyan

# Open firewall ports 9944 (TCP video) and 9945 (UDP tracking)
New-NetFirewallRule -DisplayName "CardboardSteamVR Video TCP 9944" -Direction Inbound -Protocol TCP -LocalPort 9944 -Action Allow -ErrorAction SilentlyContinue | Out-Null
New-NetFirewallRule -DisplayName "CardboardSteamVR Tracking UDP 9945" -Direction Inbound -Protocol UDP -LocalPort 9945 -Action Allow -ErrorAction SilentlyContinue | Out-Null
Write-Host "Firewall rules added for ports 9944 (TCP) and 9945 (UDP)." -ForegroundColor Green

# Check ffmpeg
if (-not (Get-Command ffmpeg -ErrorAction SilentlyContinue)) {
    Write-Host "Installing FFmpeg via winget..." -ForegroundColor Yellow
    winget install Gyan.FFmpeg --accept-package-agreements --accept-source-agreements
}

Write-Host "Next steps:" -ForegroundColor Cyan
Write-Host "1. Copy the 'cardboardvr' driver folder (containing driver.vrdrivermanifest & bin/win64/driver_cardboardvr.dll) into C:\Program Files (x86)\Steam\steamapps\common\SteamVR\drivers\cardboardvr"
Write-Host "2. Start SteamVR, open SteamVR -> Display VR View (set to Both Eyes)."
Write-Host "3. Run: python streamer.py --encoder nvenc"
