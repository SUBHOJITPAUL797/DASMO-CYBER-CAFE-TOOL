#!/usr/bin/env python3
"""
DASMO Cyber Cafe Tool — Secure Local PC Drive Server (Zero-Dependency Python 3.8+)

Turns any Windows/macOS/Linux PC folder or drive (e.g. D:\\DASMO_SCANS) into a fast,
private Wi-Fi LAN Drive for the DASMO Android app when Google Drive is full, slow,
or offline.

Security Architecture:
- Private LAN / loopback peer enforcement (RFC1918 + 127.0.0.1 only)
- One-time 6-digit PIN pairing with constant-time verification & brute-force lockout
- Automatic PIN rotation after every successful phone pairing
- Per-request Bearer token + HMAC-SHA256 signature + 120s timestamp window + nonce anti-replay
- SHA-256 content integrity check on every uploaded file & atomic file replacement
- Strict realpath jail preventing directory traversal, symlink escapes, and reserved names
- Optional TLS (--https --cert ... --key ...) with automatic SHA-256 cert pinning support
"""

import argparse
import datetime
import email.parser
import email.policy
import hashlib
import hmac
import ipaddress
import json
import mimetypes
import os
import platform
import secrets
import shutil
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

PROTOCOL_VERSION = 1
DEFAULT_PORT = 8765
DISCOVERY_UDP_PORT = 45890
DISCOVERY_MAGIC_REQUEST = "DASMO_PC_DISCOVER_V1"
ROOT_FOLDER_ID = "root"
MAX_TIMESTAMP_SKEW_MS = 120_000
NONCE_TTL_SECONDS = 180
PAIR_MAX_FAILURES = 5
PAIR_LOCKOUT_SECONDS = 300
DEFAULT_MAX_UPLOAD_MB = 100
AUTOSTART_REG_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
AUTOSTART_VALUE_NAME = "DasmoPcLocalDriveServer"
LOG_MAX_BYTES = 1 * 1024 * 1024

WINDOWS_RESERVED_NAMES = {
    "CON", "PRN", "AUX", "NUL",
    "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
    "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
}
INVALID_NAME_CHARS = set('<>"|?*')


def is_allowed_lan_ip(raw_ip: str) -> bool:
    """Strictly allow RFC1918 private IPv4 addresses and loopback 127.0.0.1."""
    if not raw_ip:
        return False
    ip_str = raw_ip.strip()
    if ip_str.startswith("::ffff:"):
        ip_str = ip_str[7:]
    if ip_str == "::1":
        return True
    try:
        addr = ipaddress.IPv4Address(ip_str)
    except ValueError:
        return False
    octets = addr.packed
    a, b, c, d = octets[0], octets[1], octets[2], octets[3]
    if a == 192 and b == 168:
        return True
    if a == 10:
        return True
    if a == 172 and 16 <= b <= 31:
        return True
    if a == 127 and b == 0 and c == 0 and d == 1:
        return True
    return False


def detect_lan_ipv4(peer_ip: Optional[str] = None) -> str:
    """Detect the primary LAN IPv4 address of this PC without requiring internet access."""
    targets = []
    if peer_ip and is_allowed_lan_ip(peer_ip):
        targets.append(peer_ip)
    targets.extend(["192.168.1.1", "10.0.0.1", "8.8.8.8"])
    for probe_ip in targets:
        sock = None
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.connect((probe_ip, 80))
            candidate = sock.getsockname()[0]
            if is_allowed_lan_ip(candidate) and not candidate.startswith("127."):
                return candidate
        except OSError:
            pass
        finally:
            if sock is not None:
                try:
                    sock.close()
                except OSError:
                    pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            candidate = info[4][0]
            if is_allowed_lan_ip(candidate) and not candidate.startswith("127."):
                return candidate
    except OSError:
        pass
    return "127.0.0.1"


def sanitize_relative_path(raw_path: Optional[str]) -> Optional[str]:
    """Mirror LocalPcServerSpec.sanitizeRelativePath exactly."""
    if raw_path is None:
        return ROOT_FOLDER_ID
    trimmed = raw_path.strip()
    if not trimmed or trimmed.lower() == ROOT_FOLDER_ID or trimmed == "/":
        return ROOT_FOLDER_ID
    if "\x00" in trimmed or ":" in trimmed:
        return None
    normalized = trimmed.replace("\\", "/")
    if normalized.startswith("/") or normalized.startswith("~"):
        return None

    segments = [seg for seg in normalized.split("/") if seg]
    if not segments:
        return ROOT_FOLDER_ID

    clean_segments: List[str] = []
    for seg in segments:
        s = seg.strip()
        if not s or s in (".", "..") or ".." in s:
            return None
        base_upper = s.split(".", 1)[0].upper()
        if base_upper in WINDOWS_RESERVED_NAMES:
            return None
        if any(ord(ch) < 32 or ch in INVALID_NAME_CHARS for ch in s):
            return None
        clean_segments.append(s)
    return "/".join(clean_segments)


def sanitize_single_name(raw_name: str) -> Optional[str]:
    """Mirror LocalPcServerSpec.sanitizeSingleFolderName exactly."""
    trimmed = (raw_name or "").strip()
    if not trimmed or len(trimmed) > 180:
        return None
    if "/" in trimmed or "\\" in trimmed or ":" in trimmed:
        return None
    sanitized = sanitize_relative_path(trimmed)
    if sanitized is None or sanitized == ROOT_FOLDER_ID:
        return None
    return sanitized


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def compute_request_signature(
    signing_secret: str,
    method: str,
    canonical_path_and_query: str,
    timestamp_ms: str,
    nonce: str,
    content_sha256_hex: str,
) -> str:
    """Compute exact HMAC-SHA256 signature matching LocalPcServerSpec.computeRequestSignature."""
    payload = (
        f"{method.upper()}\n"
        f"{canonical_path_and_query}\n"
        f"{timestamp_ms}\n"
        f"{nonce}\n"
        f"{content_sha256_hex.lower()}"
    ).encode("utf-8")
    return hmac.new(signing_secret.encode("utf-8"), payload, hashlib.sha256).hexdigest()


def compute_cert_fingerprint_sha256(cert_path: Optional[str]) -> str:
    """Compute lowercase hex SHA-256 fingerprint of a PEM X.509 certificate."""
    if not cert_path or not os.path.isfile(cert_path):
        return ""
    try:
        with open(cert_path, "r", encoding="utf-8") as fh:
            pem_text = fh.read()
        der_bytes = ssl.PEM_cert_to_DER_cert(pem_text)
        return hashlib.sha256(der_bytes).hexdigest()
    except Exception:
        return ""


def default_state_file_path() -> Path:
    if platform.system() == "Windows":
        base = os.environ.get("APPDATA") or str(Path.home())
        return Path(base) / "DasmoPcServer" / "state.json"
    return Path.home() / ".dasmo_pc_server" / "state.json"


def default_log_file_path() -> Path:
    return default_state_file_path().parent / "server.log"


def append_log_file(line: str, log_file: Optional[Path] = None) -> None:
    target = log_file or default_log_file_path()
    try:
        target.parent.mkdir(parents=True, exist_ok=True)
        if target.is_file() and target.stat().st_size > LOG_MAX_BYTES:
            backup = target.with_suffix(".log.old")
            try:
                os.replace(target, backup)
            except OSError:
                pass
        with open(target, "a", encoding="utf-8") as fh:
            fh.write(line + "\n")
    except OSError:
        pass


def _resolve_windows_pythonw() -> str:
    exe = Path(sys.executable).resolve()
    if exe.name.lower() == "python.exe":
        sibling = exe.with_name("pythonw.exe")
        if sibling.is_file():
            return str(sibling)
    return str(exe)


