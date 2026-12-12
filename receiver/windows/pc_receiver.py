#!/usr/bin/env python3
"""
HomeRemote - Windows receiver
=============================
Listens on your LAN for commands from the HomeRemote Android app and performs them
(mouse, keyboard, media keys, lock / sleep / shutdown ...).

* Pure Python 3.8+ standard library - no pip install needed.
* Protocol: newline-delimited JSON over TCP (default port 8765).
  The first message must be {"cmd":"auth","token":"<token>"}.
* A UDP responder on port 8766 lets the app's "Scan network" button find this PC.

Run:   py -3 pc_receiver.py            (prints the token to enter in the app)
Test:  python pc_receiver.py --dry-run (works on any OS; only prints actions)
"""
import argparse
import ctypes
import hmac
import json
import os
import secrets
import socket
import socketserver
import subprocess
import sys
import threading
import time

IS_WINDOWS = sys.platform == "win32"
DEFAULT_PORT = 8765
DISCOVERY_PORT = 8766

# --------------------------------------------------------------------------- config


def config_path():
    base = os.environ.get("APPDATA") or os.path.expanduser("~")
    return os.path.join(base, "HomeRemote", "receiver.json")


def load_config():
    try:
        with open(config_path(), "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def save_config(cfg):
    path = config_path()
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(cfg, f, indent=2)
    except OSError as e:
        print("Warning: could not save config:", e)


# --------------------------------------------------------------------------- key tables

VK = {
    "backspace": 0x08, "tab": 0x09, "enter": 0x0D, "esc": 0x1B, "space": 0x20,
    "pageup": 0x21, "pagedown": 0x22, "end": 0x23, "home": 0x24,
    "left": 0x25, "up": 0x26, "right": 0x27, "down": 0x28,
    "insert": 0x2D, "delete": 0x2E,
    "shift": 0x10, "ctrl": 0x11, "alt": 0x12, "win": 0x5B,
    "mute": 0xAD, "volume_down": 0xAE, "volume_up": 0xAF,
    "next": 0xB0, "prev": 0xB1, "stop": 0xB2, "play_pause": 0xB3,
}
for _i in range(1, 13):
    VK["f%d" % _i] = 0x70 + _i - 1
for _c in "abcdefghijklmnopqrstuvwxyz0123456789":
    VK[_c] = ord(_c.upper())

EXTENDED = {0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28, 0x2D, 0x2E, 0x5B}


# --------------------------------------------------------------------------- backends


class DryRunBackend:
    """Prints what would happen. Lets you test the protocol on any OS."""

    def _p(self, *a):
        print("[dry-run]", *a)

    def move(self, dx, dy): self._p("move", dx, dy)
    def click(self, button, double): self._p("click", button, "double" if double else "")
    def scroll(self, amount): self._p("scroll", amount)
    def text(self, s): self._p("text", repr(s))
    def key(self, name): self._p("key", name)
    def combo(self, names): self._p("combo", names)
    def power(self, action): self._p("power", action)


class WindowsBackend:
    INPUT_MOUSE, INPUT_KEYBOARD = 0, 1
    MOUSEEVENTF_MOVE = 0x0001
    MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP = 0x0002, 0x0004
    MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP = 0x0008, 0x0010
    MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP = 0x0020, 0x0040
    MOUSEEVENTF_WHEEL = 0x0800
    KEYEVENTF_EXTENDEDKEY, KEYEVENTF_KEYUP, KEYEVENTF_UNICODE = 0x0001, 0x0002, 0x0004

    def __init__(self):
        from ctypes import wintypes
        self.user32 = ctypes.windll.user32
        ulong_ptr = ctypes.c_size_t

        class MOUSEINPUT(ctypes.Structure):
            _fields_ = [("dx", wintypes.LONG), ("dy", wintypes.LONG), ("mouseData", wintypes.DWORD),
                        ("dwFlags", wintypes.DWORD), ("time", wintypes.DWORD), ("dwExtraInfo", ulong_ptr)]

        class KEYBDINPUT(ctypes.Structure):
            _fields_ = [("wVk", wintypes.WORD), ("wScan", wintypes.WORD), ("dwFlags", wintypes.DWORD),
                        ("time", wintypes.DWORD), ("dwExtraInfo", ulong_ptr)]

        class _U(ctypes.Union):
            _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT)]

        class INPUT(ctypes.Structure):
            _anonymous_ = ("u",)
            _fields_ = [("type", wintypes.DWORD), ("u", _U)]

        self.MOUSEINPUT, self.KEYBDINPUT, self.INPUT = MOUSEINPUT, KEYBDINPUT, INPUT
        self.user32.SendInput.argtypes = [wintypes.UINT, ctypes.POINTER(INPUT), ctypes.c_int]
        self.user32.SendInput.restype = wintypes.UINT

    # -- low level
    def _send(self, *inputs):
        arr = (self.INPUT * len(inputs))(*inputs)
        self.user32.SendInput(len(inputs), arr, ctypes.sizeof(self.INPUT))

    def _mouse(self, flags, data=0, dx=0, dy=0):
        i = self.INPUT(type=self.INPUT_MOUSE)
        i.mi = self.MOUSEINPUT(dx, dy, data & 0xFFFFFFFF, flags, 0, 0)
        return i

    def _kbd(self, vk=0, scan=0, flags=0):
        i = self.INPUT(type=self.INPUT_KEYBOARD)
        i.ki = self.KEYBDINPUT(vk, scan, flags, 0, 0)
        return i

    def _vk_input(self, vk, up):
        flags = (self.KEYEVENTF_KEYUP if up else 0) | (self.KEYEVENTF_EXTENDEDKEY if vk in EXTENDED else 0)
        return self._kbd(vk=vk, flags=flags)

    # -- API
    def move(self, dx, dy):
        self._send(self._mouse(self.MOUSEEVENTF_MOVE, dx=int(dx), dy=int(dy)))

    def click(self, button, double):
        down, up = {
            "left": (self.MOUSEEVENTF_LEFTDOWN, self.MOUSEEVENTF_LEFTUP),
            "right": (self.MOUSEEVENTF_RIGHTDOWN, self.MOUSEEVENTF_RIGHTUP),
            "middle": (self.MOUSEEVENTF_MIDDLEDOWN, self.MOUSEEVENTF_MIDDLEUP),
        }.get(button, (self.MOUSEEVENTF_LEFTDOWN, self.MOUSEEVENTF_LEFTUP))
        for _ in range(2 if double else 1):
            self._send(self._mouse(down), self._mouse(up))

    def scroll(self, amount):
        amount = max(-1200, min(1200, int(amount)))
        if amount:
            self._send(self._mouse(self.MOUSEEVENTF_WHEEL, data=amount))

    def text(self, s):
        data = s[:2000].replace("\r\n", "\n").encode("utf-16-le")
        units = [int.from_bytes(data[i:i + 2], "little") for i in range(0, len(data), 2)]
        for u in units:
            if u == 0x0A:
                self.key("enter")
                continue
            self._send(self._kbd(scan=u, flags=self.KEYEVENTF_UNICODE),
                       self._kbd(scan=u, flags=self.KEYEVENTF_UNICODE | self.KEYEVENTF_KEYUP))

    def key(self, name):
        vk = VK.get(name.lower())
        if vk is None:
            raise ValueError("unknown key: %s" % name)
        self._send(self._vk_input(vk, False), self._vk_input(vk, True))

    def combo(self, names):
        vks = []
        for n in names:
            vk = VK.get(str(n).lower())
            if vk is None:
                raise ValueError("unknown key: %s" % n)
            vks.append(vk)
        self._send(*([self._vk_input(v, False) for v in vks] + [self._vk_input(v, True) for v in reversed(vks)]))

    def power(self, action):
        def later(fn):
            threading.Timer(0.5, fn).start()  # let the reply reach the phone first

        if action == "lock":
            self.user32.LockWorkStation()
        elif action == "sleep":
            later(lambda: ctypes.windll.powrprof.SetSuspendState(0, 0, 0))
        elif action == "hibernate":
            later(lambda: ctypes.windll.powrprof.SetSuspendState(1, 0, 0))
        elif action == "screen_off":
            self.user32.PostMessageW(0xFFFF, 0x0112, 0xF170, 2)  # WM_SYSCOMMAND / SC_MONITORPOWER off
        elif action == "shutdown":
            subprocess.Popen(["shutdown", "/s", "/t", "5"])
        elif action == "restart":
            subprocess.Popen(["shutdown", "/r", "/t", "5"])
        elif action == "cancel":
            subprocess.Popen(["shutdown", "/a"])
        else:
            raise ValueError("unknown power action: %s" % action)


