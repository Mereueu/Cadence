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


def new_in_2(label):
    """Recording, lyrics, song info, visuals, widget and backup. Everything here runs while the player screen is open."""
    # The mix recorded on the decks: is it there, how long is it, and is there sound in it?
    found = [f for f in sh("shell", "ls", "'/sdcard/Music/Cadence mixes/'").splitlines() if f.endswith(".m4a")]
    if not found:
        say("  PROBLEM: no recorded mix was saved")
    else:
        sh("pull", f"/sdcard/Music/Cadence mixes/{found[-1]}", f"{OUT}/{label}-mix.m4a")
        r = subprocess.run(["ffmpeg", "-i", f"{OUT}/{label}-mix.m4a", "-af", "volumedetect", "-f", "null", "-"], capture_output=True, text=True).stderr
        os.remove(f"{OUT}/{label}-mix.m4a")
        val = lambda k: (re.search(k, r) or [0, "?"])[1]
        say(f"  recorded mix: {val(r'Duration: ([0-9:.]+)')} long, average {val(r'mean_volume: (.*) dB')} dB, peak {val(r'max_volume: (.*) dB')} dB")
    for l in sh("logcat", "-d", "-v", "brief", "CadenceVisuals:I", "*:S").splitlines()[-15:]:
        say("  visuals: " + l[:200])
    # Lyrics.
    tap_text("Lyrics", last=True); time.sleep(2); shot(f"{label}-a-lyrics"); alive("lyrics")
    sh("shell", "input", "keyevent", "4"); time.sleep(1)
    # Song info: change the title, let Android ask, and see that the file really has the new one.
    tap_text("More options", last=True); shot(f"{label}-b-song-menu")
    if tap_text("Edit song info", last=True):
        time.sleep(2)
        ns = nodes()
        top = next((n[3] for n in ns if n[0] == "Title"), 0)
        title = next((n for n in sorted(ns, key=lambda n: n[3]) if n[3] >= top and n[0] and n[0] != "Title"), None) if top else None
        if title:
            tap(title[2], title[3], 1)
            sh("shell", "input", "keyevent", "123"); sh("shell", "input", "text", "Edited"); time.sleep(1)
            sh("shell", "input", "keyevent", "4"); time.sleep(1)
            shot(f"{label}-b-edit")
            tap_text("Save", last=True); time.sleep(2)
            shot(f"{label}-b-edit-ask")
            if any(n[0] == "Allow" for n in nodes()):
                tap_text("Allow")
            time.sleep(6)
            shot(f"{label}-b-edit-done")
            where = f"Cadence mixes/{title[0]}.m4a" if title[0].startswith("Mix ") else f"{title[0]}.mp3"
            sh("pull", f"/sdcard/Music/{where}", "/tmp/edited.mp3")
            r = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration:format_tags=title,artist:stream=codec_type", "-of", "compact", "/tmp/edited.mp3"], capture_output=True, text=True).stdout
            say("  song info in the file: " + " / ".join(r.split()))
            if "Edited" not in r:
                say("  PROBLEM: the new title is not in the file")
        alive("song info")
    if not any(n[0] == "Visuals" for n in nodes()):
        sh("shell", "input", "keyevent", "4"); time.sleep(1)
    if not any(n[0] == "Library" for n in nodes()):
        tap_text("Close player", tries=1) or sh("shell", "input", "keyevent", "4"); time.sleep(1)
    # My mixes, then settings: backup and widget.
    open_menu(); tap_text("My mixes", last=True); time.sleep(2); shot(f"{label}-d-mixes"); alive("my mixes")
    sh("shell", "input", "keyevent", "4"); time.sleep(1)
    open_menu(); tap_text("Settings", last=True); time.sleep(2)
    for wanted in ("Add the widget", "Save a backup"):
        for _ in range(8):
            if any(n[0] == wanted for n in nodes()):
                break
            sh("shell", "input", "swipe", str(size[0] // 2), str(size[1] * 3 // 4), str(size[0] // 2), str(size[1] // 3), "500"); time.sleep(1)
        shot(f"{label}-e-settings")
        if not tap_text(wanted, tries=1):
            continue
        time.sleep(4); shot(f"{label}-e-{wanted.split()[-1]}-ask")
        tap_first("SAVE", "Save", "Add to home screen", "Add automatically"); time.sleep(4)
        shot(f"{label}-e-{wanted.split()[-1]}-done"); alive(wanted)
    say("  backup files: " + (", ".join(f for f in sh("shell", "ls", "/sdcard/Download/").splitlines() if "adence" in f) or "PROBLEM: none"))
    sh("shell", "input", "keyevent", "3"); time.sleep(4); shot(f"{label}-f-home-screen")
    sh("shell", "input", "swipe", str(size[0] * 4 // 5), str(size[1] // 2), str(size[0] // 5), str(size[1] // 2), "300"); time.sleep(2); shot(f"{label}-f-home-screen-2")

    # Last, because full-screen visuals without a graphics chip can hang the test phone.
    sh("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(3)
    # Visuals: MilkDrop first, then only the Fosfora ones.
    if not any(n[0] == "Visuals" for n in nodes()):
        tap_text("Player", last=True); time.sleep(2)
    if tap_text("Visuals", last=True):
        time.sleep(12); shot(f"{label}-c-visuals")
        if not alive("opening the visuals"):
            sh("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(6)
        for n in range(3):
            if any(x[0] in ("Fosfora only", "Loading the visuals…") for x in nodes()):
                break
            tap(size[0] / 2, size[1] / 2, 1)
            if tap_first("All visuals", "MilkDrop only"):
                time.sleep(3)
        for n in range(3):
            time.sleep(6); shot(f"{label}-c-fosfora-{n + 1}")
            tap(size[0] / 2, size[1] / 2, 1); tap_first("RANDOM")
        measure("visuals", 10)
        alive("visuals")
        sh("shell", "input", "keyevent", "4"); time.sleep(2)
    if "reason=6 (ANR)" in sh("shell", "dumpsys", "activity", "exit-info", PKG):
        say("  the app hung at some point; the main thread was doing this:")
        sh("root"); time.sleep(3)
        for f in sh("shell", "ls", "-t", "/data/anr/").split()[:1]:
            t = sh("shell", "cat", f"/data/anr/{f}")
            i = t.find('"main" prio')
            say("\n".join("    " + l[:170] for l in t[i:i + 6000].splitlines()[:40]))


def alive(step):
    ok = bool(sh("shell", "pidof", PKG).strip())
    if not ok:
        say(f"  CRASHED at: {step}")
        if label_now in dead:
            return False      # said once already
        dead.add(label_now)
        why = sh("shell", "dumpsys", "activity", "exit-info", PKG)
        for l in why.splitlines():
            if "reason=" in l and "sandboxed" not in l:
                say("    " + l.strip()[:400])
        # What the main thread was doing, if Android closed the app because it hung.
        sh("root"); time.sleep(3)
        for f in sh("shell", "ls", "-t", "/data/anr/").split()[:1]:
            t = sh("shell", "cat", f"/data/anr/{f}")
            i = t.find('"main" prio')
            say("\n".join("    " + l[:170] for l in t[i:i + 6000].splitlines()[:45]))
        log = sh("logcat", "-d", "-v", "brief", "-b", "main,crash,system").splitlines()
        odd = [l for l in log if re.search(r"DEBUG|chromium|CadenceVisuals|lowmemorykiller|lmkd|Fatal signal|ANR in|not responding|Choreographer", l)]
        say("\n".join("    " + l[:220] for l in odd[-25:]))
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
visuals_failed = []
dead = set()
label_now = ""

for label, apk in APKS:
    say(f"{label}")
    label_now = label
    r = subprocess.run(["adb", "install", "-r", apk], capture_output=True)
    say("  installed: " + r.stdout.decode().strip().splitlines()[-1])
    for p in ("READ_MEDIA_AUDIO", "POST_NOTIFICATIONS"):
        sh("shell", "pm", "grant", PKG, f"android.permission.{p}")
    # This emulator draws 3D without a graphics chip, and the visuals between the decks would hang it: off for now.
    sh("root"); time.sleep(4); sh("wait-for-device")
    home = f"/data/data/{PKG}"
    owner = sh("shell", "stat", "-c", "%u:%g", home).strip()
    sh("shell", f"mkdir -p {home}/shared_prefs && echo '<map><boolean name=\"small_too_much\" value=\"true\" /></map>' > {home}/shared_prefs/milkdrop.xml"
                f" && chown -R {owner} {home}/shared_prefs && chmod 771 {home}/shared_prefs && chmod 660 {home}/shared_prefs/milkdrop.xml && restorecon -R {home}/shared_prefs")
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
    time.sleep(12)
    if not alive("opening the decks"):
        # The second time the visuals between the decks stay off, and everything else can still be tried.
        say("  trying once more")
        sh("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(6)
        open_menu(); tap_text("DJ decks"); time.sleep(6)
        visuals_failed.append(label)
    shot(f"{label}-3z-decks-open")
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
    if new and not alive("loading decks"):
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
    rec = at.get("Record the mix")
    if rec:
        tap(*rec, 1)
    tap(*play[0]); tap(*play[-1])
    swipe(*fader, 600)
    time.sleep(1)
    tap(*sync_b, 5)
    shot(f"{label}-4-playing")
    measure("both decks playing")
    if not alive("playing"):
        continue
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
    if rec:
        tap(*rec, 4)
        shot(f"{label}-6c-recorded")
    measure("both decks paused", 10)
    if new:
        tap_first("Close decks"); time.sleep(2)
    else:
        deck_tap(21, 21, 3)
    shot(f"{label}-7-after-decks")
    open_menu(); tap_text("Auto DJ"); time.sleep(2)
    shot(f"{label}-8-auto-dj")
    alive("Auto DJ")
    if any(n[0] == "Make an auto mix" for n in nodes()):
        # Choose every song, let it find the order, play it and mix into the next song right away.
        tap_text("Make an auto mix"); time.sleep(2)
        tap_text("Choose all"); shot(f"{label}-8b-pick")
        pick = next((n for n in nodes() if n[0].startswith("Make the mix")), None)
        if pick:
            tap(pick[2], pick[3], 1); shot(f"{label}-8c-listening")
            for _ in range(60):
                if any(n[0] == "Play the mix" for n in nodes()):
                    break
                time.sleep(2)
            shot(f"{label}-8d-order")
            tap_text("Play the mix"); time.sleep(12)
            for n in range(2):
                if not any(x[0].lower() == "mix now" for x in nodes()):
                    sh("shell", "input", "swipe", str(size[0] // 2), str(size[1] * 3 // 4), str(size[0] // 2), str(size[1] // 2), "400"); time.sleep(1)
                tap_text("Mix now"); time.sleep(5); shot(f"{label}-8e-lined-up-{n + 1}")
                for m in range(5):
                    time.sleep(3); shot(f"{label}-8f-mixing-{n + 1}-{m + 1}")
                time.sleep(25)
            shot(f"{label}-8g-after")
            for l in sh("logcat", "-d", "-v", "brief", "CadenceMix:I", "*:S").splitlines():
                if "CadenceMix" in l:
                    say("  " + l.split("): ", 1)[-1][:200])
            alive("auto mix")
        else:
            say("  PROBLEM: could not choose songs for an auto mix")
        open_menu(); tap_text("Auto DJ"); time.sleep(2)
    sh("shell", "input", "keyevent", "4"); time.sleep(1)
    tap_text("Home", last=True)
    tap_first("Shuffle all", "Shuffle"); time.sleep(4)
    if any(n[0] == "Library" for n in nodes()):
        for tab in ("Home", "Library", "DJ", "Search"):
            tap_text(tab, last=True); shot(f"{label}-9-{tab.lower()}")
        tap_text("Player", last=True); time.sleep(2)
    shot(f"{label}-9-player")
    measure("player screen, playing")
    if rec:
        new_in_2(label)
    if alive("player"):
        finished.append(label)
    sh("shell", "am", "force-stop", PKG)

log = sh("logcat", "-d", "-v", "brief", "AndroidRuntime:E", "*:S")
crash = [l for l in log.splitlines() if PKG in l]     # the tool that reads the screen crashes too now and then
say("crashes in the log: " + ("none" if not crash else "\n" + "\n".join(log.splitlines()[:60])))
if len(finished) < len(APKS):
    say("NOT FULLY CHECKED: " + ", ".join(l for l, _ in APKS if l not in finished))
open(f"{OUT}/report.txt", "w").write("\n".join(report) + "\n")
if visuals_failed:
    say("PROBLEM: the visuals took the app down: " + ", ".join(visuals_failed))
    open(f"{OUT}/report.txt", "w").write("\n".join(report) + "\n")
sys.exit(1 if crash or visuals_failed or len(finished) < len(APKS) else 0)