def build_autostart_command(
    script_path: Path,
    root_dir: Optional[Path] = None,
    port: int = DEFAULT_PORT,
    server_name: str = "",
    use_https: bool = False,
    cert_path: str = "",
    key_path: str = "",
) -> str:
    python_exe = _resolve_windows_pythonw() if platform.system() == "Windows" else str(Path(sys.executable).resolve())
    args = [python_exe, str(script_path.resolve()), "--headless"]
    if port != DEFAULT_PORT:
        args.extend(["--port", str(port)])
    if root_dir is not None:
        args.extend(["--root", str(root_dir.resolve())])
    if server_name.strip():
        args.extend(["--name", server_name.strip()])
    if use_https and cert_path and key_path:
        args.extend(["--https", "--cert", str(Path(cert_path).resolve()), "--key", str(Path(key_path).resolve())])
    return subprocess.list2cmdline(args)


def get_windows_autostart_command() -> Optional[str]:
    if platform.system() != "Windows":
        return None
    try:
        import winreg  # type: ignore[import-not-found]
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, AUTOSTART_REG_KEY, 0, winreg.KEY_READ) as key:
            value, _ = winreg.QueryValueEx(key, AUTOSTART_VALUE_NAME)
            return str(value) if value else None
    except OSError:
        return None


def is_windows_autostart_enabled() -> bool:
    return bool(get_windows_autostart_command())


def install_windows_autostart(
    script_path: Path,
    root_dir: Optional[Path] = None,
    port: int = DEFAULT_PORT,
    server_name: str = "",
    use_https: bool = False,
    cert_path: str = "",
    key_path: str = "",
) -> Tuple[bool, str]:
    if platform.system() != "Windows":
        return False, "Automatic startup toggle is supported on Windows. On Linux/macOS, add this script to crontab @reboot or LaunchAgents."
    command = build_autostart_command(
        script_path=script_path,
        root_dir=root_dir,
        port=port,
        server_name=server_name,
        use_https=use_https,
        cert_path=cert_path,
        key_path=key_path,
    )
    try:
        import winreg  # type: ignore[import-not-found]
        with winreg.CreateKeyEx(winreg.HKEY_CURRENT_USER, AUTOSTART_REG_KEY, 0, winreg.KEY_SET_VALUE) as key:
            winreg.SetValueEx(key, AUTOSTART_VALUE_NAME, 0, winreg.REG_SZ, command)
        return True, f"Auto-start enabled! Server will start silently in the background when Windows starts.\nCommand: {command}"
    except OSError as exc:
        return False, f"Could not enable Windows auto-start: {exc}"


def uninstall_windows_autostart() -> Tuple[bool, str]:
    if platform.system() != "Windows":
        return False, "Automatic startup toggle is supported on Windows only."
    try:
        import winreg  # type: ignore[import-not-found]
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, AUTOSTART_REG_KEY, 0, winreg.KEY_SET_VALUE) as key:
            try:
                winreg.DeleteValue(key, AUTOSTART_VALUE_NAME)
            except FileNotFoundError:
                return True, "Auto-start is already disabled."
        return True, "Auto-start disabled. You will need to start the server manually after PC restart."
    except OSError as exc:
        return False, f"Could not disable Windows auto-start: {exc}"


def check_existing_local_server(port: int) -> bool:
    """Return True if a DASMO PC server is already listening on loopback."""
    import urllib.request
    for scheme in ("http", "https"):
        url = f"{scheme}://127.0.0.1:{port}/api/v1/health"
        try:
            ctx = ssl._create_unverified_context() if scheme == "https" else None
            with urllib.request.urlopen(url, timeout=1.0, context=ctx) as resp:
                raw = resp.read(2048).decode("utf-8", errors="ignore")
                if "protocolVersion" in raw and "serverName" in raw:
                    return True
        except Exception:
            continue
    return False


def default_shared_root_dir() -> Path:
    docs = Path.home() / "Documents" / "DASMO_PC_DRIVE"
    docs.mkdir(parents=True, exist_ok=True)
    return docs


def format_bytes(num_bytes: int) -> str:
    if num_bytes < 0:
        return "Unknown"
    gb = num_bytes / (1024 ** 3)
    if gb >= 1.0:
        return f"{gb:.1f} GB"
    mb = num_bytes / (1024 ** 2)
    if mb >= 1.0:
        return f"{mb:.1f} MB"
    kb = num_bytes / 1024.0
    if kb >= 1.0:
        return f"{kb:.0f} KB"
    return f"{num_bytes} B"


def _windows_volume_label(drive_root: str) -> str:
    if platform.system() != "Windows":
        return ""
    try:
        import ctypes
        vol_buf = ctypes.create_unicode_buffer(261)
        fs_buf = ctypes.create_unicode_buffer(261)
        ok = ctypes.windll.kernel32.GetVolumeInformationW(  # type: ignore[attr-defined]
            ctypes.c_wchar_p(drive_root),
            vol_buf,
            len(vol_buf),
            None,
            None,
            None,
            fs_buf,
            len(fs_buf),
        )
        if ok and vol_buf.value.strip():
            return vol_buf.value.strip()
    except Exception:
        pass
    return ""


def list_available_pc_drives(active_root: Path) -> List[Dict[str, Any]]:
    """
    Enumerate accessible PC drives/roots so the paired phone can switch the entire
    shared drive (e.g. C:\\, D:\\, E:\\, or home folder) securely over Wi-Fi.
    """
    active_real = os.path.normcase(os.path.realpath(str(active_root)))
    entries: List[Dict[str, Any]] = []
    seen_real: Set[str] = set()

    def _add_candidate(candidate_path: str, label: str) -> None:
        try:
            p = Path(candidate_path)
            if not p.is_dir():
                return
            real_path = os.path.realpath(str(p))
            norm_real = os.path.normcase(real_path)
            if norm_real in seen_real:
                return
            usage = shutil.disk_usage(real_path)
            # Confirm directory is actually listable (skips unready drives)
            if platform.system() == "Windows":
                os.listdir(real_path)
        except OSError:
            return
        seen_real.add(norm_real)
        entries.append({
            "path": str(Path(candidate_path)),
            "label": label,
            "freeSpaceBytes": int(usage.free),
            "totalSpaceBytes": int(usage.total),
            "isActive": (norm_real == active_real),
        })

    if platform.system() == "Windows":
        for code in range(ord("A"), ord("Z") + 1):
            drive_root = f"{chr(code)}:\\"
            if not os.path.exists(drive_root):
                continue
            vol_name = _windows_volume_label(drive_root)
            label = f"{vol_name} ({chr(code)}:)" if vol_name else f"Drive ({chr(code)}:)"
            _add_candidate(drive_root, label)
        # Also include the active root if it is a subfolder inside a drive (e.g. D:\DASMO_SCANS)
        if active_real not in seen_real:
            _add_candidate(str(active_root), f"Current: {active_root.name or str(active_root)}")
    else:
        _add_candidate(str(active_root), f"Current: {active_root.name or str(active_root)}")
        home_dir = str(Path.home())
        _add_candidate(home_dir, f"Home ({Path.home().name})")
        for mount_base in ("/Volumes", "/mnt", "/media"):
            base_path = Path(mount_base)
            if not base_path.is_dir():
                continue
            try:
                for child in sorted(base_path.iterdir(), key=lambda item: item.name.lower()):
                    if not child.is_dir():
                        continue
                    _add_candidate(str(child), f"{child.name}")
                    if mount_base == "/media":
                        try:
                            for sub in sorted(child.iterdir(), key=lambda item: item.name.lower()):
                                if sub.is_dir():
                                    _add_candidate(str(sub), f"{sub.name}")
                        except OSError:
                            continue
            except OSError:
                continue
        _add_candidate("/", "Root (/)")

    return entries