# --------------------------------------------------------------------------- server

BACKEND = None
TOKEN = ""


def dispatch(msg):
    cmd = msg.get("cmd")
    b = BACKEND
    if cmd == "move":
        b.move(int(msg.get("dx", 0)), int(msg.get("dy", 0)))
    elif cmd == "click":
        b.click(str(msg.get("button", "left")), bool(msg.get("double", False)))
    elif cmd == "scroll":
        b.scroll(int(msg.get("amount", 0)))
    elif cmd == "text":
        b.text(str(msg.get("text", "")))
    elif cmd == "key":
        b.key(str(msg.get("key", "")))
    elif cmd == "combo":
        b.combo(list(msg.get("keys", [])))
    elif cmd == "power":
        b.power(str(msg.get("action", "")))
    elif cmd == "ping":
        pass
    else:
        raise ValueError("unknown command: %s" % cmd)


class Handler(socketserver.StreamRequestHandler):
    def reply(self, obj):
        self.wfile.write((json.dumps(obj) + "\n").encode("utf-8"))

    def handle(self):
        peer = self.client_address[0]
        try:
            self.request.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            self.request.settimeout(10)  # must authenticate quickly
            authed = False
            for raw in self.rfile:
                try:
                    msg = json.loads(raw.decode("utf-8"))
                except ValueError:
                    self.reply({"ok": False, "error": "bad json"})
                    continue
                if not authed:
                    ok = msg.get("cmd") == "auth" and hmac.compare_digest(
                        str(msg.get("token", "")).encode(), TOKEN.encode())
                    if not ok:
                        print("[%s] authentication FAILED" % peer)
                        self.reply({"ok": False, "error": "Wrong token"})
                        return
                    authed = True
                    self.request.settimeout(None)
                    print("[%s] connected" % peer)
                    self.reply({"ok": True, "name": socket.gethostname()})
                    continue
                try:
                    dispatch(msg)
                    if msg.get("cmd") not in ("move", "scroll"):
                        self.reply({"ok": True})
                except Exception as e:  # keep the connection alive on bad commands
                    print("[%s] command error: %s" % (peer, e))
                    self.reply({"ok": False, "error": str(e)})
        except (OSError, ValueError):
            pass
        finally:
            print("[%s] disconnected" % peer)


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


