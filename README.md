# Remote Mouse

Ultra-lightweight **Wireless Remote Mouse, Trackpad, Keyboard, AudioRelay (PC → Phone), Virtual Mic (Phone → PC), and Media Controller** for Windows PC & Android over local Wi-Fi.

---

## Quick Download & 1-Command Setup

### 1. Mobile App (Android APK — ~144 KB)
- **APK Directory in Repo:** [`releases/RemoteMouse.apk`](releases/RemoteMouse.apk) *(Source: [`android_app/`](android_app/))*
- **Direct Download Link:**  
  https://github.com/siyam-io/remote-mouse/raw/main/releases/RemoteMouse.apk

**Download via 1 Command (Terminal / Termux / PowerShell):**
```bash
curl -L -o RemoteMouse.apk https://github.com/siyam-io/remote-mouse/raw/main/releases/RemoteMouse.apk
```

---

### 2. PC Server & Desktop Launcher (`RemoteMouseDesktop.exe` — 18 KB)
Requires **Node.js** on Windows. Run this **single command** in PowerShell to clone, install, and launch the Desktop Controller:

```powershell
git clone https://github.com/siyam-io/remote-mouse.git; cd remote-mouse; npm install; .\RemoteMouseDesktop.exe
```

Or in CMD:
```cmd
git clone https://github.com/siyam-io/remote-mouse.git && cd remote-mouse && npm install && RemoteMouseDesktop.exe
```

1. Click **▶ Start Server** in `RemoteMouseDesktop.exe`.
2. Open **Remote Mouse** on your Android phone:
   - Tap **📷 (Camera QR)** to scan the QR code on your PC screen, **or**
   - Tap **🔍 Auto-Find PC & Connect** on the same Wi-Fi network.

---

## Features

- **Native Android App (`144 KB`)**: Zero bloat, built in pure Kotlin (`android_app/`).
- **Desktop Server Launcher (`18 KB`)**: One-click Start/Stop server, live status, local Wi-Fi IP, QR code, and System Tray support (`RemoteMouseDesktop.exe`).
- **Precision Trackpad & 1-Finger Slide Scroller**: Multi-touch cursor movement, 1-tap Left Click, 2-tap Right Click, 2-finger Scroll, plus a dedicated side scrollbar.
- **3-Button Mouse & Enlarged Volume Strip**: Dedicated **Left / Middle / Right** buttons and large **Vol - / Mute / Vol +** controls.
- **AudioRelay (PC → Phone)**: Stream Windows system audio (YouTube, movies, games) to your phone at 48kHz with up to **800% clean volume boost**.
- **Send Mic (Phone → PC)**: Use your phone's microphone on your PC (`1.0x – 4.0x` gain) via VB-Cable Virtual Mic (`setup_virtual_mic.bat`).
- **Virtual Keyboard, Media & Slides**: Real-time text sync, shortcuts (`Ctrl+C/V/Z`, `Win+H`), media playback, and presentation controls (`F5`, `Esc`).

---

## Project Structure

```text
remote-mouse/
├── RemoteMouseDesktop.exe     # 18 KB Windows Desktop Server Launcher + QR UI
├── server.js                  # Node.js Express + WebSocket + UDP Audio server
├── releases/
│   └── RemoteMouse.apk        # 144 KB Native Android APK (ready to install)
├── android_app/               # Pure Kotlin Android source project
├── desktop/                   # C# source for RemoteMouseDesktop.exe
├── bin/                       # Native Win32 C# controller (controller.cs / .exe)
├── app/                       # Next.js 14 Web Remote UI
├── public/                    # Web assets & PWA manifest
├── setup_virtual_mic.bat      # Optional VB-Cable Virtual Mic installer
└── package.json
```