def extract_multipart_file(content_type: str, body: bytes, field_name: str = "file") -> Optional[Tuple[str, bytes]]:
    """
    Pure stdlib multipart/form-data parser using email.parser.BytesParser.
    Works cleanly on Python 3.8 through 3.14+ without the removed `cgi` module.
    """
    if not content_type or "multipart/form-data" not in content_type.lower():
        return None
    header_block = f"Content-Type: {content_type}\r\nMIME-Version: 1.0\r\n\r\n".encode("latin-1", errors="replace")
    msg = email.parser.BytesParser(policy=email.policy.default).parsebytes(header_block + body)
    if not msg.is_multipart():
        return None
    for part in msg.iter_parts():
        if part.get_content_disposition() != "form-data":
            continue
        name = part.get_param("name", header="content-disposition")
        if name == field_name:
            filename = part.get_filename() or ""
            payload = part.get_payload(decode=True)
            if payload is not None:
                return filename, payload
    return None


class ServerState:
    """Thread-safe shared state for root directory, PIN, paired devices, nonces, and logs."""

    def __init__(
        self,
        root_dir: Path,
        port: int,
        server_name: str,
        use_https: bool = False,
        cert_fingerprint_sha256: str = "",
        max_upload_bytes: int = DEFAULT_MAX_UPLOAD_MB * 1024 * 1024,
        state_file: Optional[Path] = None,
        on_log: Optional[Callable[[str], None]] = None,
        on_state_change: Optional[Callable[[], None]] = None,
    ):
        self.lock = threading.RLock()
        self.state_file = state_file or default_state_file_path()
        self.port = port
        self.server_name = server_name.strip() or socket.gethostname() or "DASMO-PC"
        self.use_https = use_https
        self.cert_fingerprint_sha256 = cert_fingerprint_sha256.lower().strip()
        self.max_upload_bytes = max_upload_bytes
        self.on_log = on_log
        self.on_state_change = on_state_change

        self.root_dir: Path = root_dir.resolve()
        if not self.root_dir.is_dir():
            self.root_dir.mkdir(parents=True, exist_ok=True)
        self.server_id: str = ""
        self.paired_devices: Dict[str, Dict[str, Any]] = {}
        self.seen_nonces: Dict[str, float] = {}
        self.failed_pairs_by_ip: Dict[str, List[float]] = {}
        self.lockout_until_by_ip: Dict[str, float] = {}
        self.pairing_pin: str = self._generate_pin()
        self._load_persisted_state(override_root=(root_dir is not None))
        if not self.server_id:
            self.server_id = uuid.uuid4().hex
            self._save_persisted_state()

    def _generate_pin(self) -> str:
        return f"{secrets.randbelow(1_000_000):06d}"

    def _load_persisted_state(self, override_root: bool) -> None:
        if not self.state_file.is_file():
            return
        try:
            with open(self.state_file, "r", encoding="utf-8") as fh:
                data = json.load(fh)
            saved_id = data.get("serverId")
            if isinstance(saved_id, str) and saved_id.strip():
                self.server_id = saved_id.strip()
            devices = data.get("pairedDevices")
            if isinstance(devices, dict):
                self.paired_devices = devices
            saved_root = data.get("rootDir")
            if not override_root and isinstance(saved_root, str) and saved_root.strip():
                candidate = Path(saved_root).expanduser()
                if candidate.is_dir():
                    self.root_dir = candidate.resolve()
        except Exception:
            pass

    def _save_persisted_state(self) -> None:
        try:
            self.state_file.parent.mkdir(parents=True, exist_ok=True)
            payload = {
                "serverId": self.server_id,
                "rootDir": str(self.root_dir),
                "pairedDevices": self.paired_devices,
            }
            tmp_path = self.state_file.with_suffix(".tmp")
            with open(tmp_path, "w", encoding="utf-8") as fh:
                json.dump(payload, fh, indent=2)
            try:
                os.chmod(tmp_path, 0o600)
            except OSError:
                pass
            os.replace(tmp_path, self.state_file)
        except Exception as exc:
            self.log(f"Warning: could not persist state: {exc}")

    def log(self, message: str) -> None:
        stamp = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
        line = f"[{stamp}] {message}"
        if sys.stdout is not None:
            try:
                print(line, flush=True)
            except Exception:
                pass
        append_log_file(line)
        cb = self.on_log
        if cb is not None:
            try:
                cb(line)
            except Exception:
                pass

    def notify_ui(self) -> None:
        cb = self.on_state_change
        if cb is not None:
            try:
                cb()
            except Exception:
                pass

    def get_root_label(self) -> str:
        with self.lock:
            name = self.root_dir.name.strip()
            if name:
                return name
            return str(self.root_dir).rstrip("\\/") or "PC Drive"

    def set_root_dir(self, new_dir: Path) -> None:
        resolved = new_dir.expanduser().resolve()
        if not resolved.is_dir():
            resolved.mkdir(parents=True, exist_ok=True)
        with self.lock:
            self.root_dir = resolved
            self._save_persisted_state()
        self.log(f"Shared PC folder changed to: {resolved}")
        self.notify_ui()

    def rotate_pin(self) -> str:
        with self.lock:
            self.pairing_pin = self._generate_pin()
            pin = self.pairing_pin
        self.log(f"New 6-digit pairing PIN generated: {pin}")
        self.notify_ui()
        return pin

    def revoke_all_devices(self) -> int:
        with self.lock:
            count = len(self.paired_devices)
            self.paired_devices.clear()
            self._save_persisted_state()
        self.log(f"Revoked {count} paired mobile device(s).")
        self.notify_ui()
        return count

    def revoke_device(self, device_id: str) -> bool:
        with self.lock:
            removed = self.paired_devices.pop(device_id, None) is not None
            if removed:
                self._save_persisted_state()
        if removed:
            self.log(f"Device unpaired: {device_id[:8]}...")
            self.notify_ui()
        return removed

    def get_free_space_bytes(self) -> int:
        with self.lock:
            root = self.root_dir
        try:
            return shutil.disk_usage(root).free
        except OSError:
            return -1

    def health_payload(self) -> Dict[str, Any]:
        with self.lock:
            return {
                "serverId": self.server_id,
                "serverName": self.server_name,
                "rootLabel": self.get_root_label(),
                "rootDir": str(self.root_dir),
                "protocolVersion": PROTOCOL_VERSION,
                "useHttps": self.use_https,
                "certFingerprintSha256": self.cert_fingerprint_sha256,
                "freeSpaceBytes": self.get_free_space_bytes(),
                "pairedDevicesCount": len(self.paired_devices),
            }

    def attempt_pair(self, client_ip: str, submitted_pin: str, device_name: str) -> Tuple[int, Dict[str, Any]]:
        now = time.time()
        with self.lock:
            lock_until = self.lockout_until_by_ip.get(client_ip, 0.0)
            if now < lock_until:
                wait_sec = int(lock_until - now) + 1
                return 429, {"error": f"Too many wrong PIN attempts. Try again in {wait_sec}s."}

            clean_pin = "".join(ch for ch in (submitted_pin or "") if ch.isdigit())[:6]
            if len(clean_pin) != 6 or not hmac.compare_digest(clean_pin, self.pairing_pin):
                attempts = [t for t in self.failed_pairs_by_ip.get(client_ip, []) if now - t < PAIR_LOCKOUT_SECONDS]
                attempts.append(now)
                self.failed_pairs_by_ip[client_ip] = attempts
                if len(attempts) >= PAIR_MAX_FAILURES:
                    self.lockout_until_by_ip[client_ip] = now + PAIR_LOCKOUT_SECONDS
                    self.log(f"SECURITY: Locked out {client_ip} for 5m after {PAIR_MAX_FAILURES} wrong PINs.")
                    return 429, {"error": "Too many wrong PIN attempts. Locked for 5 minutes."}
                remaining = PAIR_MAX_FAILURES - len(attempts)
                self.log(f"Wrong PIN attempt from {client_ip} ({remaining} tries left).")
                return 403, {"error": f"Incorrect 6-digit PIN ({remaining} tries left)."}

            # PIN matched: issue unique credentials and immediately rotate PIN
            self.failed_pairs_by_ip.pop(client_ip, None)
            self.lockout_until_by_ip.pop(client_ip, None)

            device_id = uuid.uuid4().hex
            device_token = secrets.token_urlsafe(32)
            signing_secret = secrets.token_hex(32)
            clean_device_name = (device_name or "DASMO Android").strip()[:64] or "DASMO Android"

            self.paired_devices[device_id] = {
                "deviceName": clean_device_name,
                "deviceToken": device_token,
                "signingSecret": signing_secret,
                "pairedAt": int(now * 1000),
                "lastIp": client_ip,
            }
            self.pairing_pin = self._generate_pin()
            self._save_persisted_state()

            response = {
                "serverId": self.server_id,
                "deviceId": device_id,
                "deviceToken": device_token,
                "signingSecret": signing_secret,
                "serverName": self.server_name,
                "rootLabel": self.get_root_label(),
                "certFingerprintSha256": self.cert_fingerprint_sha256,
            }

        self.log(f"Paired phone '{clean_device_name}' ({client_ip}). PIN automatically rotated.")
        self.notify_ui()
        return 200, response

    def verify_signed_request(
        self,
        method: str,
        canonical_path_and_query: str,
        headers: Any,
        expected_content_sha256: str,
    ) -> Tuple[Optional[str], Optional[Tuple[int, str]]]:
        """Verify Bearer token, device ID, timestamp window, nonce uniqueness, and HMAC-SHA256."""
        auth_header = (headers.get("Authorization") or "").strip()
        if not auth_header.startswith("Bearer "):
            return None, (401, "Missing Bearer authorization token.")
        token = auth_header[7:].strip()

        device_id = (headers.get("X-Dasmo-Device-Id") or "").strip()
        ts_str = (headers.get("X-Dasmo-Timestamp") or "").strip()
        nonce = (headers.get("X-Dasmo-Nonce") or "").strip()
        header_sha = (headers.get("X-Dasmo-Content-SHA256") or "").strip().lower()
        signature = (headers.get("X-Dasmo-Signature") or "").strip().lower()

        if not (device_id and ts_str and nonce and header_sha and signature):
            return None, (401, "Missing required security headers.")
        if len(nonce) < 16 or len(nonce) > 128:
            return None, (401, "Invalid request nonce.")
        if not hmac.compare_digest(header_sha, expected_content_sha256.lower()):
            return None, (400, "Content SHA-256 integrity mismatch.")

        try:
            ts_ms = int(ts_str)
        except ValueError:
            return None, (401, "Invalid timestamp.")

        now_ms = int(time.time() * 1000)
        if abs(now_ms - ts_ms) > MAX_TIMESTAMP_SKEW_MS:
            return None, (401, "Request timestamp expired. Check phone & PC clocks.")

        now_sec = time.time()
        with self.lock:
            device = self.paired_devices.get(device_id)
            if not device:
                return None, (401, "Device is not paired or was revoked on PC.")
            if not hmac.compare_digest(token, device.get("deviceToken", "")):
                return None, (401, "Invalid device token.")

            # Purge expired nonces
            cutoff = now_sec - NONCE_TTL_SECONDS
            if len(self.seen_nonces) > 512:
                self.seen_nonces = {k: v for k, v in self.seen_nonces.items() if v >= cutoff}
            nonce_key = f"{device_id}:{nonce}"
            if nonce_key in self.seen_nonces and self.seen_nonces[nonce_key] >= cutoff:
                return None, (401, "Replayed request rejected.")

            expected_sig = compute_request_signature(
                signing_secret=device.get("signingSecret", ""),
                method=method,
                canonical_path_and_query=canonical_path_and_query,
                timestamp_ms=ts_str,
                nonce=nonce,
                content_sha256_hex=header_sha,
            )
            if not hmac.compare_digest(signature, expected_sig):
                return None, (401, "Invalid HMAC request signature.")

            self.seen_nonces[nonce_key] = now_sec

        return device_id, None

    @staticmethod
    def _is_within_root(root_real: str, target_real: str) -> bool:
        root_norm = os.path.normcase(root_real)
        target_norm = os.path.normcase(target_real)
        root_prefix = root_norm if root_norm.endswith(os.sep) else (root_norm + os.sep)
        return target_norm == root_norm or target_norm.startswith(root_prefix)

    def resolve_jailed_path(self, relative_id: Optional[str]) -> Optional[Path]:
        """
        Resolve a sanitized relative path strictly inside self.root_dir.
        Handles both regular folders (D:\\DASMO_SCANS) and Windows drive roots (E:\\).
        Prevents path traversal and symlink escapes.
        """
        sanitized = sanitize_relative_path(relative_id)
        if sanitized is None:
            return None
        with self.lock:
            root_real = os.path.realpath(str(self.root_dir))
        if sanitized == ROOT_FOLDER_ID:
            return Path(root_real)

        parts = sanitized.split("/")
        candidate = os.path.join(root_real, *parts)

        # Reject symlinks anywhere along the resolved path inside root
        walk_path = root_real
        for part in parts:
            walk_path = os.path.join(walk_path, part)
            if os.path.islink(walk_path):
                return None

        target_real = os.path.realpath(candidate)
        if not self._is_within_root(root_real, target_real):
            return None
        return Path(target_real)

    def to_relative_id(self, full_path: Path) -> Optional[str]:
        with self.lock:
            root_real = os.path.realpath(str(self.root_dir))
        target_real = os.path.realpath(str(full_path))
        if os.path.normcase(target_real) == os.path.normcase(root_real):
            return ROOT_FOLDER_ID
        if not self._is_within_root(root_real, target_real):
            return None
        rel = os.path.relpath(target_real, root_real).replace("\\", "/")
        return sanitize_relative_path(rel)


class DasmoRequestHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "DasmoPcServer/1.0"

    @property
    def state(self) -> ServerState:
        return self.server.dasmo_state  # type: ignore[attr-defined]

    def log_message(self, format: str, *args: Any) -> None:
        # Suppress default stderr noise; structured logs go via ServerState.log
        return

    def _client_ip(self) -> str:
        return self.client_address[0] if self.client_address else ""

    def _enforce_lan_peer(self) -> bool:
        ip = self._client_ip()
        if not is_allowed_lan_ip(ip):
            self._send_json(403, {"error": "Connections are restricted to local Wi-Fi / LAN devices."})
            return False
        return True

    def _send_json(self, status_code: int, payload: Dict[str, Any]) -> None:
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status_code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(raw)

    def _read_body_bytes(self, max_bytes: int) -> Tuple[Optional[bytes], Optional[Tuple[int, str]]]:
        raw_len = self.headers.get("Content-Length")
        if raw_len is None:
            return b"", None
        try:
            length = int(raw_len)
        except ValueError:
            return None, (400, "Invalid Content-Length header.")
        if length < 0:
            return None, (400, "Negative Content-Length header.")
        if length > max_bytes:
            limit_mb = max_bytes // (1024 * 1024)
            return None, (413, f"Payload exceeds {limit_mb} MB limit.")
        if length == 0:
            return b"", None
        data = self.rfile.read(length)
        if len(data) != length:
            return None, (400, "Incomplete request body.")
        return data, None

    def do_GET(self) -> None:
        if not self._enforce_lan_peer():
            return
        parsed = urllib.parse.urlsplit(self.path)
        route = parsed.path
        query = urllib.parse.parse_qs(parsed.query, keep_blank_values=True)

        if route == "/api/v1/health":
            self._send_json(200, self.state.health_payload())
            return

        empty_sha = sha256_hex(b"")
        device_id, auth_err = self.state.verify_signed_request("GET", self.path, self.headers, empty_sha)
        if auth_err is not None:
            self._send_json(auth_err[0], {"error": auth_err[1]})
            return

        if route == "/api/v1/session":
            self._send_json(200, self.state.health_payload())
            return

        if route == "/api/v1/drives":
            with self.state.lock:
                current_root = self.state.root_dir
            drives = list_available_pc_drives(current_root)
            self._send_json(200, {
                "activeRootDir": str(current_root),
                "activeRootLabel": self.state.get_root_label(),
                "drives": drives,
            })
            return

        if route == "/api/v1/folders":
            parent_id = (query.get("parentId") or [ROOT_FOLDER_ID])[0]
            target_dir = self.state.resolve_jailed_path(parent_id)
            if target_dir is None or not target_dir.is_dir():
                self._send_json(404, {"error": "Folder not found on PC."})
                return
            hidden_system_names = {
                "$recycle.bin",
                "system volume information",
                "msocache",
                "recovery",
                "config.msi",
            }
            folders: List[Dict[str, str]] = []
            try:
                for entry in sorted(target_dir.iterdir(), key=lambda p: p.name.lower()):
                    try:
                        if entry.is_symlink() or not entry.is_dir():
                            continue
                        lower_name = entry.name.lower()
                        if entry.name.startswith(".") or entry.name.startswith("$") or lower_name in hidden_system_names:
                            continue
                        rel_id = self.state.to_relative_id(entry)
                        if rel_id and rel_id != ROOT_FOLDER_ID:
                            folders.append({"id": rel_id, "name": entry.name})
                    except OSError:
                        continue
            except PermissionError:
                self._send_json(403, {"error": "PC OS denied read permission on this folder."})
                return
            self._send_json(200, {"folders": folders})
            return

        if route == "/api/v1/files":
            folder_id = (query.get("folderId") or [ROOT_FOLDER_ID])[0]
            target_dir = self.state.resolve_jailed_path(folder_id)
            if target_dir is None or not target_dir.is_dir():
                self._send_json(404, {"error": "Folder not found on PC."})
                return
            files: List[Dict[str, Any]] = []
            try:
                entries = []
                for entry in target_dir.iterdir():
                    try:
                        if entry.is_symlink() or not entry.is_file():
                            continue
                        if entry.name.startswith(".") or entry.name.startswith("$") or entry.name.endswith(".dasmo_tmp"):
                            continue
                        st = entry.stat()
                    except OSError:
                        continue
                    entries.append((st.st_mtime, st.st_size, entry))
                entries.sort(key=lambda item: item[0], reverse=True)
                for mtime, size, entry in entries[:250]:
                    rel_id = self.state.to_relative_id(entry)
                    if not rel_id:
                        continue
                    mime, _ = mimetypes.guess_type(entry.name)
                    iso_time = datetime.datetime.fromtimestamp(
                        mtime, tz=datetime.timezone.utc
                    ).strftime("%Y-%m-%dT%H:%M:%SZ")
                    files.append({
                        "id": rel_id,
                        "name": entry.name,
                        "mimeType": mime or "application/octet-stream",
                        "size": size,
                        "modifiedTime": iso_time,
                    })
            except PermissionError:
                self._send_json(403, {"error": "PC OS denied read permission on this folder."})
                return
            self._send_json(200, {"files": files})
            return

        if route == "/api/v1/download":
            file_id = (query.get("fileId") or [""])[0]
            target_file = self.state.resolve_jailed_path(file_id)
            if target_file is None or not target_file.is_file() or target_file.is_symlink():
                self._send_json(404, {"error": "File not found on PC."})
                return
            try:
                file_size = target_file.stat().st_size
                mime, _ = mimetypes.guess_type(target_file.name)
                safe_disp_name = target_file.name.replace('"', "").replace("\r", "").replace("\n", "")
                self.send_response(200)
                self.send_header("Content-Type", mime or "application/octet-stream")
                self.send_header("Content-Length", str(file_size))
                self.send_header("Content-Disposition", f'inline; filename="{safe_disp_name}"')
                self.send_header("Cache-Control", "no-store")
                self.send_header("X-Content-Type-Options", "nosniff")
                self.end_headers()
                with open(target_file, "rb") as fh:
                    while True:
                        chunk = fh.read(64 * 1024)
                        if not chunk:
                            break
                        self.wfile.write(chunk)
                self.state.log(f"Viewed from phone: {file_id} ({format_bytes(file_size)})")
            except OSError as exc:
                self.state.log(f"Download error for {file_id}: {exc}")
            return

        self._send_json(404, {"error": "Unknown API endpoint."})

    def do_POST(self) -> None:
        if not self._enforce_lan_peer():
            return
        parsed = urllib.parse.urlsplit(self.path)
        route = parsed.path
        query = urllib.parse.parse_qs(parsed.query, keep_blank_values=True)

        if route == "/api/v1/pair":
            body, read_err = self._read_body_bytes(max_bytes=16 * 1024)
            if read_err is not None or body is None:
                code, msg = read_err or (400, "Invalid request body.")
                self._send_json(code, {"error": msg})
                return
            try:
                data = json.loads(body.decode("utf-8"))
            except Exception:
                self._send_json(400, {"error": "Invalid JSON pairing payload."})
                return
            status, payload = self.state.attempt_pair(
                client_ip=self._client_ip(),
                submitted_pin=str(data.get("pin", "")),
                device_name=str(data.get("deviceName", "DASMO Android")),
            )
            self._send_json(status, payload)
            return

        if route == "/api/v1/folders/create":
            body, read_err = self._read_body_bytes(max_bytes=16 * 1024)
            if read_err is not None or body is None:
                code, msg = read_err or (400, "Invalid request body.")
                self._send_json(code, {"error": msg})
                return
            body_sha = sha256_hex(body)
            _, auth_err = self.state.verify_signed_request("POST", self.path, self.headers, body_sha)
            if auth_err is not None:
                self._send_json(auth_err[0], {"error": auth_err[1]})
                return
            try:
                data = json.loads(body.decode("utf-8"))
            except Exception:
                self._send_json(400, {"error": "Invalid JSON payload."})
                return
            parent_id = str(data.get("parentId", ROOT_FOLDER_ID))
            folder_name = sanitize_single_name(str(data.get("name", "")))
            if not folder_name:
                self._send_json(400, {"error": "Invalid folder name."})
                return
            parent_dir = self.state.resolve_jailed_path(parent_id)
            if parent_dir is None or not parent_dir.is_dir():
                self._send_json(404, {"error": "Parent folder not found."})
                return
            new_rel = folder_name if sanitize_relative_path(parent_id) == ROOT_FOLDER_ID else f"{sanitize_relative_path(parent_id)}/{folder_name}"
            target_dir = self.state.resolve_jailed_path(new_rel)
            if target_dir is None:
                self._send_json(400, {"error": "Unsafe folder path rejected."})
                return
            try:
                target_dir.mkdir(parents=False, exist_ok=True)
            except OSError as exc:
                self._send_json(500, {"error": f"Could not create folder: {exc}"})
                return
            rel_id = self.state.to_relative_id(target_dir)
            self.state.log(f"Folder ready: {rel_id}")
            self._send_json(200, {"id": rel_id, "name": target_dir.name})
            return

        if route == "/api/v1/upload":
            # Allow slightly above max_upload_bytes for multipart framing headers
            body, read_err = self._read_body_bytes(max_bytes=self.state.max_upload_bytes + (2 * 1024 * 1024))
            if read_err is not None or body is None:
                code, msg = read_err or (400, "Invalid upload body.")
                self._send_json(code, {"error": msg})
                return

            extracted = extract_multipart_file(self.headers.get("Content-Type", ""), body, field_name="file")
            if extracted is None:
                self._send_json(400, {"error": "Missing multipart 'file' upload field."})
                return
            _, file_bytes = extracted
            if len(file_bytes) > self.state.max_upload_bytes:
                limit_mb = self.state.max_upload_bytes // (1024 * 1024)
                self._send_json(413, {"error": f"File exceeds {limit_mb} MB limit."})
                return

            file_sha = sha256_hex(file_bytes)
            _, auth_err = self.state.verify_signed_request("POST", self.path, self.headers, file_sha)
            if auth_err is not None:
                self._send_json(auth_err[0], {"error": auth_err[1]})
                return

            parent_id = (query.get("parentId") or [ROOT_FOLDER_ID])[0]
            raw_file_name = (query.get("fileName") or [""])[0]
            raw_old_name = (query.get("oldFileName") or [""])[0]

            safe_parent = sanitize_relative_path(parent_id)
            safe_file_name = sanitize_single_name(raw_file_name)
            if safe_parent is None or not safe_file_name:
                self._send_json(400, {"error": "Invalid upload folder or file name."})
                return

            parent_dir = self.state.resolve_jailed_path(safe_parent)
            if parent_dir is None:
                self._send_json(400, {"error": "Unsafe target folder."})
                return
            try:
                if not parent_dir.is_dir():
                    parent_dir.mkdir(parents=True, exist_ok=True)
            except OSError as exc:
                self._send_json(500, {"error": f"Could not prepare folder: {exc}"})
                return

            rel_file_path = safe_file_name if safe_parent == ROOT_FOLDER_ID else f"{safe_parent}/{safe_file_name}"
            dest_file = self.state.resolve_jailed_path(rel_file_path)
            if dest_file is None:
                self._send_json(400, {"error": "Unsafe destination file path."})
                return

            # Atomic write via temporary file in destination directory
            tmp_path: Optional[Path] = None
            try:
                fd, tmp_name = tempfile.mkstemp(prefix=".dasmo_upload_", suffix=".dasmo_tmp", dir=str(parent_dir))
                tmp_path = Path(tmp_name)
                with os.fdopen(fd, "wb") as fh:
                    fh.write(file_bytes)
                os.replace(tmp_path, dest_file)
                tmp_path = None
            except OSError as exc:
                if tmp_path is not None:
                    try:
                        tmp_path.unlink(missing_ok=True)
                    except OSError:
                        pass
                self._send_json(500, {"error": f"Failed saving file on PC: {exc}"})
                return

            # Cleanly remove old file on rename/overwrite if provided
            if raw_old_name:
                safe_old = sanitize_single_name(raw_old_name)
                if safe_old and safe_old != safe_file_name:
                    old_rel = safe_old if safe_parent == ROOT_FOLDER_ID else f"{safe_parent}/{safe_old}"
                    old_path = self.state.resolve_jailed_path(old_rel)
                    if old_path is not None and old_path.is_file() and not old_path.is_symlink():
                        try:
                            old_path.unlink()
                        except OSError:
                            pass

            saved_id = self.state.to_relative_id(dest_file) or rel_file_path
            self.state.log(f"Received: {saved_id} ({format_bytes(len(file_bytes))})")
            self._send_json(200, {"ok": True, "id": saved_id, "size": len(file_bytes)})
            return

        if route == "/api/v1/set-root":
            body, read_err = self._read_body_bytes(max_bytes=16 * 1024)
            if read_err is not None or body is None:
                code, msg = read_err or (400, "Invalid request body.")
                self._send_json(code, {"error": msg})
                return
            body_sha = sha256_hex(body)
            _, auth_err = self.state.verify_signed_request("POST", self.path, self.headers, body_sha)
            if auth_err is not None:
                self._send_json(auth_err[0], {"error": auth_err[1]})
                return
            try:
                data = json.loads(body.decode("utf-8"))
            except Exception:
                self._send_json(400, {"error": "Invalid JSON payload."})
                return
            raw_root = str(data.get("rootPath", "")).strip()
            if not raw_root or "\x00" in raw_root:
                self._send_json(400, {"error": "Invalid target PC drive or folder path."})
                return
            try:
                target_path = Path(raw_root).expanduser()
                if not target_path.exists() or not target_path.is_dir():
                    self._send_json(404, {"error": f"PC drive/folder not available: {raw_root}"})
                    return
                resolved_target = target_path.resolve()
                # Ensure readable before switching active root
                os.listdir(resolved_target)
            except OSError as exc:
                self._send_json(403, {"error": f"Cannot access PC drive/folder: {exc}"})
                return
            self.state.set_root_dir(resolved_target)
            self._send_json(200, self.state.health_payload())
            return

        if route == "/api/v1/unpair":
            empty_sha = sha256_hex(b"")
            device_id, auth_err = self.state.verify_signed_request("POST", self.path, self.headers, empty_sha)
            if auth_err is not None:
                self._send_json(auth_err[0], {"error": auth_err[1]})
                return
            if device_id:
                self.state.revoke_device(device_id)
            self._send_json(200, {"ok": True})
            return

        self._send_json(404, {"error": "Unknown API endpoint."})


