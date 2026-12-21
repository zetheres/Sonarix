# -*- coding: utf-8 -*-
"""
Sonarix PC  -  stream Windows system audio to your phone (and phone mic to PC)
over Wi-Fi or USB.  Use together with the Sonarix Android app.

Protocol (TCP, same for Wi-Fi and USB/adb-reverse):
    frame = [type:1][length:4 big-endian][payload]
"""
import atexit
import hashlib
import hmac
import json
import os
import queue
import re
import secrets
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import urllib.request
import zipfile
from collections import deque

APP_NAME = "Sonarix"
DEFAULT_PORT = 48000
DISCOVERY_PORT = 48001
FRAME_MS = 10
T_HELLO, T_CONFIG, T_AUDIO, T_PING, T_PONG, T_STATS, T_BYE = 1, 2, 3, 4, 5, 6, 7
T_AUTH_REQ, T_AUTH, T_CTRL = 8, 9, 10
PROTO = 2                      # protocol 2 = password login + control messages
AUTH_ITERATIONS = 100_000
# quality -> (decimation factor, force mono)
QUALITY = {"studio": (1, False), "balanced": (2, False), "saver": (3, True)}
BASE = os.path.dirname(os.path.abspath(__file__))
CNW = getattr(subprocess, "CREATE_NO_WINDOW", 0)
RES = getattr(sys, "_MEIPASS", BASE)  # bundled read-only files (assets) - works inside the installed .exe too
DATA_DIR = os.environ.get("SONARIX_DATA_DIR") or os.path.join(os.environ.get("LOCALAPPDATA") or BASE, "Sonarix")  # writable: config, adb, logs
try:
    os.makedirs(DATA_DIR, exist_ok=True)
except OSError:
    DATA_DIR = BASE


def _read_version():
    for d in (RES, BASE):
        try:
            with open(os.path.join(d, "version.txt"), encoding="utf-8") as f:
                v = f.read().strip()
            if v:
                return v
        except OSError:
            pass
    return "1.0.0"


VERSION = _read_version()
GITHUB_REPO = "zetheres/Sonarix"        # update checker looks at the releases of this repository
DEV_NAME = "Zetheres Maverick"
DEV_GITHUB = "https://github.com/zetheres"
DEV_TELEGRAM = "https://t.me/Zetheres"

try:
    import numpy as np
except Exception:  # pragma: no cover
    np = None
try:
    import pyaudiowpatch as pyaudio
except Exception:  # pragma: no cover
    pyaudio = None


# --------------------------------------------------------------------------- helpers
def recv_exact(sock, n):
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("connection closed")
        buf += chunk
    return bytes(buf)


def read_frame(sock):
    t, ln = struct.unpack(">BI", recv_exact(sock, 5))
    if ln > 4_000_000:
        raise ValueError("bad frame")
    return t, (recv_exact(sock, ln) if ln else b"")


def local_ips():
    ips = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))
        ips.append(s.getsockname()[0])
        s.close()
    except Exception:
        pass
    try:
        for ip in socket.gethostbyname_ex(socket.gethostname())[2]:
            if ip not in ips and not ip.startswith("127."):
                ips.append(ip)
    except Exception:
        pass
    return ips or ["127.0.0.1"]


# --------------------------------------------------------------------------- config / password
CONFIG_PATH = os.path.join(DATA_DIR, "config.json")
_cfg_lock = threading.Lock()
PW_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"     # no 0/O/1/I - easy to read and type


def gen_password():
    return "".join(secrets.choice(PW_ALPHABET) for _ in range(8))


def norm_password(pw):
    return re.sub(r"[^A-Za-z0-9]", "", pw or "").upper()


def fmt_password(pw):
    pw = norm_password(pw)
    return pw[:4] + "-" + pw[4:]


def derive_key(pw, salt_hex):
    return hashlib.pbkdf2_hmac("sha256", norm_password(pw).encode(), bytes.fromhex(salt_hex), AUTH_ITERATIONS, 32)


def make_proof(key, tag, nonce, cnonce):
    return hmac.new(key, tag + nonce.encode() + cnonce.encode(), hashlib.sha256).hexdigest()


def save_config(cfg):
    with _cfg_lock:
        try:
            tmp = CONFIG_PATH + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(cfg, f, indent=1)
            os.replace(tmp, CONFIG_PATH)
        except OSError:
            pass


def load_config():
    """One password per installation: created on first run, kept until Sonarix is uninstalled."""
    cfg = {}
    try:
        with open(CONFIG_PATH, encoding="utf-8") as f:
            cfg = json.load(f)
        if not isinstance(cfg, dict):
            cfg = {}
    except Exception:
        cfg = {}
    changed = False
    if not cfg.get("sid"):
        cfg["sid"] = secrets.token_hex(8)
        changed = True
    if not cfg.get("password") or not cfg.get("salt"):
        cfg["password"] = gen_password()
        cfg["salt"] = secrets.token_hex(16)
        cfg["welcome_shown"] = False
        changed = True
    for k, v in (("mute_pc", True), ("pause_on_disconnect", True), ("muted_by_us", False)):
        if k not in cfg:
            cfg[k] = v
            changed = True
    if changed:
        save_config(cfg)
    return cfg


# --------------------------------------------------------------------------- updates (GitHub releases)
def parse_version(s):
    nums = [int(x) for x in re.findall(r"\d+", s or "")][:4]
    return tuple(nums) if nums else (0,)


def is_newer(a, b):
    n = max(len(a), len(b))
    return tuple(a) + (0,) * (n - len(a)) > tuple(b) + (0,) * (n - len(b))


