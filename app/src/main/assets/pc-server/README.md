# DASMO PC Local Drive Server

Turn any folder or drive on your cyber-café Windows PC (for example `D:\DASMO_SCANS`) into a fast, private **Wi-Fi Local Drive** for your **DASMO Cyber Cafe Tool** Android app — ideal when Google Drive is full, slow, or offline.

## Quick Start (3 Steps, Zero Dependencies)

1. **Copy this `pc-server` folder to your PC** (requires Python 3.8+ — no `pip install` needed).
2. **Double-click `Start-DasmoPcServer.bat`** on Windows (or run `python3 dasmo_pc_server.py` on macOS/Linux).
   - Click **Change Shared Folder…** to pick any PC folder or drive (e.g., `D:\DASMO_SCANS`).
   - If Windows Firewall asks, allow **Private networks** so your phone on the same Wi-Fi can discover the PC.
3. **Pair from your Android phone**:
   - Connect your phone to the **same Wi-Fi network** as the PC.
   - Open **DASMO Cyber Cafe Tool → Sync tab → switch to `PC Local Drive`**.
   - Tap **Scan Wi-Fi**, tap your PC, enter the **6-digit PIN** shown on your PC screen, and tap **Pair PC**.

That's it! All scans, batch PDFs, Passport Photo sheets, Print Studio ID PDFs, and Shrink outputs will now save straight to your PC folder, and the **Files** tab will browse and open files directly from your PC.

## Security Built In

- **Private LAN Only**: Only devices on your local Wi-Fi/LAN (`192.168.x.x`, `10.x.x.x`, `172.16–31.x.x`) or USB `127.0.0.1` can connect.
- **One-Time 6-Digit Pairing PIN**: Rotates automatically after every pairing and locks out after 5 wrong tries.
- **Signed Requests & Integrity**: Every folder read and file upload is authenticated with a per-device Bearer token + HMAC-SHA256 signature + timestamp/nonce replay protection + SHA-256 file hash verification.
- **Strict Folder Confinement**: Your phone can ONLY access inside the single PC folder you selected — never `C:\Windows` or parent drives.

## Optional Modes

- **Headless / Server Mode**:
  ```bash
  python dasmo_pc_server.py --headless --root "D:\DASMO_SCANS" --port 8765
  ```
- **Offline USB Cable Mode (No Wi-Fi needed)**:
  Plug your phone into the PC via USB with USB Debugging enabled, run:
  ```bash
  adb reverse tcp:8765 tcp:8765
  ```
  Then pair with IP `127.0.0.1` and Port `8765` in the Android app.
- **Auto-Start on PC Boot / Restart (No manual clicking!)**:
  Click the **Auto-Start: OFF** button inside the PC server window to switch it to **Auto-Start: ON**.
  The server will then start silently in the background every time Windows boots/signs in (no black terminal window).
  Your paired phones stay paired automatically, your selected PC drive/folder is restored automatically, and the Android app auto-discovers your PC even if the router assigns a new IP address after reboot!
  You can also switch between available PC drives (e.g. `C:\`, `D:\`, `E:\`) directly from your phone inside **Sync → PC Local Drive**.
  Logs are written to `%APPDATA%\DasmoPcServer\server.log`.
  CLI options:
  ```bash
  python dasmo_pc_server.py --install-autostart
  python dasmo_pc_server.py --uninstall-autostart
  python dasmo_pc_server.py --autostart-status
  ```
- **Optional HTTPS (TLS Certificate Pinning)**:
  ```bash
  python dasmo_pc_server.py --https --cert server.crt --key server.key
  ```
  Toggle **HTTPS** on in the Android pairing card — the app pins the PC's TLS certificate SHA-256 fingerprint during pairing.