class DasmoHttpServer(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True

    def __init__(self, server_address: Tuple[str, int], state: ServerState):
        self.dasmo_state = state
        super().__init__(server_address, DasmoRequestHandler)


class LanDiscoveryResponder(threading.Thread):
    """Responds to DASMO_PC_DISCOVER_V1 UDP broadcasts on port 45890 from LAN devices."""

    def __init__(self, state: ServerState):
        super().__init__(daemon=True, name="DasmoLanDiscovery")
        self.state = state
        self.stop_event = threading.Event()
        self.sock: Optional[socket.socket] = None

    def run(self) -> None:
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            sock.bind(("0.0.0.0", DISCOVERY_UDP_PORT))
            sock.settimeout(1.0)
            self.sock = sock
            self.state.log(f"Wi-Fi auto-discovery listening on UDP port {DISCOVERY_UDP_PORT}.")
        except OSError as exc:
            self.state.log(f"Wi-Fi auto-discovery unavailable on UDP {DISCOVERY_UDP_PORT}: {exc}")
            return

        while not self.stop_event.is_set():
            try:
                data, addr = sock.recvfrom(1024)
            except socket.timeout:
                continue
            except OSError:
                break

            sender_ip = addr[0]
            if not is_allowed_lan_ip(sender_ip):
                continue
            if data.decode("utf-8", errors="ignore").strip() != DISCOVERY_MAGIC_REQUEST:
                continue

            reply = {
                "service": "dasmo-pc-server",
                "serverId": self.state.server_id,
                "serverName": self.state.server_name,
                "host": detect_lan_ipv4(peer_ip=sender_ip),
                "port": self.state.port,
                "useHttps": self.state.use_https,
                "rootLabel": self.state.get_root_label(),
                "certFingerprintSha256": self.state.cert_fingerprint_sha256,
            }
            try:
                sock.sendto(json.dumps(reply).encode("utf-8"), addr)
            except OSError:
                pass

        try:
            sock.close()
        except OSError:
            pass

    def stop(self) -> None:
        self.stop_event.set()
        if self.sock is not None:
            try:
                self.sock.close()
            except OSError:
                pass


def open_folder_in_explorer(folder_path: Path) -> None:
    try:
        system = platform.system()
        if system == "Windows":
            os.startfile(str(folder_path))  # type: ignore[attr-defined]
        elif system == "Darwin":
            subprocess.Popen(["open", str(folder_path)])
        else:
            subprocess.Popen(["xdg-open", str(folder_path)])
    except Exception:
        pass


def launch_gui(
    state: ServerState,
    http_server: DasmoHttpServer,
    discovery: LanDiscoveryResponder,
    cert_path: str = "",
    key_path: str = "",
) -> None:
    import tkinter as tk
    from tkinter import filedialog, messagebox, scrolledtext

    root = tk.Tk()
    root.title("DASMO PC Local Drive Server")
    root.geometry("740x560")
    root.minsize(680, 500)
    root.configure(bg="#0F172A")

    lan_ip = detect_lan_ipv4()
    scheme = "HTTPS" if state.use_https else "HTTP (HMAC-Signed LAN)"

    # Header bar
    header = tk.Frame(root, bg="#1E293B", padx=18, pady=14)
    header.pack(fill="x")
    tk.Label(
        header,
        text="DASMO PC LOCAL DRIVE",
        font=("Segoe UI", 14, "bold"),
        fg="#38BDF8",
        bg="#1E293B",
    ).pack(anchor="w")
    tk.Label(
        header,
        text=f"ONLINE • {scheme} • Private Wi-Fi LAN Only",
        font=("Segoe UI", 9, "bold"),
        fg="#4ADE80",
        bg="#1E293B",
    ).pack(anchor="w", pady=(2, 0))

    body = tk.Frame(root, bg="#0F172A", padx=18, pady=14)
    body.pack(fill="both", expand=True)

    # Connection & PIN Card
    conn_card = tk.Frame(body, bg="#1E293B", padx=16, pady=14, highlightbackground="#334155", highlightthickness=1)
    conn_card.pack(fill="x", pady=(0, 12))

    left_col = tk.Frame(conn_card, bg="#1E293B")
    left_col.pack(side="left", fill="x", expand=True)
    tk.Label(left_col, text="PC WI-FI ADDRESS", font=("Segoe UI", 8, "bold"), fg="#94A3B8", bg="#1E293B").pack(anchor="w")
    addr_var = tk.StringVar(value=f"{lan_ip}:{state.port}")
    tk.Label(left_col, textvariable=addr_var, font=("Consolas", 16, "bold"), fg="#F8FAFC", bg="#1E293B").pack(anchor="w", pady=(2, 6))
    paired_var = tk.StringVar()
    tk.Label(left_col, textvariable=paired_var, font=("Segoe UI", 9), fg="#CBD5E1", bg="#1E293B").pack(anchor="w")

    right_col = tk.Frame(conn_card, bg="#0F172A", padx=16, pady=10, highlightbackground="#0284C7", highlightthickness=1)
    right_col.pack(side="right")
    tk.Label(right_col, text="6-DIGIT PAIRING PIN", font=("Segoe UI", 8, "bold"), fg="#38BDF8", bg="#0F172A").pack()
    pin_var = tk.StringVar()
    tk.Label(right_col, textvariable=pin_var, font=("Consolas", 22, "bold"), fg="#FDE047", bg="#0F172A").pack(pady=(2, 4))
    tk.Button(
        right_col,
        text="New PIN",
        command=state.rotate_pin,
        bg="#0284C7",
        fg="white",
        activebackground="#0369A1",
        relief="flat",
        padx=10,
        pady=3,
        font=("Segoe UI", 9, "bold"),
        cursor="hand2",
    ).pack()

    # Shared Folder Card
    folder_card = tk.Frame(body, bg="#1E293B", padx=16, pady=12, highlightbackground="#334155", highlightthickness=1)
    folder_card.pack(fill="x", pady=(0, 12))
    tk.Label(folder_card, text="SHARED PC FOLDER / DRIVE", font=("Segoe UI", 8, "bold"), fg="#94A3B8", bg="#1E293B").pack(anchor="w")
    folder_var = tk.StringVar()
    tk.Label(folder_card, textvariable=folder_var, font=("Consolas", 10, "bold"), fg="#E2E8F0", bg="#1E293B", wraplength=600, justify="left").pack(anchor="w", pady=(3, 8))

    btn_row = tk.Frame(folder_card, bg="#1E293B")
    btn_row.pack(fill="x")

    def choose_folder() -> None:
        chosen = filedialog.askdirectory(initialdir=str(state.root_dir), title="Select PC Drive or Folder to Share with Phone")
        if chosen:
            state.set_root_dir(Path(chosen))

    def revoke_all() -> None:
        if messagebox.askyesno("Revoke All Phones", "Disconnect all paired phones? They will need the new 6-digit PIN to reconnect."):
            state.revoke_all_devices()
            state.rotate_pin()

    autostart_var = tk.StringVar()
    autostart_btn = tk.Button(
        btn_row, textvariable=autostart_var,
        bg="#0F766E", fg="white", activebackground="#115E59", relief="flat",
        padx=10, pady=6, font=("Segoe UI", 9, "bold"), cursor="hand2"
    )

    def refresh_autostart_button() -> None:
        if platform.system() != "Windows":
            autostart_var.set("Auto-Start (Win Only)")
            autostart_btn.configure(bg="#475569")
        elif is_windows_autostart_enabled():
            autostart_var.set("Auto-Start: ON")
            autostart_btn.configure(bg="#059669", activebackground="#047857")
        else:
            autostart_var.set("Auto-Start: OFF")
            autostart_btn.configure(bg="#475569", activebackground="#334155")

    def toggle_autostart() -> None:
        if platform.system() != "Windows":
            messagebox.showinfo(
                "Auto-Start on Boot",
                "One-click auto-start is supported on Windows.\n\nOn Linux/macOS, add this command to crontab (@reboot) or LaunchAgents:\npython3 dasmo_pc_server.py --headless"
            )
            return
        if is_windows_autostart_enabled():
            ok, msg = uninstall_windows_autostart()
        else:
            # Omit --root so auto-start always restores the latest saved drive/folder from state.json
            ok, msg = install_windows_autostart(
                script_path=Path(__file__),
                root_dir=None,
                port=state.port,
                server_name=state.server_name,
                use_https=state.use_https,
                cert_path=cert_path,
                key_path=key_path,
            )
        refresh_autostart_button()
        if ok:
            state.log(msg.splitlines()[0])
            messagebox.showinfo("Windows Auto-Start", msg)
        else:
            messagebox.showerror("Windows Auto-Start Error", msg)

    autostart_btn.configure(command=toggle_autostart)
    refresh_autostart_button()

    tk.Button(
        btn_row, text="Change Shared Folder...", command=choose_folder,
        bg="#2563EB", fg="white", activebackground="#1D4ED8", relief="flat",
        padx=12, pady=6, font=("Segoe UI", 9, "bold"), cursor="hand2"
    ).pack(side="left", padx=(0, 8))
    tk.Button(
        btn_row, text="Open Folder", command=lambda: open_folder_in_explorer(state.root_dir),
        bg="#334155", fg="white", activebackground="#475569", relief="flat",
        padx=12, pady=6, font=("Segoe UI", 9), cursor="hand2"
    ).pack(side="left", padx=(0, 8))
    autostart_btn.pack(side="left", padx=(0, 8))
    tk.Button(
        btn_row, text="Revoke All Phones", command=revoke_all,
        bg="#991B1B", fg="white", activebackground="#7F1D1D", relief="flat",
        padx=12, pady=6, font=("Segoe UI", 9, "bold"), cursor="hand2"
    ).pack(side="right")

    # Live Activity Log
    tk.Label(body, text="LIVE TRANSFER & SECURITY LOG", font=("Segoe UI", 8, "bold"), fg="#94A3B8", bg="#0F172A").pack(anchor="w", pady=(2, 4))
    log_box = scrolledtext.ScrolledText(
        body, height=11, bg="#020617", fg="#E2E8F0", insertbackground="white",
        font=("Consolas", 9), relief="flat", state="disabled"
    )
    log_box.pack(fill="both", expand=True)

    def refresh_labels() -> None:
        with state.lock:
            p = state.pairing_pin
            pin_var.set(f"{p[:3]} {p[3:]}")
            folder_var.set(str(state.root_dir))
            free_str = format_bytes(state.get_free_space_bytes())
            paired_var.set(f"PC Name: {state.server_name}  •  Paired Phones: {len(state.paired_devices)}  •  Free: {free_str}")

    def append_log_ui(line: str) -> None:
        log_box.configure(state="normal")
        log_box.insert("end", line + "\n")
        log_box.see("end")
        log_box.configure(state="disabled")

    state.on_log = lambda line: root.after(0, append_log_ui, line)
    state.on_state_change = lambda: root.after(0, refresh_labels)
    refresh_labels()
    append_log_ui(f"Server ready on {lan_ip}:{state.port}. Open DASMO Android -> Sync -> PC Local Drive.")

    def on_close() -> None:
        discovery.stop()
        threading.Thread(target=http_server.shutdown, daemon=True).start()
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", on_close)
    root.mainloop()


def parse_args(argv: Optional[List[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="DASMO Cyber Cafe Tool — Local PC Drive Server")
    parser.add_argument("--root", type=str, default="", help="PC folder or drive to share (e.g. D:\\DASMO_SCANS)")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"TCP port (default: {DEFAULT_PORT})")
    parser.add_argument("--name", type=str, default=socket.gethostname(), help="Friendly PC display name")
    parser.add_argument("--headless", action="store_true", help="Run silently without desktop GUI window")
    parser.add_argument("--https", action="store_true", help="Enable HTTPS TLS (requires --cert and --key)")
    parser.add_argument("--cert", type=str, default="", help="Path to PEM TLS certificate")
    parser.add_argument("--key", type=str, default="", help="Path to PEM TLS private key")
    parser.add_argument("--max-upload-mb", type=int, default=DEFAULT_MAX_UPLOAD_MB, help="Max file size in MB")
    parser.add_argument("--install-autostart", action="store_true", help="Register server to start automatically on Windows boot/login")
    parser.add_argument("--uninstall-autostart", action="store_true", help="Remove server from Windows automatic startup")
    parser.add_argument("--autostart-status", action="store_true", help="Print whether Windows auto-start is enabled")
    return parser.parse_args(argv)


def main(argv: Optional[List[str]] = None) -> int:
    args = parse_args(argv)
    if args.port < 1024 or args.port > 65535:
        if sys.stderr is not None:
            print("Error: --port must be between 1024 and 65535.", file=sys.stderr)
        return 1

    if args.autostart_status:
        cmd = get_windows_autostart_command()
        if cmd:
            print(f"Auto-start: ENABLED\nCommand: {cmd}")
        else:
            print("Auto-start: DISABLED")
        return 0

    if args.uninstall_autostart:
        ok, msg = uninstall_windows_autostart()
        print(msg)
        return 0 if ok else 1

    if args.install_autostart:
        root_override = Path(args.root).expanduser() if args.root.strip() else None
        ok, msg = install_windows_autostart(
            script_path=Path(__file__),
            root_dir=root_override,
            port=args.port,
            server_name=args.name,
            use_https=args.https,
            cert_path=args.cert,
            key_path=args.key,
        )
        print(msg)
        return 0 if ok else 1

    cert_fp = ""
    if args.https:
        if not args.cert or not args.key or not os.path.isfile(args.cert) or not os.path.isfile(args.key):
            if sys.stderr is not None:
                print("Error: --https requires valid --cert and --key PEM files.", file=sys.stderr)
            return 1
        cert_fp = compute_cert_fingerprint_sha256(args.cert)

    # Resolve initial root folder (CLI --root > saved state > ~/Documents/DASMO_PC_DRIVE)
    state_file = default_state_file_path()
    initial_root: Optional[Path] = None
    explicit_root = False
    if args.root.strip():
        initial_root = Path(args.root).expanduser()
        explicit_root = True
    elif state_file.is_file():
        try:
            saved = json.loads(state_file.read_text(encoding="utf-8")).get("rootDir", "")
            if saved and Path(saved).is_dir():
                initial_root = Path(saved)
        except Exception:
            pass
    if initial_root is None:
        initial_root = default_shared_root_dir()

    state = ServerState(
        root_dir=initial_root,
        port=args.port,
        server_name=args.name,
        use_https=args.https,
        cert_fingerprint_sha256=cert_fp,
        max_upload_bytes=max(5, args.max_upload_mb) * 1024 * 1024,
        state_file=state_file,
    )
    if explicit_root:
        state.set_root_dir(initial_root)

    try:
        http_server = DasmoHttpServer(("0.0.0.0", args.port), state)
    except OSError as exc:
        already_running = check_existing_local_server(args.port)
        msg = (
            f"DASMO PC Server is already running in the background on port {args.port}!"
            if already_running
            else f"Could not start server on port {args.port}: {exc}"
        )
        state.log(msg)
        if not args.headless:
            try:
                import tkinter as tk
                from tkinter import messagebox
                _r = tk.Tk()
                _r.withdraw()
                messagebox.showinfo("DASMO PC Server", msg)
                _r.destroy()
            except Exception:
                pass
        return 0 if already_running else 1

    if args.https:
        ssl_ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ssl_ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ssl_ctx.load_cert_chain(certfile=args.cert, keyfile=args.key)
        http_server.socket = ssl_ctx.wrap_socket(http_server.socket, server_side=True)

    discovery = LanDiscoveryResponder(state)
    discovery.start()

    lan_ip = detect_lan_ipv4()
    banner = (
        f"Server started | name={state.server_name} | id={state.server_id[:8]} | "
        f"addr={lan_ip}:{state.port} ({'HTTPS' if state.use_https else 'HTTP+HMAC'}) | "
        f"root={state.root_dir} | paired={len(state.paired_devices)}"
    )
    state.log(banner)
    if sys.stdout is not None:
        print("=" * 62)
        print("  DASMO CYBER CAFE — LOCAL PC DRIVE SERVER")
        print("=" * 62)
        print(f"  PC Name       : {state.server_name}")
        print(f"  Wi-Fi Address : {lan_ip}:{state.port} ({'HTTPS' if state.use_https else 'HTTP + HMAC'})")
        print(f"  Shared Folder : {state.root_dir}")
        print(f"  6-Digit PIN   : {state.pairing_pin}")
        print(f"  Auto-Start    : {'ON (Windows Startup)' if is_windows_autostart_enabled() else 'OFF'}")
        if cert_fp:
            print(f"  TLS SHA-256   : {cert_fp}")
        print("=" * 62)

    if args.headless:
        try:
            http_server.serve_forever()
        except KeyboardInterrupt:
            state.log("Stopping DASMO PC Server...")
        finally:
            discovery.stop()
            http_server.server_close()
        return 0

    server_thread = threading.Thread(target=http_server.serve_forever, daemon=True, name="DasmoHttp")
    server_thread.start()
    try:
        launch_gui(state, http_server, discovery, cert_path=args.cert, key_path=args.key)
    except Exception as exc:
        state.log(f"Desktop window unavailable ({exc}); running in background mode.")
        try:
            while server_thread.is_alive():
                time.sleep(0.5)
        except KeyboardInterrupt:
            pass
    finally:
        discovery.stop()
        http_server.shutdown()
        http_server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