def fetch_latest_release(timeout=10):
    req = urllib.request.Request("https://api.github.com/repos/%s/releases/latest" % GITHUB_REPO,
                                 headers={"User-Agent": "Sonarix/" + VERSION, "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        j = json.loads(r.read().decode("utf-8"))
    assets = {a.get("name"): a.get("browser_download_url") for a in j.get("assets", [])}
    tag = j.get("tag_name") or ""
    return {"tag": tag, "version": parse_version(tag), "notes": (j.get("body") or "").strip(),
            "page": j.get("html_url") or "https://github.com/%s/releases" % GITHUB_REPO,
            "installer": assets.get("Sonarix-Setup.exe")}


def check_for_update():
    info = fetch_latest_release()
    info["newer"] = is_newer(info["version"], parse_version(VERSION))
    return info


def download_file(url, dest, progress=None):
    req = urllib.request.Request(url, headers={"User-Agent": "Sonarix/" + VERSION})
    with urllib.request.urlopen(req, timeout=30) as r, open(dest, "wb") as f:
        total = int(r.headers.get("Content-Length") or 0)
        got = 0
        while True:
            b = r.read(65536)
            if not b:
                break
            f.write(b)
            got += len(b)
            if progress and total:
                progress(got * 100 // total)


def run_installer(path):
    """Start the downloaded installer in silent update mode (Windows shows one UAC prompt)."""
    try:
        import ctypes
        r = ctypes.windll.shell32.ShellExecuteW(None, "runas", path, "/SILENT /UPDATE=1 /NORESTART /CLOSEAPPLICATIONS", None, 1)
        return r > 32
    except Exception:
        return False


def press_media_play_pause():
    """Windows media key: pauses whatever is playing (video, Spotify, browser...)."""
    if os.name != "nt":
        return False
    try:
        import ctypes
        u = ctypes.windll.user32
        u.keybd_event(0xB3, 0, 0, 0)       # VK_MEDIA_PLAY_PAUSE down
        u.keybd_event(0xB3, 0, 2, 0)       # ... and up
        return True
    except Exception:
        return False


# --------------------------------------------------------------------------- audio devices
class AudioHub:
    def __init__(self):
        if pyaudio is None or np is None:
            raise RuntimeError("Audio libraries missing - run start.bat to install them")
        self.p = pyaudio.PyAudio()

    def wasapi(self):
        return self.p.get_host_api_info_by_type(pyaudio.paWASAPI)

    def loopbacks(self):
        return list(self.p.get_loopback_device_info_generator())

    def default_loopback(self):
        spk = self.p.get_device_info_by_index(self.wasapi()["defaultOutputDevice"])
        lbs = self.loopbacks()
        for lb in lbs:
            if spk["name"] in lb["name"]:
                return lb
        return lbs[0] if lbs else None

    def find_loopback(self, name):
        if name:
            for lb in self.loopbacks():
                if lb["name"] == name:
                    return lb
        return self.default_loopback()

    def outputs(self):
        w = self.wasapi()
        res = []
        for i in range(self.p.get_device_count()):
            d = self.p.get_device_info_by_index(i)
            if d["hostApi"] == w["index"] and d["maxOutputChannels"] > 0 and not d.get("isLoopbackDevice"):
                res.append(d)
        return res

    def find_output(self, name):
        if name:
            for d in self.outputs():
                if d["name"] == name:
                    return d
        return self.p.get_device_info_by_index(self.wasapi()["defaultOutputDevice"])


class MicOut:
    """Plays phone-microphone audio on a Windows output device (e.g. VB-Cable)."""

    def __init__(self, hub, dev, in_rate):
        self.in_rate = in_rate
        self.rate = int(dev["defaultSampleRate"])
        self.ch = 2 if dev["maxOutputChannels"] >= 2 else 1
        self.buf = bytearray()
        self.lock = threading.Lock()
        self.primed = False
        self.level = 0.0
        self.name = dev["name"]
        self.stream = hub.p.open(format=pyaudio.paInt16, channels=self.ch, rate=self.rate,
                                 output=True, output_device_index=dev["index"],
                                 frames_per_buffer=max(64, self.rate // 100),
                                 stream_callback=self._cb)

    def feed(self, pcm):
        a = np.frombuffer(pcm, dtype=np.int16).astype(np.float32)
        if a.size == 0:
            return
        self.level = float(np.abs(a).max()) / 32768.0
        if self.in_rate != self.rate:
            n = max(1, int(round(a.size * self.rate / self.in_rate)))
            a = np.interp(np.linspace(0, a.size - 1, n), np.arange(a.size), a)
        if self.ch == 2:
            a = np.repeat(a[:, None], 2, axis=1)
        data = np.clip(a, -32768, 32767).astype(np.int16).tobytes()
        bps = self.rate * self.ch * 2
        with self.lock:
            self.buf += data
            if len(self.buf) > int(bps * 0.30):          # keep latency bounded
                del self.buf[: len(self.buf) - int(bps * 0.08)]

    def _cb(self, in_data, frame_count, time_info, status):
        need = frame_count * self.ch * 2
        bps = self.rate * self.ch * 2
        with self.lock:
            if not self.primed and len(self.buf) >= int(bps * 0.03):
                self.primed = True
            if self.primed:
                chunk = bytes(self.buf[:need])
                del self.buf[:need]
                if len(chunk) < need:
                    self.primed = False
            else:
                chunk = b""
        if len(chunk) < need:
            chunk += b"\x00" * (need - len(chunk))
        return (chunk, pyaudio.paContinue)

    def close(self):
        try:
            self.stream.stop_stream()
            self.stream.close()
        except Exception:
            pass


# --------------------------------------------------------------------------- one phone connection
class ClientSession(threading.Thread):
    def __init__(self, eng, sock, addr, hello=None, proof=""):
        super().__init__(daemon=True, name="client")
        self.eng, self.sock, self.addr = eng, sock, addr
        self.hello = hello
        self.proof = proof
        self.wlock = threading.Lock()
        self.clock = threading.Lock()
        self.alive = True
        self.closed = False
        self.name = "Phone"
        self.mode = "play"
        self.quality = "studio"
        self.cap = None
        self.cap_q = queue.Queue(maxsize=400)
        self.mic = None
        self.out_rate = 0
        self.out_ch = 0
        self.src_ch = 2
        self.factor = 1
        self.mono = False
        self.level = 0.0
        self.dropped = 0
        self.bytes_out = 0
        self.bytes_in = 0
        self.kbps_out = 0.0
        self.kbps_in = 0.0
        self._rt = (time.time(), 0, 0)
        self.cstats = {}
        self.t0 = time.time()

    # -- sending
    def send(self, t, payload=b""):
        try:
            with self.wlock:
                self.sock.sendall(struct.pack(">BI", t, len(payload)) + payload)
            self.bytes_out += len(payload) + 5
        except OSError:
            self.alive = False
            raise

    def update_rates(self):
        now = time.time()
        t, bo, bi = self._rt
        dt = max(0.05, now - t)
        ko = (self.bytes_out - bo) * 8 / 1000.0 / dt
        ki = (self.bytes_in - bi) * 8 / 1000.0 / dt
        self.kbps_out = self.kbps_out * 0.6 + ko * 0.4
        self.kbps_in = self.kbps_in * 0.6 + ki * 0.4
        self._rt = (now, self.bytes_out, self.bytes_in)

    # -- main
    def run(self):
        try:
            self._run()
        except (ConnectionError, socket.timeout) as e:
            pass  # normal disconnect; close() logs it
        except (OSError, ValueError, json.JSONDecodeError) as e:
            self.eng.log("Session ended: %s" % e)   # was silent before - e.g. PortAudio -9999
        except Exception:
            self.eng.log("Session error:\n" + traceback.format_exc())
        finally:
            self.close()

    def _run(self):
        s = self.sock
        s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        s.settimeout(6)
        hello = self.hello
        if hello is None:
            t, p = read_frame(s)
            if t != T_HELLO:
                raise ValueError("expected HELLO")
            hello = json.loads(p.decode("utf-8", "replace"))
        self.name = str(hello.get("name", "Phone"))
        self.mode = hello.get("mode", "play")
        self.quality = hello.get("quality", "studio")
        if self.quality not in QUALITY:
            self.quality = "studio"
        mic_rate = int(hello.get("mic_rate", 48000))
        link = "USB" if self.addr[0].startswith("127.") else "Wi-Fi"
        self.eng.log("%s connected via %s - mode=%s quality=%s" % (self.name, link, self.mode, self.quality))
        want_play = self.mode in ("play", "both")
        want_mic = self.mode in ("mic", "both")
        try:
            if want_play:
                self._start_capture()
            if want_mic:
                dev = self.eng.hub().find_output(self.eng.out_name)
                self.mic = MicOut(self.eng.hub(), dev, mic_rate)
                self.eng.log("Phone mic -> %s" % dev["name"])
        except Exception as e:
            try:
                self.send(T_BYE, ("PC audio error: %s" % e).encode())
            except Exception:
                pass
            raise
        cfg = {"rate": self.out_rate, "channels": self.out_ch, "bits": 16, "frame_ms": FRAME_MS,
               "server": socket.gethostname(), "version": VERSION, "proof": self.proof,
               "mute_pc": self.eng.mute_pc}
        self.send(T_CONFIG, json.dumps(cfg).encode())
        self.eng.pc_mute_changed()
        if want_play:
            threading.Thread(target=self._sender, daemon=True, name="sender").start()
        s.settimeout(6)
        while self.alive:
            t, p = read_frame(s)
            self.bytes_in += len(p) + 5
            if t == T_AUDIO:
                if self.mic is not None:
                    self.mic.feed(p)
            elif t == T_PING:
                self.send(T_PONG, p)
            elif t == T_STATS:
                try:
                    self.cstats = json.loads(p.decode("utf-8", "replace"))
                except Exception:
                    pass
            elif t == T_CTRL:
                self._on_ctrl(p)
            elif t == T_BYE:
                break

    def send_ctrl(self, d):
        self.send(T_CTRL, json.dumps(d).encode())

    def _on_ctrl(self, p):
        try:
            d = json.loads(p.decode("utf-8", "replace"))
        except Exception:
            return
        if "mute_pc" in d:
            self.eng.set_mute(bool(d["mute_pc"]))

    # -- capture (PC -> phone)
    def _start_capture(self):
        for attempt in (1, 2, 3, 4):
            hub = self.eng.hub()
            try:
                dev = hub.find_loopback(self.eng.loop_name)
                if dev is None:
                    raise RuntimeError("No WASAPI loopback device found")
                ch = int(dev["maxInputChannels"])
                rate = int(dev["defaultSampleRate"])
                self.factor, self.mono = QUALITY[self.quality]
                self.src_ch = ch
                self.out_ch = 1 if (self.mono or ch == 1) else 2
                self.out_rate = rate // self.factor
                fpb = max(6, (rate * FRAME_MS // 1000) // 6 * 6)
                self.cap = hub.p.open(format=pyaudio.paInt16, channels=ch, rate=rate, frames_per_buffer=fpb,
                                      input=True, input_device_index=dev["index"], stream_callback=self._on_audio)
                break
            except OSError as e:
                # -9999 / invalid device: the default speaker (or Bluetooth) changed after PyAudio
                # listed devices. Rebuild the device list once and try again.
                if attempt == 4:
                    raise
                self.eng.log("Audio device busy/changed (%s) - retry %d/3..." % (e, attempt))
                self.eng.reset_hub()
                time.sleep(0.4 * attempt)
        self.eng.log("Capturing: %s  (%d Hz, %d ch) -> %d Hz, %d ch" % (dev["name"], rate, ch, self.out_rate, self.out_ch))

    def _on_audio(self, in_data, frame_count, time_info, status):
        try:
            a = np.frombuffer(in_data, dtype=np.int16)
            if a.size and (int(a.max()) > 300 or int(a.min()) < -300):
                self.eng.last_loud = time.time()      # PC is really playing something (used for pause-on-disconnect)
        except Exception:
            pass
        try:
            self.cap_q.put_nowait(in_data)
        except queue.Full:
            self.dropped += 1
        return (None, pyaudio.paContinue)

    def _process(self, data):
        a = np.frombuffer(data, dtype=np.int16)
        if self.src_ch > 1:
            a = a.reshape(-1, self.src_ch)
            if self.src_ch > 2:
                a = a[:, :2]
        else:
            a = a.reshape(-1, 1)
        c = a.shape[1]
        if self.factor == 1 and self.out_ch == c:
            out = np.ascontiguousarray(a)
        else:
            b = a.astype(np.float32)
            f = self.factor
            if f > 1:
                n = (b.shape[0] // f) * f
                b = b[:n].reshape(-1, f, c).mean(axis=1)
            if self.out_ch == 1 and c > 1:
                b = b.mean(axis=1, keepdims=True)
            out = np.clip(b, -32768, 32767).astype(np.int16)
        peak = int(np.abs(out.astype(np.int32)).max()) if out.size else 0
        return out.tobytes(), peak / 32768.0

    def _sender(self):
        # WASAPI loopback delivers NOTHING while the PC is silent. The phone would then count a gap,
        # flush and re-prime its jitter buffer on every new sound (extra latency + inflated "gaps").
        # So after 30 ms without capture data we keep the stream alive with 10 ms silence frames.
        silence = bytes((self.out_rate * FRAME_MS // 1000) * self.out_ch * 2)
        last_rx = time.time()
        try:
            while self.alive:
                try:
                    data = self.cap_q.get(timeout=0.01)
                    last_rx = time.time()
                except queue.Empty:
                    if time.time() - last_rx > 0.03:
                        self.level *= 0.85
                        self.send(T_AUDIO, silence)
                    continue
                while self.cap_q.qsize() > 20:         # network stalled: skip ahead, keep latency low
                    try:
                        data = self.cap_q.get_nowait()
                        self.dropped += 1
                    except queue.Empty:
                        break
                payload, peak = self._process(data)
                self.level = max(peak, self.level * 0.85)
                self.send(T_AUDIO, payload)
        except Exception:
            self.alive = False

    def close(self):
        # Hold the lock for the WHOLE teardown: a second caller (new connection replacing this one)
        # then waits until the audio device is really released instead of returning early.
        with self.clock:
            if self.closed:
                return
            self.closed = True
            self.alive = False
            for fn in (lambda: self.cap and self.cap.stop_stream(), lambda: self.cap and self.cap.close(),
                       lambda: self.mic and self.mic.close(), lambda: self.sock.close()):
                try:
                    fn()
                except Exception:
                    pass
        self.eng.log("%s disconnected" % self.name)
        self.eng.pc_mute_changed(pause=True)


# --------------------------------------------------------------------------- engine
class Engine:
    def __init__(self, log=print):
        self._log = log
        self.port = DEFAULT_PORT
        self.running = False
        self.loop_name = None
        self.out_name = None
        self.usb_enabled = False
        self.usb_status = "USB mode off"
        self._hub = None
        self.srv = None
        self.client = None
        self._adb_tried = False
        self._swap = threading.Lock()
        self._swapping = False
        self.cfg = load_config()
        self.mute_pc = bool(self.cfg.get("mute_pc", True))     # PC speakers are muted while a phone is connected (default ON)
        self.last_loud = 0.0
        self.key = None
        self._fails = {}
        self.mute_error = ""
        self._muted_by_us = False
        self._mute_lock = threading.Lock()

    @property
    def password(self):
        return self.cfg["password"]

    def log(self, msg):
        try:
            self._log("[%s] %s" % (time.strftime("%H:%M:%S"), msg))
        except Exception:
            pass

    def hub(self):
        if self._hub is None:
            self._hub = AudioHub()
        return self._hub

    def reset_hub(self):
        """Forget the cached PyAudio device list (default speaker may have changed)."""
        old, self._hub = self._hub, None
        if old is not None:
            try:
                old.p.terminate()
            except Exception:
                pass

    # -- mute the PC speakers (the phone keeps getting the sound: loopback is taken before the mute)
    @staticmethod
    def _endpoint_mute(set_to=None):
        """Read (and optionally change) the mute state of the default speakers. Returns the old state."""
        import comtypes
        from ctypes import cast, POINTER
        from comtypes import CLSCTX_ALL
        from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume
        inited = False
        dev = ep = None
        try:
            try:
                comtypes.CoInitialize()
                inited = True
            except Exception:
                pass
            dev = AudioUtilities.GetSpeakers()
            if hasattr(dev, "EndpointVolume"):
                ep = dev.EndpointVolume
            else:
                ep = cast(dev.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None), POINTER(IAudioEndpointVolume))
            cur = bool(ep.GetMute())
            if set_to is not None:
                ep.SetMute(1 if set_to else 0, None)
            return cur
        finally:
            ep = dev = None
            if inited:
                try:
                    comtypes.CoUninitialize()
                except Exception:
                    pass

    def _pc_should_mute(self):
        c = self.client
        return bool(self.mute_pc and self.running and c and c.alive and not c.closed and c.mode in ("play", "both"))

    def _remember_muted(self):
        self.cfg["muted_by_us"] = self._muted_by_us        # safety net: unmute at next start if we crashed while muted
        save_config(self.cfg)

    def _press_pause(self):
        press_media_play_pause()

    def pc_mute_changed(self, force_off=False, pause=False):
        """Mute the PC speakers while a phone is connected, and always give the sound back afterwards.
        pause=True (phone disconnected): first pause the playing media so it doesn't blast out of the speakers."""
        if self._swapping and not force_off:
            return
        with self._mute_lock:
            want = (not force_off) and self._pc_should_mute()
            try:
                if want and not self._muted_by_us:
                    prev = self._endpoint_mute(True)
                    self._muted_by_us = not prev          # if the user had it muted already, leave it alone
                    self._remember_muted()
                    self.mute_error = ""
                    self.log("PC speakers muted - sound now plays only on the phone")
                elif not want and self._muted_by_us:
                    if pause and self.cfg.get("pause_on_disconnect", True) and time.time() - self.last_loud < 2.5:
                        self.log("Phone disconnected while sound was playing - pausing PC media")
                        self._press_pause()
                        time.sleep(0.8)
                    self._endpoint_mute(False)
                    self._muted_by_us = False
                    self._remember_muted()
                    self.log("PC speakers unmuted")
            except Exception as e:
                self.mute_error = str(e) or e.__class__.__name__
                self.log("Mute PC problem: %s" % self.mute_error)

    def set_mute(self, value):
        """Single switch shared by PC and phone: change it here, tell the phone, apply to the speakers."""
        self.mute_pc = bool(value)
        self.cfg["mute_pc"] = self.mute_pc
        save_config(self.cfg)
        c = self.client
        if c and c.alive and not c.closed:
            try:
                c.send_ctrl({"mute_pc": self.mute_pc})
            except Exception:
                pass
        threading.Thread(target=self.pc_mute_changed, daemon=True).start()   # COM call off the caller's thread

    # -- lifecycle
    def start(self, port):
        self.hub()  # raises if audio libs missing
        self.port = port
        self.key = derive_key(self.cfg["password"], self.cfg["salt"])
        if self.cfg.get("muted_by_us"):                  # last run ended while we had the PC muted
            try:
                self._endpoint_mute(False)
            except Exception:
                pass
            self.cfg["muted_by_us"] = False
            save_config(self.cfg)
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind(("0.0.0.0", port))
        srv.listen(2)
        srv.settimeout(1.0)
        self.srv = srv
        self.running = True
        for target in (self._accept_loop, self._discovery_loop, self._usb_loop):
            threading.Thread(target=target, daemon=True).start()
        self.log("Server listening on port %d  (PC IP: %s)" % (port, ", ".join(local_ips())))

    def stop(self):
        self.running = False
        try:
            self.srv.close()
        except Exception:
            pass
        c = self.client
        if c:
            c.close()
        self.client = None
        self.pc_mute_changed(force_off=True, pause=True)
        self.log("Server stopped")

    def _accept_loop(self):
        while self.running:
            try:
                conn, addr = self.srv.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            threading.Thread(target=self._handshake, args=(conn, addr), daemon=True).start()

    def _locked(self, ip):
        now = time.time()
        fails = [t for t in self._fails.get(ip, []) if now - t < 60]
        self._fails[ip] = fails
        return len(fails) >= 5

    def _handshake(self, conn, addr):
        """HELLO -> (probe | password check) -> start session. A 'probe' (the phone's Find PC over USB) is
        answered without a password and without disturbing a running session. Everything else must prove
        it knows the PC password BEFORE it may replace the current phone."""
        def bye(msg):
            try:
                conn.sendall(struct.pack(">BI", T_BYE, len(msg)) + msg)
            except OSError:
                pass
            try:
                conn.close()
            except Exception:
                pass

        try:
            conn.settimeout(5)
            t, p = read_frame(conn)
            if t != T_HELLO:
                raise ValueError("expected HELLO")
            hello = json.loads(p.decode("utf-8", "replace"))
        except Exception:
            try:
                conn.close()
            except Exception:
                pass
            return
        if hello.get("probe"):
            try:
                info = json.dumps({"app": "sonarix", "probe": True, "server": socket.gethostname(),
                                   "version": VERSION, "port": self.port, "sid": self.cfg["sid"]}).encode()
                conn.sendall(struct.pack(">BI", T_CONFIG, len(info)) + info)
            except OSError:
                pass
            finally:
                try:
                    conn.close()
                except Exception:
                    pass
            return
        ip = addr[0]
        if self._locked(ip):
            self.log("Too many wrong passwords from %s - blocked for a minute" % ip)
            bye(b"AUTH_LOCKED")
            return
        try:
            old_phone = int(hello.get("proto", 1)) < PROTO
        except (TypeError, ValueError):
            old_phone = True
        if old_phone:
            bye(b"Update the Sonarix app on your phone")
            return
        ok, proof_s = False, ""
        try:
            nonce = secrets.token_hex(16)
            req = json.dumps({"salt": self.cfg["salt"], "nonce": nonce, "sid": self.cfg["sid"],
                              "name": socket.gethostname()}).encode()
            conn.sendall(struct.pack(">BI", T_AUTH_REQ, len(req)) + req)
            t, p = read_frame(conn)
            if t != T_AUTH:
                raise ValueError("expected AUTH")
            a = json.loads(p.decode("utf-8", "replace"))
            cn = str(a.get("cnonce", ""))[:64]
            ok = hmac.compare_digest(make_proof(self.key, b"C", nonce, cn), str(a.get("proof", "")))
            proof_s = make_proof(self.key, b"S", nonce, cn)
        except Exception:
            ok = False
        if not ok:
            self._fails.setdefault(ip, []).append(time.time())
            self.log("Wrong password from %s" % ip)
            bye(b"AUTH_FAILED")
            return
        self._fails.pop(ip, None)
        with self._swap:
            old = self.client
            if old is not None:
                self._swapping = True            # no mute/unmute blip while one phone replaces another
                try:
                    if old.alive:
                        old.close()
                        old.join(2)
                    time.sleep(0.25)             # let Windows release the loopback device
                    self.reset_hub()             # fresh device list for every new session
                finally:
                    self._swapping = False
            self.client = ClientSession(self, conn, addr, hello, proof_s)
            self.client.start()

    def _discovery_loop(self):
        try:
            u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            u.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            u.bind(("", DISCOVERY_PORT))
            u.settimeout(1.0)
        except OSError as e:
            self.log("Auto-discovery unavailable (%s)" % e)
            return
        reply = json.dumps({"app": "sonarix", "name": socket.gethostname(), "port": self.port, "sid": self.cfg["sid"]}).encode()
        while self.running:
            try:
                data, addr = u.recvfrom(256)
            except socket.timeout:
                continue
            except OSError:
                break
            if data.startswith(b"SONARIX?"):
                try:
                    u.sendto(reply, addr)
                except OSError:
                    pass
        u.close()

    # -- USB (adb reverse)
    def find_adb(self):
        exe = "adb.exe" if os.name == "nt" else "adb"
        for c in (shutil.which("adb"),
                  os.path.join(DATA_DIR, "platform-tools", exe),
                  os.path.join(RES, "platform-tools", exe),      # bundled in the installer
                  os.path.join(BASE, "platform-tools", exe),
                  os.path.join(BASE, "..", "Android", ".tools", "android-sdk", "platform-tools", exe),
                  os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", exe)):
            if c and os.path.isfile(c):
                return c
        return None

    def download_adb(self):
        self._adb_tried = True
        self.usb_status = "Downloading adb (one time)..."
        self.log("Downloading adb for USB mode...")
        url = "https://dl.google.com/android/repository/platform-tools-latest-windows.zip"
        tmp = os.path.join(DATA_DIR, "platform-tools.zip")
        urllib.request.urlretrieve(url, tmp)
        with zipfile.ZipFile(tmp) as z:
            z.extractall(DATA_DIR)
        os.remove(tmp)
        self.log("adb ready")

    def _adb(self, adb, *args, timeout=15):
        r = subprocess.run([adb] + list(args), capture_output=True, text=True, timeout=timeout, creationflags=CNW)
        return (r.stdout or "") + (r.stderr or "")

    def _usb_loop(self):
        last = None
        while self.running:
            if not self.usb_enabled:
                self.usb_status = "USB mode off"
            else:
                try:
                    adb = self.find_adb()
                    if not adb and not self._adb_tried:
                        self.download_adb()
                        adb = self.find_adb()
                    if not adb:
                        self.usb_status = "adb not found (check internet)"
                    else:
                        out = self._adb(adb, "devices")
                        ready, unauth = [], []
                        for line in out.splitlines()[1:]:
                            if "\t" in line:
                                ser, st = line.split("\t")[:2]
                                (ready if st.strip() == "device" else unauth).append(ser)
                        if ready:
                            for ser in ready:
                                self._adb(adb, "-s", ser, "reverse", "tcp:%d" % self.port, "tcp:%d" % self.port)
                            self.usb_status = "USB ready: %d phone(s)" % len(ready)
                        elif unauth:
                            self.usb_status = "Tap ALLOW on the phone (USB debugging)"
                        else:
                            self.usb_status = "Plug the phone in + enable USB debugging"
                except Exception as e:
                    self.usb_status = "USB error: %s" % e
            if self.usb_status != last:
                last = self.usb_status
                if self.usb_enabled:
                    self.log(self.usb_status)
            time.sleep(3)

    # -- stats for GUI
    def snapshot(self):
        c = self.client
        s = {"running": self.running, "port": self.port, "usb": self.usb_status, "connected": False,
             "mute_pc": self.mute_pc}
        if c and c.alive and not c.closed:
            c.update_rates()
            cs = c.cstats or {}
            s.update(connected=True, name=c.name, addr=c.addr[0], mode=c.mode, quality=c.quality,
                     rate=c.out_rate, ch=c.out_ch, kbps_out=c.kbps_out, kbps_in=c.kbps_in,
                     level=c.level, mic_level=(c.mic.level if c.mic else 0.0), dropped=c.dropped,
                     uptime=time.time() - c.t0, link=("USB" if c.addr[0].startswith("127.") else "Wi-Fi"),
                     rtt=cs.get("rtt"), buf=cs.get("buf"), out=cs.get("out"), lat=cs.get("lat"),
                     under=cs.get("under"), cdrop=cs.get("drop"))
        return s


# --------------------------------------------------------------------------- GUI
def run_gui():
    import tkinter as tk
    import customtkinter as ctk
    from PIL import Image

    ctk.set_appearance_mode("dark")
    BG, BG2, CARD, STROKE = "#0B0F17", "#0F1522", "#131A26", "#1F2A3C"
    TXT, MUTED, ACC, ACC2 = "#E6EBF5", "#7D8AA5", "#22D3EE", "#8B5CF6"
    GOOD, WARN, BAD = "#34D399", "#FBBF24", "#F87171"
    FONT = "Segoe UI"

    def mute_badge(bg, fg, muted, size=40):
        """Rounded square with a speaker (with waves, or with a cross when muting)."""
        from PIL import ImageDraw
        S = size * 6
        im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        d = ImageDraw.Draw(im)
        d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.28), fill=bg)

        def p(x, y):
            return (S * x, S * y)

        d.polygon([p(0.22, 0.40), p(0.34, 0.40), p(0.50, 0.26), p(0.50, 0.74), p(0.34, 0.60), p(0.22, 0.60)], fill=fg)
        w = int(S * 0.05)
        if muted:
            d.line([p(0.60, 0.38), p(0.80, 0.62)], fill=fg, width=w)
            d.line([p(0.80, 0.38), p(0.60, 0.62)], fill=fg, width=w)
        else:
            d.arc([S * 0.42, S * 0.34, S * 0.72, S * 0.66], -45, 45, fill=fg, width=w)
            d.arc([S * 0.36, S * 0.24, S * 0.84, S * 0.76], -45, 45, fill=fg, width=w)
        return im.resize((size * 2, size * 2), Image.LANCZOS)

    def usb_badge(bg, fg, size=40):
        """Rounded square with the USB trident symbol, drawn in code (no font/asset needed)."""
        from PIL import ImageDraw
        S = size * 6
        im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        d = ImageDraw.Draw(im)
        d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.28), fill=bg)

        def p(x, y):                       # unit square -> inner area of the badge
            return (S * 0.20 + x * S * 0.60, S * 0.14 + y * S * 0.72)

        w = int(S * 0.055)
        r = S * 0.05
        d.line([p(0.45, 0.10), p(0.45, 0.90)], fill=fg, width=w)                       # stem
        d.polygon([p(0.45, 0.0), p(0.33, 0.17), p(0.57, 0.17)], fill=fg)                # top arrow
        cx, cy = p(0.45, 0.92)
        d.ellipse([cx - r * 1.4, cy - r * 1.4, cx + r * 1.4, cy + r * 1.4], fill=fg)    # base dot
        d.line([p(0.45, 0.66), p(0.12, 0.50), p(0.12, 0.40)], fill=fg, width=w, joint="curve")   # left branch
        cx, cy = p(0.12, 0.36)
        d.ellipse([cx - r * 1.2, cy - r * 1.2, cx + r * 1.2, cy + r * 1.2], fill=fg)
        d.line([p(0.45, 0.54), p(0.82, 0.40), p(0.82, 0.33)], fill=fg, width=w, joint="curve")   # right branch
        cx, cy = p(0.82, 0.29)
        d.rectangle([cx - r * 1.1, cy - r * 1.1, cx + r * 1.1, cy + r * 1.1], fill=fg)
        return im.resize((size * 2, size * 2), Image.LANCZOS)

    logq = queue.Queue()
    eng = Engine(lambda m: logq.put(m))
    atexit.register(lambda: eng.pc_mute_changed(force_off=True, pause=True))   # never leave the PC muted

    class Graph(tk.Canvas):
        N = 120

        def __init__(self, master):
            super().__init__(master, bg=CARD, highlightthickness=0, height=120)
            self.a, self.b = deque(maxlen=self.N), deque(maxlen=self.N)
            self.bind("<Configure>", lambda e: self.redraw())

        def push(self, a, b):
            self.a.append(a)
            self.b.append(b)
            self.redraw()

        def redraw(self):
            self.delete("all")
            w, h = self.winfo_width(), self.winfo_height()
            if w < 30 or h < 30:
                return
            top = max(50.0, max(list(self.a) + list(self.b) + [0]) * 1.25)
            for i in range(1, 4):
                self.create_line(0, h * i / 4, w, h * i / 4, fill=STROKE)
            self.create_text(6, 9, text="%d ms" % top, fill=MUTED, anchor="w", font=(FONT, 8))
            step = w / (self.N - 1)
            for data, color in ((self.b, ACC2), (self.a, ACC)):
                n = len(data)
                pts = []
                for i, v in enumerate(data):
                    pts += [w - (n - 1 - i) * step, h - 5 - (h - 10) * min(v / top, 1.0)]
                if n >= 2:
                    self.create_line(*pts, fill=color, width=2, smooth=True)

    class Meter(tk.Canvas):
        def __init__(self, master):
            super().__init__(master, bg=CARD, highlightthickness=0, height=12)
            self.v = 0.0

        def set(self, level):
            self.v = max(level, self.v * 0.82)
            self.delete("all")
            w, h = self.winfo_width(), self.winfo_height()
            self.create_rectangle(0, 2, w, h - 2, fill=STROKE, width=0)
            col = GOOD if self.v < 0.6 else (WARN if self.v < 0.88 else BAD)
            self.create_rectangle(0, 2, w * min(self.v, 1.0), h - 2, fill=col, width=0)

    def card(parent):
        return ctk.CTkFrame(parent, fg_color=CARD, corner_radius=16, border_width=1, border_color=STROKE)

    def lbl(parent, text, size=12, color=TXT, bold=False, **kw):
        return ctk.CTkLabel(parent, text=text, text_color=color,
                            font=ctk.CTkFont(FONT, size, "bold" if bold else "normal"), **kw)

    class Tile(ctk.CTkFrame):
        """Fixed-size stat box: the text can change but the box never resizes."""

        def __init__(self, master, title):
            super().__init__(master, fg_color=BG2, corner_radius=12, border_width=1, border_color=STROKE, height=74)
            self.pack_propagate(False)
            self._last = None
            lbl(self, title, 11, MUTED).pack(anchor="w", padx=12, pady=(8, 0))
            self.v = lbl(self, "-", 17, TXT, True)
            self.v.pack(anchor="w", padx=12, pady=(0, 8))

        def set(self, text, color=TXT):
            if self._last != (text, color):
                self._last = (text, color)
                self.v.configure(text=text, text_color=color)

    class App(ctk.CTk):
        def __init__(self):
            super().__init__()
            self.title("Sonarix")
            self.geometry("1020x760")
            self.minsize(980, 660)
            self.configure(fg_color=BG)
            self._cache = {}
            self._mute_vis = None
            self.updq = queue.Queue()
            self._update_info = None
            self._upd_win = None
            self._prompted = False
            png = os.path.join(RES, "assets", "logo.png")
            ico = os.path.join(RES, "assets", "logo.ico")
            self.logo = ctk.CTkImage(Image.open(png), size=(48, 48)) if os.path.exists(png) else None
            if os.path.exists(ico):
                self.after(250, lambda: self._set_icon(ico))
            self.build()
            self.build_pages()
            self.protocol("WM_DELETE_WINDOW", self.on_close)
            self.after(300, self.tick)
            self.after(500, self.toggle)  # auto start
            self.after(1200, self.maybe_welcome)
            self.after(3000, self.bg_update_check)   # silent check on every start

        def _set_icon(self, ico):
            try:
                self.iconbitmap(ico)
            except Exception:
                pass

        # ---- layout
        def build(self):
            head = ctk.CTkFrame(self, fg_color="transparent")
            head.pack(fill="x", padx=24, pady=(18, 10))
            if self.logo:
                ctk.CTkLabel(head, image=self.logo, text="").pack(side="left")
            tb = ctk.CTkFrame(head, fg_color="transparent")
            tb.pack(side="left", padx=14)
            lbl(tb, "Sonarix", 26, TXT, True).pack(anchor="w")
            lbl(tb, "Wireless audio bridge", 12, MUTED).pack(anchor="w")
            self.pill = lbl(head, "Stopped", 13, MUTED, True, fg_color=CARD, corner_radius=16, width=270, height=34)
            self.pill.pack(side="right")
            self.nav = ctk.CTkSegmentedButton(
                head, values=["Dashboard", "How to use", "Logs", "Developer"], command=self.show_page, height=34,
                selected_color=ACC2, selected_hover_color="#7C4DEB", unselected_color=CARD,
                unselected_hover_color=STROKE, fg_color=CARD, text_color=TXT, font=ctk.CTkFont(FONT, 12, "bold"))
            self.nav.set("Dashboard")
            self.nav.pack(side="right", padx=(0, 14))

            self.content = ctk.CTkFrame(self, fg_color="transparent")
            self.content.pack(fill="both", expand=True, padx=24, pady=(0, 16))
            self.content.grid_columnconfigure(0, weight=1)
            self.content.grid_rowconfigure(0, weight=1)
            body = ctk.CTkFrame(self.content, fg_color="transparent")
            self.body = body
            body.grid(row=0, column=0, sticky="nsew")
            body.grid_columnconfigure(0, weight=3)
            body.grid_columnconfigure(1, weight=2)
            body.grid_rowconfigure(0, weight=1)

            # live card
            live = card(body)
            live.grid(row=0, column=0, sticky="nsew", padx=(0, 8))
            lbl(live, "LIVE", 11, MUTED, True).pack(anchor="w", padx=18, pady=(14, 6))
            grid = ctk.CTkFrame(live, fg_color="transparent")
            grid.pack(fill="x", padx=14)
            names = ["Latency (est.)", "Ping", "Phone jitter buffer", "Phone output buffer",
                     "Bitrate  (out / in)", "Gaps / dropped", "Format", "Uptime"]
            self.tiles = {}
            for i, n in enumerate(names):
                t = Tile(grid, n)
                t.grid(row=i // 2, column=i % 2, sticky="ew", padx=4, pady=4)
                self.tiles[n] = t
            grid.grid_columnconfigure((0, 1), weight=1, uniform="tile")
            lbl(live, "Latency (cyan) and ping (violet) over time", 11, MUTED).pack(anchor="w", padx=18, pady=(10, 2))
            self.graph = Graph(live)
            self.graph.pack(fill="x", padx=18, pady=(0, 6))
            lbl(live, "PC audio level", 11, MUTED).pack(anchor="w", padx=18, pady=(6, 2))
            self.m_pc = Meter(live)
            self.m_pc.pack(fill="x", padx=18)
            lbl(live, "Phone mic level", 11, MUTED).pack(anchor="w", padx=18, pady=(8, 2))
            self.m_mic = Meter(live)
            self.m_mic.pack(fill="x", padx=18, pady=(0, 16))

            # setup card (scrollable; Start/Stop pinned at the bottom)
            outer = card(body)
            outer.grid(row=0, column=1, sticky="nsew", padx=(8, 0))
            self.btn = ctk.CTkButton(outer, text="Start server", height=42, corner_radius=12, fg_color=ACC,
                                     hover_color="#67E8F9", text_color="#04141A",
                                     font=ctk.CTkFont(FONT, 14, "bold"), command=self.toggle)
            self.btn.pack(fill="x", padx=18, pady=(8, 16), side="bottom")
            setup = ctk.CTkScrollableFrame(outer, fg_color="transparent", corner_radius=0,
                                           scrollbar_button_color=STROKE, scrollbar_button_hover_color=MUTED)
            setup.pack(fill="both", expand=True, padx=(4, 4), pady=(8, 0))
            lbl(setup, "SETUP", 11, MUTED, True).pack(anchor="w", padx=14, pady=(2, 6))

            pwc = ctk.CTkFrame(setup, fg_color=BG2, corner_radius=14, border_width=1, border_color=ACC)
            pwc.pack(fill="x", padx=14, pady=(0, 10))
            lbl(pwc, "PHONE PASSWORD  (type it once in the phone app)", 10, MUTED, True).pack(anchor="w", padx=14, pady=(10, 0))
            prow = ctk.CTkFrame(pwc, fg_color="transparent")
            prow.pack(fill="x", padx=14, pady=(0, 10))
            self.pw_lbl = lbl(prow, fmt_password(eng.password), 26, ACC, True)
            self.pw_lbl.pack(side="left")
            ctk.CTkButton(prow, text="Copy", width=64, height=28, corner_radius=14, fg_color=STROKE, hover_color="#2A374D",
                          text_color=TXT, font=ctk.CTkFont(FONT, 11, "bold"), command=self.copy_password).pack(side="right")

            lbl(setup, "PC address (Wi-Fi mode)", 11, MUTED).pack(anchor="w", padx=14)
            self.ip_lbl = lbl(setup, "  ".join(local_ips()), 17, ACC, True)
            self.ip_lbl.pack(anchor="w", padx=14, pady=(0, 10))
            lbl(setup, "Port", 11, MUTED).pack(anchor="w", padx=14)
            self.port_var = tk.StringVar(value=str(DEFAULT_PORT))
            ctk.CTkEntry(setup, textvariable=self.port_var, width=120, fg_color=BG2, border_color=STROKE,
                         text_color=TXT).pack(anchor="w", padx=14, pady=(0, 10))

            caps, outs = self.device_lists()
            lbl(setup, "Audio to send (what the phone will hear)", 11, MUTED).pack(anchor="w", padx=14)
            self.cap_var = tk.StringVar(value=caps[0])
            self.opt(setup, caps, self.cap_var, lambda v: setattr(eng, "loop_name", None if v.startswith("Auto") else v))
            lbl(setup, "Phone mic plays on (pick CABLE Input for a virtual mic)", 11, MUTED).pack(anchor="w", padx=14, pady=(10, 0))
            self.out_var = tk.StringVar(value=outs[0])
            self.opt(setup, outs, self.out_var, lambda v: setattr(eng, "out_name", None if v.startswith("Default") else v))

            usbc = ctk.CTkFrame(setup, fg_color=BG2, corner_radius=14, border_width=1, border_color=STROKE)
            usbc.pack(fill="x", padx=14, pady=(14, 4))
            urow = ctk.CTkFrame(usbc, fg_color="transparent")
            urow.pack(fill="x", padx=14, pady=(10, 0))
            self.usb_img_off = ctk.CTkImage(usb_badge(STROKE, MUTED), size=(40, 40))
            self.usb_img_on = ctk.CTkImage(usb_badge(ACC, "#04141A"), size=(40, 40))
            self.usb_icon = ctk.CTkLabel(urow, text="", image=self.usb_img_off, width=40, height=40)
            self.usb_icon.pack(side="left")
            ut = ctk.CTkFrame(urow, fg_color="transparent")
            ut.pack(side="left", padx=10)
            lbl(ut, "USB mode", 13, TXT, True).pack(anchor="w")
            lbl(ut, "Lowest delay, cable connection", 10, MUTED).pack(anchor="w")
            self.usb_btn = ctk.CTkButton(urow, text="OFF", width=86, height=30, corner_radius=15, fg_color=STROKE,
                                         hover_color="#2A374D", text_color=MUTED,
                                         font=ctk.CTkFont(FONT, 12, "bold"), command=self.toggle_usb)
            self.usb_btn.pack(side="right")
            self.usb_lbl = lbl(usbc, "USB mode off", 11, MUTED)
            self.usb_lbl.pack(anchor="w", padx=14, pady=(6, 10))

            mc = ctk.CTkFrame(setup, fg_color=BG2, corner_radius=14, border_width=1, border_color=STROKE)
            mc.pack(fill="x", padx=14, pady=(8, 4))
            mrow = ctk.CTkFrame(mc, fg_color="transparent")
            mrow.pack(fill="x", padx=14, pady=(10, 0))
            self.mute_img_off = ctk.CTkImage(mute_badge(STROKE, MUTED, False), size=(40, 40))
            self.mute_img_on = ctk.CTkImage(mute_badge(ACC, "#04141A", True), size=(40, 40))
            self.mute_icon = ctk.CTkLabel(mrow, text="", image=self.mute_img_off, width=40, height=40)
            self.mute_icon.pack(side="left")
            mt = ctk.CTkFrame(mrow, fg_color="transparent")
            mt.pack(side="left", padx=10)
            lbl(mt, "Mute PC sound", 13, TXT, True).pack(anchor="w")
            lbl(mt, "Sound plays only on the phone", 10, MUTED).pack(anchor="w")
            self.mute_btn = ctk.CTkButton(mrow, text="OFF", width=86, height=30, corner_radius=15, fg_color=STROKE,
                                          hover_color="#2A374D", text_color=MUTED,
                                          font=ctk.CTkFont(FONT, 12, "bold"), command=self.toggle_mute)
            self.mute_btn.pack(side="right")
            self.mute_lbl = lbl(mc, "PC sound plays normally.", 11, MUTED, wraplength=290, justify="left",
                                anchor="w", width=290, height=34)
            self.mute_lbl.pack(anchor="w", padx=14, pady=(4, 4))
            self.pause_var = tk.IntVar(value=1 if eng.cfg.get("pause_on_disconnect", True) else 0)
            ctk.CTkSwitch(mc, text="Pause PC media if the phone disconnects", variable=self.pause_var, text_color=TXT,
                          progress_color=ACC, button_color=TXT, fg_color=STROKE, font=ctk.CTkFont(FONT, 11),
                          command=self.toggle_pause).pack(anchor="w", padx=14, pady=(0, 10))

        def opt(self, parent, values, var, cb):
            ctk.CTkOptionMenu(parent, values=values, variable=var, command=cb, fg_color=BG2, button_color=STROKE,
                              button_hover_color=ACC2, dropdown_fg_color=CARD, dropdown_hover_color=STROKE,
                              text_color=TXT, dropdown_text_color=TXT, dynamic_resizing=False, width=330
                              ).pack(anchor="w", padx=18, pady=(0, 2))

        def device_lists(self):
            caps, outs = ["Auto (default speakers)"], ["Default output"]
            try:
                hub = eng.hub()
                caps += [d["name"] for d in hub.loopbacks()]
                outs += [d["name"] for d in hub.outputs()]
            except Exception as e:
                logq.put("Audio init problem: %s" % e)
            return caps, outs

        # ---- actions
        def toggle(self):
            if eng.running:
                eng.stop()
                self.btn.configure(text="Start server", fg_color=ACC, text_color="#04141A")
                return
            try:
                port = int(self.port_var.get())
                eng.loop_name = None if self.cap_var.get().startswith("Auto") else self.cap_var.get()
                eng.out_name = None if self.out_var.get().startswith("Default") else self.out_var.get()
                eng.start(port)
                self.btn.configure(text="Stop server", fg_color="#2A1518", text_color=BAD)
            except Exception as e:
                logq.put("Could not start: %s" % e)

        # ---- extra pages (How to use / Developer)
        def steps(self, parent, items):
            for i, t in enumerate(items, 1):
                row = ctk.CTkFrame(parent, fg_color="transparent")
                row.pack(fill="x", padx=18, pady=3)
                lbl(row, str(i), 11, "#04141A", True, fg_color=ACC, corner_radius=11, width=22, height=22).pack(side="left", anchor="n")
                lbl(row, t, 12, TXT, wraplength=380, justify="left").pack(side="left", padx=10)

        def info_card(self, parent, row, col, title, items):
            c = card(parent)
            c.grid(row=row, column=col, sticky="nsew", padx=(0 if col == 0 else 8, 8 if col == 0 else 0), pady=8)
            lbl(c, title, 11, MUTED, True).pack(anchor="w", padx=18, pady=(14, 8))
            self.steps(c, items)
            ctk.CTkFrame(c, fg_color="transparent", height=10).pack()
            return c

        def build_pages(self):
            import webbrowser
            hp = ctk.CTkFrame(self.content, fg_color="transparent")
            hp.grid_columnconfigure(0, weight=1, uniform="h")
            hp.grid_columnconfigure(1, weight=1, uniform="h")
            self.info_card(hp, 0, 0, "CONNECT VIA WI-FI", [
                "Keep this window open. It should say \"Waiting for phone...\".",
                "Connect the PC and the phone to the same Wi-Fi (5 GHz is best).",
                "Open Sonarix on the phone, pick Wi-Fi and tap Find PC.",
                "Tap your PC in the list (or type the IP shown in Setup), then press Connect.",
                "First time only: type the PC password (shown in Setup). The phone remembers it.",
                "The PC is muted while the phone is connected. Switch it on the PC or on the phone."])
            self.info_card(hp, 0, 1, "CONNECT VIA USB  (lowest delay)", [
                "Phone: Settings > Developer options > turn on USB debugging.",
                "Plug in the cable (a data cable, not charge-only).",
                "Turn on USB mode here on the PC, and tap Allow on the phone.",
                "In the phone app pick USB, tap Find PC, then press Connect.",
                "First time only: type the PC password (shown in Setup)."])
            self.info_card(hp, 1, 0, "USE THE PHONE MIC AS A PC MIC", [
                "Install the free VB-Cable virtual audio device.",
                "Here, set \"Phone mic plays on\" to CABLE Input.",
                "In the phone app choose Mic to PC (or Both).",
                "In Discord / OBS / Zoom pick CABLE Output as the microphone."])
            self.info_card(hp, 1, 1, "IF IT WON'T CONNECT", [
                "Allow Sonarix in Windows Firewall (Private and Public).",
                "Use the normal Wi-Fi, not a guest network; turn mobile data off on the phone.",
                "Error -9999: set your speakers/headphones as the Windows default, then reconnect.",
                "Too much delay? Lower the jitter buffer in the phone app, or use USB mode."])
            self.pages = {"How to use": hp}

            dp = ctk.CTkFrame(self.content, fg_color="transparent")
            dc = card(dp)
            dc.pack(pady=12, ipadx=60, ipady=4)
            if self.logo:
                ctk.CTkLabel(dc, image=self.logo, text="").pack(pady=(22, 6))
            lbl(dc, "Sonarix  v%s" % VERSION, 13, MUTED, True).pack()
            lbl(dc, "DEVELOPED BY", 11, MUTED, True).pack(pady=(18, 0))
            lbl(dc, DEV_NAME, 28, TXT, True).pack(pady=(2, 18))
            for text, url, col in (("GitHub    github.com/zetheres", DEV_GITHUB, ACC2),
                                   ("Telegram    t.me/Zetheres", DEV_TELEGRAM, ACC)):
                ctk.CTkButton(dc, text=text, height=42, width=300, corner_radius=21, fg_color=col,
                              hover_color=STROKE, text_color="#04141A" if col == ACC else TXT,
                              font=ctk.CTkFont(FONT, 13, "bold"),
                              command=lambda u=url: webbrowser.open(u)).pack(pady=6)
            lbl(dc, "UPDATES", 11, MUTED, True).pack(pady=(12, 0))
            self.upd_lbl = lbl(dc, "Sonarix v%s" % VERSION, 12, MUTED)
            self.upd_lbl.pack(pady=(2, 6))
            self.upd_btn = ctk.CTkButton(dc, text="Check for updates", height=38, width=300, corner_radius=19,
                                         fg_color=BG2, hover_color=STROKE, text_color=TXT, border_width=1,
                                         border_color=STROKE, font=ctk.CTkFont(FONT, 13, "bold"),
                                         command=self.check_updates_manual)
            self.upd_btn.pack(pady=(0, 6))
            lbl(dc, "Feedback, bugs and ideas are welcome.", 11, MUTED).pack(pady=(8, 18))
            self.pages["Developer"] = dp
            self.pages["Dashboard"] = self.body

            lg = ctk.CTkFrame(self.content, fg_color="transparent")
            lc = card(lg)
            lc.pack(fill="both", expand=True)
            lh = ctk.CTkFrame(lc, fg_color="transparent")
            lh.pack(fill="x", padx=18, pady=(14, 6))
            lbl(lh, "LOG", 11, MUTED, True).pack(side="left")
            for text, cmd in (("Copy", self.copy_log), ("Clear", self.clear_log)):
                ctk.CTkButton(lh, text=text, width=70, height=28, corner_radius=14, fg_color=BG2,
                              hover_color=STROKE, text_color=TXT, border_width=1, border_color=STROKE,
                              font=ctk.CTkFont(FONT, 11, "bold"), command=cmd).pack(side="right", padx=(8, 0))
            self.log_box = ctk.CTkTextbox(lc, fg_color=BG2, text_color=MUTED,
                                          font=ctk.CTkFont("Consolas", 12), border_width=0)
            self.log_box.pack(fill="both", expand=True, padx=12, pady=(0, 12))
            self.log_box.configure(state="disabled")
            self.pages["Logs"] = lg
            self.show_page("Dashboard")

        def show_page(self, name):
            for f in self.pages.values():
                f.grid_remove()
            self.pages[name].grid(row=0, column=0, sticky="nsew")
            if self.nav.get() != name:
                self.nav.set(name)

        def clear_log(self):
            self.log_box.configure(state="normal")
            self.log_box.delete("1.0", "end")
            self.log_box.configure(state="disabled")

        def copy_log(self):
            try:
                self.clipboard_clear()
                self.clipboard_append(self.log_box.get("1.0", "end"))
            except Exception:
                pass

        def _set(self, key, widget, **kw):
            if self._cache.get(key) != kw:
                self._cache[key] = kw
                widget.configure(**kw)

        def apply_mute_style(self, on):
            if on:
                self.mute_btn.configure(text="ON", fg_color=ACC, hover_color="#67E8F9", text_color="#04141A")
                self.mute_icon.configure(image=self.mute_img_on)
            else:
                self.mute_btn.configure(text="OFF", fg_color=STROKE, hover_color="#2A374D", text_color=MUTED)
                self.mute_icon.configure(image=self.mute_img_off)

        def toggle_mute(self):
            eng.set_mute(not eng.mute_pc)          # also tells the phone, so both switches always agree
            self._mute_vis = eng.mute_pc
            self.apply_mute_style(eng.mute_pc)

        def toggle_pause(self):
            eng.cfg["pause_on_disconnect"] = bool(self.pause_var.get())
            save_config(eng.cfg)

        def copy_password(self):
            try:
                self.clipboard_clear()
                self.clipboard_append(fmt_password(eng.password))
            except Exception:
                pass

        def maybe_welcome(self):
            """Shown once, right after installing: the password for this PC."""
            if eng.cfg.get("welcome_shown"):
                return
            w = ctk.CTkToplevel(self)
            w.title("Welcome to Sonarix")
            w.geometry("470x330")
            w.configure(fg_color=BG)
            w.resizable(False, False)
            w.attributes("-topmost", True)
            lbl(w, "Welcome to Sonarix", 22, TXT, True).pack(pady=(24, 2))
            lbl(w, "Your PC password", 12, MUTED).pack()
            lbl(w, fmt_password(eng.password), 40, ACC, True).pack(pady=(8, 8))
            lbl(w, "Type it once in the phone app the first time you connect.\n"
                   "It stays the same until Sonarix is uninstalled.\nYou can always find it in Setup.",
                12, MUTED, justify="center").pack(pady=(0, 10))

            def done():
                eng.cfg["welcome_shown"] = True
                save_config(eng.cfg)
                w.destroy()

            row = ctk.CTkFrame(w, fg_color="transparent")
            row.pack(side="bottom", pady=22)
            ctk.CTkButton(row, text="Copy password", width=140, height=40, corner_radius=20, fg_color=BG2, hover_color=STROKE,
                          text_color=TXT, border_width=1, border_color=STROKE, font=ctk.CTkFont(FONT, 13, "bold"),
                          command=self.copy_password).pack(side="left", padx=8)
            ctk.CTkButton(row, text="Got it", width=120, height=40, corner_radius=20, fg_color=ACC, hover_color="#67E8F9",
                          text_color="#04141A", font=ctk.CTkFont(FONT, 13, "bold"), command=done).pack(side="left", padx=8)
            w.protocol("WM_DELETE_WINDOW", done)

        # ---- updates (GitHub releases)
        def bg_update_check(self):
            def work():
                try:
                    info = check_for_update()
                    if info["newer"]:
                        self.updq.put(("auto", info))
                except Exception:
                    pass                                   # offline etc.: stay quiet
            threading.Thread(target=work, daemon=True).start()

        def check_updates_manual(self):
            self.upd_lbl.configure(text="Checking...", text_color=MUTED)

            def work():
                try:
                    self.updq.put(("manual", check_for_update()))
                except Exception:
                    self.updq.put(("error", None))
            threading.Thread(target=work, daemon=True).start()

        def show_update_dialog(self, info):
            if self._upd_win is not None and self._upd_win.winfo_exists():
                self._upd_win.lift()
                return
            w = ctk.CTkToplevel(self)
            self._upd_win = w
            w.title("Sonarix update")
            w.geometry("460x330")
            w.configure(fg_color=BG)
            w.resizable(False, False)
            w.attributes("-topmost", True)
            lbl(w, "Update available", 22, TXT, True).pack(pady=(24, 4))
            lbl(w, "Sonarix %s is ready  (you have v%s)" % (info["tag"], VERSION), 13, MUTED).pack()
            notes = (info.get("notes") or "").strip()
            if notes:
                lbl(w, notes[:280] + ("..." if len(notes) > 280 else ""), 11, MUTED, wraplength=400,
                    justify="left").pack(padx=26, pady=(12, 4))
            self._upd_state = lbl(w, "", 12, ACC)
            self._upd_state.pack(pady=(8, 0))
            self._upd_bar = ctk.CTkProgressBar(w, progress_color=ACC, fg_color=STROKE)
            self._upd_bar.set(0)
            row = ctk.CTkFrame(w, fg_color="transparent")
            row.pack(side="bottom", pady=22)
            self._upd_go = ctk.CTkButton(row, text="Update now", width=150, height=40, corner_radius=20, fg_color=ACC,
                                         hover_color="#67E8F9", text_color="#04141A", font=ctk.CTkFont(FONT, 13, "bold"),
                                         command=lambda: self.start_update(info, w))
            self._upd_go.pack(side="left", padx=8)
            ctk.CTkButton(row, text="Later", width=110, height=40, corner_radius=20, fg_color=BG2, hover_color=STROKE,
                          text_color=TXT, border_width=1, border_color=STROKE, font=ctk.CTkFont(FONT, 13, "bold"),
                          command=w.destroy).pack(side="left", padx=8)

        def start_update(self, info, win):
            if not getattr(sys, "frozen", False) or not info.get("installer"):
                import webbrowser                          # running from source: just open the release page
                webbrowser.open(info["page"])
                win.destroy()
                return
            self._upd_go.configure(state="disabled", text="Downloading...")
            self._upd_bar.pack(fill="x", padx=30, pady=(4, 6))

            def work():
                try:
                    dest = os.path.join(tempfile.gettempdir(), "Sonarix-Setup.exe")
                    download_file(info["installer"], dest, lambda p: self.updq.put(("progress", p)))
                    self.updq.put(("install", dest))
                except Exception as e:
                    self.updq.put(("fail", str(e)))
            threading.Thread(target=work, daemon=True).start()

        def _upd_text(self, text, color=ACC):
            try:
                if self._upd_win is not None and self._upd_win.winfo_exists():
                    self._upd_state.configure(text=text, text_color=color)
            except Exception:
                pass

        def on_update_event(self, kind, data):
            if kind == "progress":
                try:
                    self._upd_bar.set(data / 100.0)
                except Exception:
                    pass
                self._upd_text("Downloading...  %d%%" % data)
            elif kind == "install":
                self._upd_text("Installing... Sonarix restarts by itself.")
                if run_installer(data):
                    self.after(400, self.on_close)
                else:
                    self._upd_text("Could not start the installer (UAC was cancelled?).", BAD)
                    try:
                        self._upd_go.configure(state="normal", text="Try again")
                    except Exception:
                        pass
            elif kind == "fail":
                self._upd_text("Download failed: %s" % data, BAD)
                try:
                    self._upd_go.configure(state="normal", text="Try again")
                except Exception:
                    pass
            elif kind == "error":
                self.upd_lbl.configure(text="Could not check for updates (offline?)", text_color=BAD)
            elif kind in ("auto", "manual"):
                if data["newer"]:
                    self._update_info = data
                    self.upd_lbl.configure(text="Update available: %s  (you have v%s)" % (data["tag"], VERSION), text_color=WARN)
                    self.upd_btn.configure(text="Update to %s" % data["tag"], fg_color=ACC, hover_color="#67E8F9",
                                           text_color="#04141A", command=lambda: self.show_update_dialog(self._update_info))
                    if kind == "auto" and not self._prompted:
                        self._prompted = True
                        self.show_update_dialog(data)
                elif kind == "manual":
                    self.upd_lbl.configure(text="You're on the latest version (v%s)" % VERSION, text_color=GOOD)

        def toggle_usb(self):
            eng.usb_enabled = not eng.usb_enabled
            if eng.usb_enabled:
                self.usb_btn.configure(text="ON", fg_color=ACC, hover_color="#67E8F9", text_color="#04141A")
                self.usb_icon.configure(image=self.usb_img_on)
            else:
                self.usb_btn.configure(text="OFF", fg_color=STROKE, hover_color="#2A374D", text_color=MUTED)
                self.usb_icon.configure(image=self.usb_img_off)

        def on_close(self):
            try:
                eng.stop()
            except Exception:
                pass
            self.destroy()

        def log_line(self, line):
            self.log_box.configure(state="normal")
            self.log_box.insert("end", line + "\n")
            if int(self.log_box.index("end-1c").split(".")[0]) > 600:      # keep the log short
                self.log_box.delete("1.0", "101.0")
            self.log_box.see("end")
            self.log_box.configure(state="disabled")

        # ---- live refresh
        def tick(self):
            try:
                while True:
                    self.log_line(logq.get_nowait())
            except queue.Empty:
                pass
            s = eng.snapshot()
            T = self.tiles
            if self._mute_vis != s["mute_pc"]:                 # phone (or the saved setting) changed the switch
                self._mute_vis = s["mute_pc"]
                self.apply_mute_style(s["mute_pc"])
            try:
                while True:
                    kind, data = self.updq.get_nowait()
                    self.on_update_event(kind, data)
            except queue.Empty:
                pass
            self._set("usb", self.usb_lbl, text=s["usb"], text_color=GOOD if s["usb"].startswith("USB ready") else MUTED)
            if not s["running"]:
                self._set("pill", self.pill, text="Stopped", text_color=MUTED)
            elif not s["connected"]:
                self._set("pill", self.pill, text="Waiting for phone...  port %d" % s["port"], text_color=WARN)
            else:
                nm = s["name"] if len(s["name"]) <= 18 else s["name"][:17] + "."
                self._set("pill", self.pill, text="Connected  -  %s  (%s)" % (nm, s["link"]), text_color=GOOD)
            if not eng.mute_pc:
                mt, mc = "PC sound plays normally.", MUTED
            elif eng.mute_error:
                mt, mc = "Mute unavailable: %s" % eng.mute_error[:60], BAD
            elif eng._muted_by_us:
                mt, mc = "PC is silent, sound plays only on the phone. If the phone is silent too, turn this off.", ACC
            else:
                mt, mc = "The PC will go silent when the phone connects.", MUTED
            self._set("mute", self.mute_lbl, text=mt, text_color=mc)
            if s["connected"]:
                lat, rtt = s.get("lat"), s.get("rtt")
                if lat is not None:
                    T["Latency (est.)"].set("%d ms" % lat, GOOD if lat < 60 else (WARN if lat < 120 else BAD))
                    self.graph.push(lat, rtt or 0)
                T["Ping"].set("-" if rtt is None else "%.1f ms" % rtt)
                T["Phone jitter buffer"].set("-" if s.get("buf") is None else "%d ms" % s["buf"])
                T["Phone output buffer"].set("-" if s.get("out") is None else "%d ms" % s["out"])
                T["Bitrate  (out / in)"].set("%d / %d kbps" % (s["kbps_out"], s["kbps_in"]))
                T["Gaps / dropped"].set("%s / %s" % (s.get("under") or 0, (s.get("cdrop") or 0) + s["dropped"]))
                T["Format"].set("%.1f kHz  %s" % (s["rate"] / 1000.0, "stereo" if s["ch"] == 2 else "mono") if s["rate"] else s["mode"])
                u = int(s["uptime"])
                T["Uptime"].set("%02d:%02d" % (u // 60, u % 60))
                self.m_pc.set(s["level"])
                self.m_mic.set(s["mic_level"])
            else:
                for t in T.values():
                    t.set("-", MUTED)
                self.m_pc.set(0)
                self.m_mic.set(0)
            self.after(250, self.tick)

    App().mainloop()


def run_headless(port):
    eng = Engine(print)
    eng.start(port)
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        eng.stop()


_MUTEX = None


def single_instance():
    """False if another Sonarix PC window is already running (Windows only)."""
    global _MUTEX
    if os.name != "nt":
        return True
    try:
        import ctypes
        _MUTEX = ctypes.windll.kernel32.CreateMutexW(None, False, "Sonarix.PC.SingleInstance")
        return ctypes.windll.kernel32.GetLastError() != 183  # ERROR_ALREADY_EXISTS
    except Exception:
        return True


if __name__ == "__main__":
    if "--headless" not in sys.argv and not single_instance():
        try:
            import tkinter as _tk
            import tkinter.messagebox as _mb
            _r = _tk.Tk()
            _r.withdraw()
            _mb.showinfo("Sonarix", "Sonarix is already running.\nLook for it in the taskbar.")
        except Exception:
            pass
        sys.exit(0)
    if "--headless" in sys.argv:
        run_headless(int(sys.argv[sys.argv.index("--headless") + 1]) if len(sys.argv) > sys.argv.index("--headless") + 1 else DEFAULT_PORT)
    else:
        try:
            run_gui()
        except Exception:
            err = traceback.format_exc()
            with open(os.path.join(DATA_DIR, "sonarix_error.log"), "w", encoding="utf-8") as f:
                f.write(err)
            try:
                import tkinter.messagebox as mb
                mb.showerror("Sonarix", "Sonarix crashed. Details saved in sonarix_error.log\n\n" + err[-600:])
            except Exception:
                pass