def discovery_responder(port):
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("", DISCOVERY_PORT))
    except OSError as e:
        print("Discovery disabled (UDP %d): %s" % (DISCOVERY_PORT, e))
        return
    reply = json.dumps({"name": socket.gethostname(), "port": port}).encode()
    while True:
        try:
            data, addr = s.recvfrom(1024)
            if data.strip() == b"HOMEREMOTE_DISCOVER":
                s.sendto(reply, addr)
        except OSError:
            time.sleep(1)


def local_ips():
    try:
        return sorted({ip for ip in socket.gethostbyname_ex(socket.gethostname())[2] if not ip.startswith("127.")})
    except OSError:
        return []


def main():
    global BACKEND, TOKEN
    ap = argparse.ArgumentParser(description="HomeRemote Windows receiver")
    ap.add_argument("--port", type=int, help="TCP port (default 8765)")
    ap.add_argument("--token", help="access token (saved for next time)")
    ap.add_argument("--new-token", action="store_true", help="generate a fresh token")
    ap.add_argument("--dry-run", action="store_true", help="don't perform actions, just print them")
    args = ap.parse_args()

    cfg = load_config()
    if args.token:
        cfg["token"] = args.token
    elif args.new_token or not cfg.get("token"):
        cfg["token"] = secrets.token_urlsafe(9)
    if args.port:
        cfg["port"] = args.port
    cfg.setdefault("port", DEFAULT_PORT)
    save_config(cfg)
    TOKEN, port = cfg["token"], int(cfg["port"])

    if args.dry_run or not IS_WINDOWS:
        if not args.dry_run:
            print("Not running on Windows -> dry-run mode.")
        BACKEND = DryRunBackend()
    else:
        BACKEND = WindowsBackend()

    threading.Thread(target=discovery_responder, args=(port,), daemon=True).start()
    with Server(("0.0.0.0", port), Handler) as srv:
        print("=" * 56)
        print(" HomeRemote receiver running")
        print("   Host name : %s" % socket.gethostname())
        for ip in local_ips():
            print("   Address   : %s : %d" % (ip, port))
        print("   Token     : %s" % TOKEN)
        print(" Enter the IP, port and token in the Android app.")
        print(" Press Ctrl+C to stop.")
        print("=" * 56)
        try:
            srv.serve_forever()
        except KeyboardInterrupt:
            print("\nStopped.")


if __name__ == "__main__":
    main()
