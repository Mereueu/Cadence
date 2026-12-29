#!/usr/bin/env python3
"""Runs Cadence on an Android emulator the way a person would and records what happens.

Usage: emulator-check.py OUT_DIR LABEL=APK [LABEL=APK ...]
For every APK (each installed over the one before): starts the app, puts two generated test tracks on
the DJ decks, plays, syncs and loops them, takes screenshots, and measures the work the app does.
"""
import math, os, re, struct, subprocess, sys, time, wave

PKG = "com.cadence.player"
OUT = sys.argv[1]
APKS = [a.split("=", 1) for a in sys.argv[2:]]
report = []


def sh(*args, check=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=180)
    if check and r.returncode:
        raise SystemExit(f"adb {args}: {r.stderr.decode()}")
    return r.stdout.decode(errors="replace")


def say(text):
    print(text, flush=True)
    report.append(text)


def track(path, bpm, hz, seconds=150):
    """A simple beat: kick on every beat, hi-hat between them, a bass note, quieter first 16 beats."""
    rate = 44100
    beat = 60 / bpm
    data = bytearray()
    for i in range(rate * seconds):
        t = i / rate
        p = t % beat
        v = 0.75 * math.sin(2 * math.pi * 55 * p) * math.exp(-p * 22)
        q = (t + beat / 2) % beat
        v += 0.18 * math.sin(2 * math.pi * 5200 * q * (1 + 0.3 * math.sin(i))) * math.exp(-q * 60)
        v += 0.16 * math.sin(2 * math.pi * hz * t)
        if t < 16 * beat:
            v *= 0.45
        data += struct.pack("<h", int(max(-1, min(1, v)) * 30000))
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate); w.writeframes(bytes(data))


def shot(name):
    raw = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    png = f"{OUT}/{name}.png"
    open(png, "wb").write(raw)
    subprocess.run(["convert", png, "-resize", "1600x1600>", "-quality", "82", f"{OUT}/{name}.jpg"])
    os.remove(png)


