# CardboardSteamVR

Custom Google Cardboard VR Android app + SteamVR OpenVR 3DoF driver & NVENC streamer, built for **Vivo V30 (Android 14+)** and **Azure Windows GPU VMs**.

## Features
- **Custom Kotlin Android App (`android-app/`)**
  - Hardware-accelerated H.264 `MediaCodec` video decoding (`KEY_LOW_LATENCY`)
  - OpenGL ES 3.0 side-by-side stereo rendering with adjustable **Cardboard Barrel Distortion** (`k1`)
  - 200 Hz 3DoF head tracking (`TYPE_GAME_ROTATION_VECTOR`) over UDP
  - **No-Gamepad Controls:** Screen tap / Volume Up = Right Trigger, Volume Down = Left Trigger, Double-tap = Recenter View
  - **Offline 3DoF Demo Mode:** Test Cardboard lens alignment and head tracking without a PC
- **PC Server & SteamVR Driver (`pc-server/`)**
  - `driver_cardboardvr.cpp`: OpenVR C++ HMD driver receiving 3DoF UDP head tracking on port `9945`
  - `streamer.py`: FFmpeg `h264_nvenc` / `libx264` stereo TCP streamer on port `9944`
  - `setup_azure.ps1`: Firewall & FFmpeg setup script for Azure Windows VMs

## Quick Start
1. **Phone (Vivo V30):** Download `CardboardSteamVR.apk` from [Releases](https://github.com/rspatil99/CardboardSteamVR/releases) and install. Try **Test VR Mode (Offline 3DoF Demo)** first!
2. **Azure GPU VM:**
   - Install Tailscale on both the Azure VM and your phone.
   - Run `pc-server/setup_azure.ps1` as Administrator.
   - Copy `driver_cardboardvr.dll` (from Releases or GitHub Actions artifacts) + `driver.vrdrivermanifest` into `SteamVR/drivers/cardboardvr/`.
   - Start SteamVR, open **Display VR View** (Both Eyes), and run:
     ```powershell
     python pc-server/streamer.py --encoder nvenc --window "VR View"
     ```
3. **Connect:** Enter your Azure VM's Tailscale IP (`100.x.x.x`) in the app and tap **Connect & Enter VR**.