def nodes():
    sh("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    xml = sh("shell", "cat", "/sdcard/ui.xml")
    found = []
    for m in re.finditer(r"<node [^>]*>", xml):
        n = dict(re.findall(r'([\w-]+)="([^"]*)"', m.group(0)))
        b = list(map(int, re.findall(r"\d+", n.get("bounds", "0 0 0 0"))))
        if len(b) == 4:
            found.append((n.get("text", ""), n.get("content-desc", ""), (b[0] + b[2]) // 2, (b[1] + b[3]) // 2))
    return found


def tap(x, y, wait=1.0):
    sh("shell", "input", "tap", str(int(x)), str(int(y)))
    time.sleep(wait)


def tap_text(label, tries=4, last=False):
    for _ in range(tries):
        hits = [n for n in nodes() if label.lower() in (n[0].lower(), n[1].lower())]
        if hits:
            n = hits[-1 if last else 0]
            tap(n[2], n[3], 1.5)
            return True
        time.sleep(2)
    say(f"  could not find “{label}”")
    return False


def tap_first(*labels, **kw):
    """Taps the first of these that is on screen (labels differ between versions)."""
    for label in labels:
        for n in nodes():
            if label.lower() in (n[0].lower(), n[1].lower()):
                tap(n[2], n[3], 1.5)
                return True
    say("  could not find any of: " + ", ".join(labels))
    return False


def open_menu():
    return tap_first("Menu and settings", "More")


def deck_xy(x, y):
    """Position in the 844×390 DJ layout → pixels."""
    w, h = max(size), min(size)
    u = min(w / 844, h / 390)
    return (w - 844 * u) / 2 + x * u, (h - 390 * u) / 2 + y * u


def deck_tap(x, y, wait=1.0):
    tap(*deck_xy(x, y), wait)


def cpu_ms():
    pid = sh("shell", "pidof", PKG).split()
    if not pid:
        return None
    f = sh("shell", "cat", f"/proc/{pid[0]}/stat").rsplit(")", 1)[1].split()
    return (int(f[11]) + int(f[12])) * 10


def measure(name, seconds=20):
    sh("shell", "dumpsys", "gfxinfo", PKG, "reset")
    c0, t0 = cpu_ms(), time.time()
    time.sleep(seconds)
    c1, t1 = cpu_ms(), time.time()
    g = sh("shell", "dumpsys", "gfxinfo", PKG)
    val = lambda k: (re.search(k + r": ([^\n]+)", g) or [None, "?"])[1]
    load = "app not running" if c0 is None or c1 is None else f"{(c1 - c0) / (t1 - t0) / 10:.0f}% of one core"
    say(f"  {name}: processor {load}; {val('Total frames rendered')} frames, late {val('Janky frames')}, typical frame {val('50th percentile')}, slowest 5% {val('95th percentile')}")


def alive(step):
    ok = bool(sh("shell", "pidof", PKG).strip())
    if not ok:
        say(f"  CRASHED at: {step}")
    return ok


COVERS = {
    "First Light": ("#1B2F55", "#FF8A5C", "circle 340,250 340,100"),
    "Second Wind": ("#DCE7DD", "#2F6B4F", "ellipse 300,340 130,250 0,360"),
    "Half Step": ("#8E2F3C", "#F5C46B", "circle 200,300 200,180 circle 430,380 430,250"),
}
size = list(map(int, re.findall(r"(\d+)x(\d+)", sh("shell", "wm", "size"))[-1]))
os.makedirs(OUT, exist_ok=True)
sh("shell", "mkdir", "-p", "/sdcard/Music")
for name, bpm, hz in (("First Light", 124, 220.0), ("Second Wind", 128, 246.9), ("Half Step", 64, 220.0)):
    track(f"/tmp/{name}.wav", bpm, hz)
    # As MP3 with a cover, like real music: screens take their colours from it.
    back, front, shape = COVERS[name]
    subprocess.run(["convert", "-size", "600x600", f"xc:{back}", "-fill", front, "-draw", shape, f"/tmp/{name}.jpg"], check=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", f"/tmp/{name}.wav", "-i", f"/tmp/{name}.jpg", "-map", "0", "-map", "1", "-b:a", "192k", "-id3v2_version", "3",
                    "-metadata", f"title={name}", "-metadata", "artist=Test artist", "-metadata", f"album={name} album", "-disposition:v", "attached_pic", f"/tmp/{name}.mp3"], check=True)
    sh("push", f"/tmp/{name}.mp3", "/sdcard/Music/", check=True)
sh("shell", "content", "call", "--uri", "content://media", "--method", "scan_volume", "--arg", "external_primary")
time.sleep(5)
sh("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
sh("shell", "settings", "put", "global", "hide_error_dialogs", "1")   # other apps' pop-ups would cover Cadence
sh("shell", "am", "broadcast", "-a", "android.intent.action.CLOSE_SYSTEM_DIALOGS")
sh("logcat", "-c")
finished = []

for label, apk in APKS:
    say(f"{label}")
    r = subprocess.run(["adb", "install", "-r", apk], capture_output=True)
    say("  installed: " + r.stdout.decode().strip().splitlines()[-1])
    for p in ("READ_MEDIA_AUDIO", "POST_NOTIFICATIONS"):
        sh("shell", "pm", "grant", PKG, f"android.permission.{p}")
    start = sh("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
    say("  first start: " + (re.search(r"TotalTime: (\d+)", start) or [0, "?"])[1] + " ms")
    time.sleep(8)
    shot(f"{label}-1-home")
    if not alive("start"):
        continue
    open_menu()
    shot(f"{label}-2-menu")
    if not tap_text("DJ decks"):
        continue
    time.sleep(4)
    new = any(n[1] == "Sync deck A" for n in nodes())     # the 1.9 layout names its buttons
    if new:
        tap_first("Songs"); tap_first("All songs")
        shot(f"{label}-3a-songs")
        for side, song in (("A", "First Light"), ("B", "Second Wind")):
            ns = nodes()
            row = [n for n in ns if n[0].startswith(song)]
            keys = [n for n in ns if n[1] == f"Load on deck {side}"]
            if not row or not keys:
                say(f"  could not find {song} in the song list")
                break
            # The deck's own title may show the song too: take the one next to a load button.
            k = min(keys, key=lambda k: min(abs(k[3] - r[3]) for r in row))
            tap(k[2], k[3], 3)
        time.sleep(25)
        for panel in ("Hot cues", "Loops", "FX", "Songs"):
            tap_first(panel); shot(f"{label}-3b-{panel.lower().replace(' ', '-')}")
        tap_first("All songs"); shot(f"{label}-3c-all-songs")
        tap_first("Songs")
    else:
        for x, song in ((90, "First Light"), (770, "Second Wind")):
            deck_tap(x, 21, 3)
            tap_text(song, last=True)
            time.sleep(2)
        time.sleep(25)  # analysis and detailed waveforms
    shot(f"{label}-3-decks-loaded")
    if not alive("loading decks"):
        continue
    # Look the buttons up now: once the waveforms move, the screen can't be read any more.
    ns = nodes()
    names = [f"Play or pause deck {x}" for x in "AB"] if new else ["Play or pause"]
    play = sorted((n[2], n[3]) for n in ns if n[1] in names)
    if len(play) < 2:
        say("  could not find the PLAY buttons")
        continue
    at = {n[1]: (n[2], n[3]) for n in ns if n[1]}
    sync_b = at.get("Sync deck B") or deck_xy(533, 201)
    loop_b = at.get("Loop on deck B") or deck_xy(580, 357)
    fader = ((374, 284), (422, 284)) if new else ((352, 350), (422, 350))
    strokes = (((165, 180), (245, 180), 500), ((245, 180), (165, 180), 400)) if new else (((92, 225), (142, 225), 500), ((142, 225), (92, 225), 400))
    swipe = lambda a, b, ms: sh("shell", "input", "swipe", *[str(int(v)) for v in (*deck_xy(*a), *deck_xy(*b))], str(ms))
    tap(*play[0]); tap(*play[-1])
    swipe(*fader, 600)
    time.sleep(1)
    tap(*sync_b, 5)
    shot(f"{label}-4-playing")
    measure("both decks playing")
    alive("playing")
    tap(*loop_b, 3)                 # 4-beat loop on B
    shot(f"{label}-5-looping")
    measure("deck B looping", 12)
    shot(f"{label}-6-still-looping")
    tap(*loop_b, 2)
    alive("looping")
    # Scratch deck A three times: push, pull back, let go. It must carry on by itself afterwards.
    for n in range(3):
        for a, b, ms in strokes:
            swipe(a, b, ms)
        if n == 0:
            shot(f"{label}-6b-scratched")
        time.sleep(3)
    for l in sh("logcat", "-d", "-v", "brief", "CadenceDj:I", "*:S").splitlines():
        if "scratch" in l:
            say("  " + l.split("): ", 1)[-1])
    alive("scratching")
    tap(*play[0]); tap(*play[-1], 2)   # pause both
    measure("both decks paused", 10)
    if new:
        tap_first("Close decks"); time.sleep(2)
    else:
        deck_tap(21, 21, 3)
    shot(f"{label}-7-after-decks")
    open_menu(); tap_text("Auto DJ"); time.sleep(2)
    shot(f"{label}-8-auto-dj")
    alive("Auto DJ")
    sh("shell", "input", "keyevent", "4"); time.sleep(1)
    tap_text("Home", last=True)
    tap_first("Shuffle all", "Shuffle"); time.sleep(4)
    if any(n[0] == "Library" for n in nodes()):
        for tab in ("Home", "Library", "DJ", "Search"):
            tap_text(tab, last=True); shot(f"{label}-9-{tab.lower()}")
        tap_text("Player", last=True); time.sleep(2)
    shot(f"{label}-9-player")
    measure("player screen, playing")
    if alive("player"):
        finished.append(label)
    sh("shell", "am", "force-stop", PKG)

log = sh("logcat", "-d", "-v", "brief", "AndroidRuntime:E", "*:S")
crash = [l for l in log.splitlines() if "FATAL" in l or PKG in l or "Exception" in l]
say("crashes in the log: " + ("none" if not crash else "\n" + "\n".join(log.splitlines()[:60])))
if len(finished) < len(APKS):
    say("NOT FULLY CHECKED: " + ", ".join(l for l, _ in APKS if l not in finished))
open(f"{OUT}/report.txt", "w").write("\n".join(report) + "\n")
sys.exit(1 if crash or len(finished) < len(APKS) else 0)
