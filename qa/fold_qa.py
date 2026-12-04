#!/usr/bin/env python3
"""
foldkbm emulator QA driver (spec section 10).

Drives the emulator through its gRPC console: touches enter at the emulator's virtual touchscreen,
exactly where the emulator window's own mouse input enters, and never through `adb shell input`. This
also gives real simultaneous multi-finger gestures, which host-mouse automation cannot (spec 10.4), and it
never touches the owner's desktop: no ydotool, no host pointer. Delivery is asserted from the diagnostic
receiver's FoldKbmDiag JSON log, never from screenshots alone.

Usage: qa/.venv/bin/python qa/fold_qa.py [--serial emulator-5554] [--grpc 8554] [--only T02,T05]
"""
import argparse, fcntl, json, os, re, subprocess, sys, time
from pathlib import Path

import grpc
from google.protobuf import empty_pb2
sys.path.insert(0, str(Path(__file__).parent))
import emulator_controller_pb2 as pb
import emulator_controller_pb2_grpc as pbg

ROOT = Path(__file__).resolve().parent.parent
EVIDENCE = ROOT / "evidence"
RECEIVER = "foldkbm.diag/.ReceiverActivity"
TILE = "foldkbm.app/.KbmTileService"
KEY = {"W": "KEYCODE_W", "A": "KEYCODE_A", "S": "KEYCODE_S", "D": "KEYCODE_D"}


class Device:
    def __init__(self, serial, grpc_port):
        self.serial = serial
        # The QA emulator is started with `-grpc <port>` bound to localhost for this run only.
        channel = grpc.insecure_channel(f"localhost:{grpc_port}")
        self.emu = pbg.EmulatorControllerStub(channel)
        self.emu.getStatus(empty_pb2.Empty(), timeout=10)

    def adb(self, *args, check=True):
        r = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True, text=True, timeout=60)
        if check and r.returncode != 0:
            raise RuntimeError(f"adb {' '.join(args)}: {r.stderr.strip()}")
        return r.stdout

    def sh(self, cmd):
        return self.adb("shell", cmd, check=False)

    # --- host touch (display pixels in the current rotation) -----------------------------------------
    def size(self):
        w, h = re.search(r"cur=(\d+)x(\d+)", self.sh("dumpsys window displays")).groups()
        return int(w), int(h)

    def _native(self, x, y):
        """gRPC touches are in the panel's natural orientation; map from the rotated display."""
        rot = int(re.search(r"mCurrentRotation=ROTATION_(\d+)", self.sh("dumpsys window displays")).group(1)) // 90
        w, h = self.size()
        return {0: (x, y), 1: (h - 1 - y, x), 2: (w - 1 - x, h - 1 - y), 3: (y, w - 1 - x)}[rot] if rot else (x, y)

    def touch(self, fingers):
        """fingers: {id: (x, y) or None}. None lifts that finger. One call is one simultaneous frame."""
        touches = []
        for fid, pos in fingers.items():
            if pos is None:
                touches.append(pb.Touch(identifier=fid, pressure=0))
            else:
                nx, ny = self._native(*pos)
                touches.append(pb.Touch(x=int(nx), y=int(ny), identifier=fid, pressure=1, touch_major=8))
        self.emu.sendTouch(pb.TouchEvent(touches=touches))

    def drag(self, fid, path, step_s=0.016, hold=True):
        for p in path:
            self.touch({fid: p}); time.sleep(step_s)
        if not hold:
            self.touch({fid: None})

    def posture(self, value):
        self.emu.setPosture(pb.Posture(value=value))

    def screenshot(self, name):
        EVIDENCE.mkdir(exist_ok=True)
        path = EVIDENCE / f"{name}.png"
        path.write_bytes(self.emu.getScreenshot(pb.ImageFormat(format=pb.ImageFormat.PNG)).image)
        return path

    # --- observation -----------------------------------------------------------------------------------
    def clear_log(self):
        # The emulator's 2 MiB ring rolls over in seconds under radio noise; size it up once per run.
        if not getattr(self, "_sized", False):
            self.adb("logcat", "-G", "16M"); self._sized = True
        self.adb("logcat", "-c")

    def receiver_events(self):
        out = self.adb("logcat", "-d", "-s", "FoldKbmDiag:I", "-v", "raw")
        return [json.loads(l) for l in out.splitlines() if l.startswith("{")]

    def fold_log(self):
        return self.adb("logcat", "-d", "-s", "FoldKbm:*", "-v", "brief")

    def focus(self):
        m = re.search(r"mCurrentFocus=Window\{\S+ u\d+ ([\w.]+)", self.sh("dumpsys window displays"))
        return m.group(1) if m else None

    def tasks(self):
        rx = re.compile(r"taskId=(\d+): ([\w.]+)/\S+ bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\].*visible=(\w+)")
        return [dict(id=int(g[0]), pkg=g[1], bounds=list(map(int, g[2:6])), visible=g[6] == "true")
                for g in rx.findall(self.sh("am stack list"))]

    def task(self, pkg):
        return next((t for t in self.tasks() if t["pkg"] == pkg and t["visible"]), None)

    def ui_nodes(self):
        """(label, x1, y1, x2, y2) for every node; label is its text, else its content description."""
        import xml.etree.ElementTree as ET
        self.sh("uiautomator dump /sdcard/fold-ui.xml >/dev/null")
        root = ET.fromstring(self.sh("cat /sdcard/fold-ui.xml"))
        out = []
        for n in root.iter("node"):
            label = n.get("text") or n.get("content-desc") or ""
            b = re.findall(r"-?\d+", n.get("bounds", ""))
            if label and len(b) == 4:
                out.append((label, *b))
        return out


class Fixture:
    """Session setup. Opening QS and tapping the tile is labelled guest-side setup, not proof of input."""

    def __init__(self, d: Device):
        self.d = d

    def tile_tap(self):
        d = self.d
        d.sh("cmd statusbar collapse"); time.sleep(.3)
        d.sh("cmd statusbar expand-settings"); time.sleep(1.5)
        for attempt in range(4):
            if attempt == 2:
                d.sh("cmd statusbar collapse"); time.sleep(.5); d.sh("cmd statusbar expand-settings"); time.sleep(2)
            for text, *b in d.ui_nodes():
                if text.startswith("foldkbm") or text in ("GW2 Casual", "Desktop", "Needs Shizuku", "Paused", "Starting…", "Error: tap to retry"):
                    x1, y1, x2, y2 = map(int, b)
                    d.sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
                    return True
            w, h = d.size()
            d.sh(f"input swipe {int(w * .8)} {int(h * .3)} {int(w * .2)} {int(h * .3)} 250"); time.sleep(1)
        raise RuntimeError("foldkbm tile not found in Quick Settings")

    def grant_shizuku(self):
        """Labelled setup: a fresh install must be allowed in Shizuku's own dialog, as a user would."""
        d = self.d
        d.sh("cmd statusbar collapse")
        d.sh("am start -W -n foldkbm.app/.SettingsActivity"); time.sleep(1.5)
        for want in ("Allow Shizuku access", "Allow all the time"):
            for text, *b in d.ui_nodes():
                if text == want:
                    x1, y1, x2, y2 = map(int, b)
                    d.touch({9: ((x1 + x2) / 2, (y1 + y2) / 2)}); time.sleep(.08); d.touch({9: None}); time.sleep(2)
                    break

    def start(self, profile="gw2-casual", target=RECEIVER):
        """Ends any session the way a user would (Stop), never force-stop: after a force-stop Android leaves
        the app 'stopped' and SystemUI drops tile taps until the app is opened again."""
        d = self.d
        self.end_session()
        d.sh("settings put system accelerometer_rotation 0"); d.sh("settings put system user_rotation 1")
        d.sh(f"cmd statusbar add-tile {TILE}")
        d.sh(f"am start -W -n {target}"); time.sleep(1)
        self.select_profile(profile)
        d.sh(f"am start -W -n {target}"); time.sleep(1)
        d.clear_log()
        # A tap counts once the control surface's window exists; logcat can drop lines right after -c,
        # so it is not used to decide whether to tap again (a second tap would toggle the session off).
        clicks_before = d.fold_log().count("tile click")
        for attempt in range(2):
            self.tile_tap()
            for _ in range(20):
                if self._surface_task(): break
                time.sleep(0.25)
            if self._surface_task(): break
            d.sh("cmd statusbar collapse"); time.sleep(1)
            if self._surface_task() or d.fold_log().count("tile click") > clicks_before: break  # slow, not missed: never re-toggle
        else:
            raise RuntimeError("tile tap did not open the control surface: " + d.fold_log()[-300:])
        for _ in range(60):
            log = d.fold_log()
            if re.search("Controlling|Paused|session error", log):
                break
            time.sleep(0.25)
        log = d.fold_log()
        if "session error" in log:
            raise RuntimeError(log)
        if "Controlling" not in log and "Paused" in log:
            # Focus did not reach the target after the split. The app asks the user to tap the game and
            # press Resume; QA does the same through the touchscreen.
            t = d.task("foldkbm.diag")
            if t:
                x1, y1, x2, y2 = t["bounds"]
                self.d.touch({9: ((x1 + x2) / 2, (y1 + y2) / 2)}); time.sleep(.05); self.d.touch({9: None}); time.sleep(.5)
            rect = self.control_rect(); dens = int(re.search(r"(\d+)", d.sh("wm density").splitlines()[-1]).group(1)) / 160
            self.d.touch({9: (rect[2] - 112 * dens, rect[1] + 14 * dens)}); time.sleep(.05); self.d.touch({9: None}); time.sleep(1.5)
            if "Controlling" not in d.fold_log():
                raise RuntimeError("could not resume: " + d.fold_log()[-300:])
        time.sleep(0.5)
        return self.control_rect()

    def select_profile(self, profile):
        d = self.d
        d.sh("am start -W -n foldkbm.app/.SettingsActivity"); time.sleep(1)
        name = {"gw2-casual": "GW2 Casual", "desktop": "Desktop"}[profile]
        for text, *b in d.ui_nodes():
            if text == name:
                x1, y1, x2, y2 = map(int, b); d.sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); break

    def _surface_task(self):
        out = self.d.sh("am stack list")
        return "foldkbm.app/foldkbm.app.ControlActivity" in out and "visible=true" in next(
            (l for l in out.splitlines() if "ControlActivity" in l and "taskId=" in l), "")

    def control_rect(self):
        t = self.d.task("foldkbm.app")
        if not t:
            raise RuntimeError("control surface not visible")
        return t["bounds"]

    def end_session(self):
        """End any session (active, paused, hidden) through the tile, the user's own off switch. A control
        window existing at all, visible or not, means a session is live."""
        d = self.d
        d.sh("cmd statusbar collapse")
        if "foldkbm.app.ControlActivity" not in d.sh("am stack list"):
            return
        self.tile_tap()
        for _ in range(24):
            if "foldkbm.app.ControlActivity" not in d.sh("am stack list"): break
            time.sleep(.25)
        d.sh("cmd statusbar collapse")

    def stop(self):
        """Cleanup at the end of a run or after a crash test. Reopening the app clears the 'stopped' state."""
        self.end_session()
        self.d.sh("am force-stop foldkbm.app")
        self.d.sh("am start -W -n foldkbm.app/.SettingsActivity"); self.d.sh("input keyevent KEYCODE_HOME")


class Layout:
    """Maps a profile component to display pixels, mirroring ControlView: a 28dp bar, 6dp padding, and the
    navigation-bar / mandatory-gesture insets the view lays controls out inside."""

    def __init__(self, d, rect, profile_id):
        self.rect = rect
        density = int(re.search(r"(\d+)", d.sh("wm density").splitlines()[-1]).group(1)) / 160
        self.bar = 28 * density
        self.pad = 6 * density
        self.density = density
        self.nav = self._nav_inset(d, rect)
        src = ROOT / "input-core/src/main/resources/profiles" / f"{profile_id}.json"
        self.components = {c["id"]: c for c in json.loads(src.read_text())["components"]}

    @staticmethod
    def _nav_inset(d, rect):
        """Bottom inset the control window sees: the nav bar / bottom gesture area overlapping it."""
        out = d.sh("dumpsys window displays")
        bottom = 0
        for m in re.finditer(r"type=(?:navigationBars|mandatorySystemGestures) frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\].*sideHint=BOTTOM", out):
            top = int(m.group(2))
            if rect[1] < top < rect[3]:
                bottom = max(bottom, rect[3] - top)
        return bottom

    def area(self):
        l, t, r, b = self.rect
        return l + self.pad, t + self.bar + self.pad, r - self.pad, b - self.nav - self.pad

    def box(self, cid):
        ax1, ay1, ax2, ay2 = self.area()
        w, h = ax2 - ax1, ay2 - ay1
        x, y, cw, ch = self.components[cid]["bounds"]
        return ax1 + x * w, ay1 + y * h, ax1 + (x + cw) * w, ay1 + (y + ch) * h

    def center(self, cid):
        x1, y1, x2, y2 = self.box(cid)
        return (x1 + x2) / 2, (y1 + y2) / 2

    def radius(self, cid):
        """Touch radius: the joystick's configured throw, else the circle inscribed in its bounds."""
        c = self.components[cid]
        if c.get("radiusDp"):
            return c["radiusDp"] * self.density
        x1, y1, x2, y2 = self.box(cid)
        return min(x2 - x1, y2 - y1) / 2

    def audit(self):
        """Geometry problems on screen: outside the safe area, overlapping, or touch targets under 40dp."""
        import itertools, math
        ax1, ay1, ax2, ay2 = self.area()
        problems, geo = [], {}
        for cid, c in self.components.items():
            x1, y1, x2, y2 = self.box(cid)
            if c.get("shape") == "circle":
                r = min(x2 - x1, y2 - y1) / 2
                geo[cid] = ("c", (x1 + x2) / 2, (y1 + y2) / 2, r)
                x1, y1, x2, y2 = geo[cid][1] - r, geo[cid][2] - r, geo[cid][1] + r, geo[cid][2] + r
            else:
                geo[cid] = ("r", x1, y1, x2, y2)
            if x1 < ax1 - 1 or y1 < ay1 - 1 or x2 > ax2 + 1 or y2 > ay2 + 1:
                problems.append(f"{cid} outside safe area")
            if c["type"] in ("button", "radialMenu") and min(x2 - x1, y2 - y1) / self.density < 39.5:
                problems.append(f"{cid} smaller than 40dp ({min(x2 - x1, y2 - y1) / self.density:.0f}dp)")
        for a, b in itertools.combinations(geo, 2):
            ga, gb = geo[a], geo[b]
            if ga[0] == gb[0] == "c" and math.hypot(ga[1] - gb[1], ga[2] - gb[2]) < ga[3] + gb[3] + 2 * self.density:
                problems.append(f"{a} touches {b}")
        return problems


# --- assertions on the receiver log ------------------------------------------------------------------
def keys(events):
    return [(e["action"], e["key"]) for e in events if e["kind"] == "key"]


def held_after(events):
    held = set()
    for e in events:
        if e["kind"] == "key":
            (held.add if e["action"] == "down" else held.discard)(e["key"])
    return held


class Run:
    def __init__(self):
        self.results = []

    def check(self, tid, name, ok, detail=""):
        self.results.append(dict(id=tid, name=name, result="pass" if ok else "fail", detail=detail))
        print(f"{'PASS' if ok else 'FAIL'} {tid} {name}" + (f" :: {detail}" if detail and not ok else ""))

    def blocked(self, tid, name, why):
        self.results.append(dict(id=tid, name=name, result="blocked", detail=why))
        print(f"BLOCKED {tid} {name} :: {why}")


def settle(d, secs=0.6):
    time.sleep(secs)
    return d.receiver_events()


# --- the scenarios -----------------------------------------------------------------------------------
def initial_downs(events):
    return [(a, k) for (a, k), e in zip(keys(events), [e for e in events if e["kind"] == "key"]) if a == "up" or e["repeat"] == 0]


def mouse(events):
    return [e for e in events if e["kind"] in ("mouse", "captured")]


def t02_t03_joystick(d, L, run):
    cx, cy = L.center("move"); r = L.radius("move")
    d.clear_log()
    d.drag(1, [(cx, cy), (cx, cy - r * .5), (cx, cy - r)]); time.sleep(.3)
    d.drag(1, [(cx + r * .7, cy - r * .7)]); time.sleep(.3)
    d.drag(1, [(cx + r, cy)]); time.sleep(.3)
    d.touch({1: None})
    ev = settle(d)
    got = initial_downs(ev)
    want = [("down", "KEYCODE_W"), ("down", "KEYCODE_D"), ("up", "KEYCODE_W"), ("up", "KEYCODE_D")]
    run.check("T02", "joystick cardinal/diagonal/neutral", got == want and not held_after(ev), f"got {got}")
    import math
    d.clear_log()
    path = [(cx, cy)] + [(cx + r * math.cos(math.radians(a)), cy - r * math.sin(math.radians(a))) for a in [10] + [25, 20] * 10]
    d.drag(1, path); d.touch({1: None})
    ev = settle(d)
    got = initial_downs(ev)
    run.check("T03", "hysteresis: wobble across 22.5° boundary", got == [("down", "KEYCODE_D"), ("up", "KEYCODE_D")], f"got {got}")


def capture(d, on):
    """Pointer capture is how GFN and GW2's action camera receive mouse look; the receiver toggles it on intent."""
    d.sh(f"am start -n {RECEIVER} --ez capture {'true' if on else 'false'}"); time.sleep(1)


def t04_camera(d, L, run):
    cx, cy = L.center("camera")
    capture(d, True)
    d.clear_log()
    d.touch({2: (cx, cy)}); time.sleep(.2)
    downs = mouse(settle(d, .3))
    d.drag(2, [(cx + 10 * i, cy) for i in range(1, 11)])
    d.touch({2: None}); time.sleep(.3)
    d.touch({2: (cx - 200, cy + 50)}); time.sleep(.2)
    d.drag(2, [(cx - 200, cy + 50 - 10 * i) for i in range(1, 6)])
    d.touch({2: None})
    ev = mouse(settle(d))
    dx = sum(e["relX"] for e in ev); dy = sum(e["relY"] for e in ev)
    expect_dx = 100 / L.density * 2; expect_dy = -50 / L.density * 2
    ok = not downs and abs(dx - expect_dx) <= 2 and abs(dy - expect_dy) <= 2 and all(e["buttons"] == 0 for e in ev)
    run.check("T04", "camera relative deltas, no jump on touch/lift/reposition (pointer captured)", ok,
              f"touch-down events={len(downs)} dx={dx} (want {expect_dx:.1f}) dy={dy} (want {expect_dy:.1f})")
    capture(d, False)
    return ev


def t05_concurrent(d, L, run):
    mx, my = L.center("move"); r = L.radius("move")
    cx, cy = L.center("camera"); sx, sy = L.center("skill1")
    capture(d, True)
    d.clear_log()
    d.touch({1: (mx, my)}); time.sleep(.05)
    d.touch({1: (mx, my - r)}); time.sleep(.1)
    d.touch({1: (mx, my - r), 2: (cx, cy)}); time.sleep(.1)
    d.touch({1: (mx, my - r), 2: (cx, cy), 3: (sx, sy)}); time.sleep(.1)
    for i in range(1, 8):
        d.touch({1: (mx, my - r), 2: (cx + 12 * i, cy), 3: (sx, sy)}); time.sleep(.02)
    d.touch({3: None}); d.touch({2: None}); d.touch({1: None})
    ev = settle(d)
    capture(d, False)
    k = initial_downs(ev)
    moved = sum(e["relX"] for e in mouse(ev))
    held_together = any(set(e.get("held", "").split(",")) >= {"KEYCODE_W", "KEYCODE_1"} for e in ev if e["kind"] == "key")
    ok = ("down", "KEYCODE_W") in k and ("down", "KEYCODE_1") in k and held_together and moved > 0 and not held_after(ev)
    run.check("T05", "movement + camera + skill concurrently (3 fingers)", ok, f"keys={k} dx={moved} together={held_together}")


def t06_skill(d, L, run):
    sx, sy = L.center("skill1")
    d.clear_log()
    d.touch({4: (sx, sy)}); time.sleep(.4); d.touch({4: None})
    ev = settle(d)
    run.check("T06", "skill hold then release: one down/up", initial_downs(ev) == [("down", "KEYCODE_1"), ("up", "KEYCODE_1")], f"{initial_downs(ev)}")


def wheel_point(L, sector, dist_dp):
    """Display point `dist_dp` from the wheel trigger centre, aimed at the middle of `sector` (0 = up, clockwise)."""
    import math
    wx, wy = L.center("wheel")
    n = len(L.components["wheel"]["sectors"])
    a = math.radians(sector * 360 / n)
    d = dist_dp * L.density
    return wx + d * math.sin(a), wy - d * math.cos(a)


def sector_code(L, i):
    return L.components["wheel"]["sectors"][i]["action"]["code"]


def t07_t08_wheel(d, L, run):
    wx, wy = L.center("wheel")
    # T07: drag up to Map, wander across the camera and skills, come back: exactly one M, no mouse, no skill.
    d.clear_log()
    d.drag(5, [(wx, wy), wheel_point(L, 0, 30), wheel_point(L, 0, 90), (wx + 400, wy - 200), wheel_point(L, 0, 90)])
    d.touch({5: None})
    ev = settle(d)
    run.check("T07", "wheel drag commits exactly Map, no camera or skill leak",
              initial_downs(ev) == [("down", "KEYCODE_M"), ("up", "KEYCODE_M")] and not mouse(ev), f"keys={initial_downs(ev)} mouse={len(mouse(ev))}")
    # RM-06: a 32dp flick toward a sector selects it without travelling to the drawn label.
    d.clear_log()
    d.drag(5, [(wx, wy), wheel_point(L, 2, 32)], step_s=0.01); d.touch({5: None})
    ev = settle(d)
    want = sector_code(L, 2)
    run.check("RM-06", f"short flick selects sector 2 ({want})", initial_downs(ev) == [("down", want), ("up", want)], f"{initial_downs(ev)}")
    # RM-03: sector boundaries, just either side of the line between sector 0 and 1.
    import math
    n = len(L.components["wheel"]["sectors"]); half = 180 / n
    for deg, idx in [(half - 4, 0), (half + 4, 1)]:
        d.clear_log()
        a = math.radians(deg); p = (wx + 80 * L.density * math.sin(a), wy - 80 * L.density * math.cos(a))
        d.drag(5, [(wx, wy), p]); d.touch({5: None})
        ev = settle(d)
        want = sector_code(L, idx)
        run.check("RM-03", f"{deg:.1f}° selects sector {idx} ({want})", initial_downs(ev) == [("down", want), ("up", want)], f"{initial_downs(ev)}")
    # T08: back to the centre deadzone before release: nothing.
    d.clear_log()
    d.drag(5, [(wx, wy), wheel_point(L, 0, 90), (wx + 2, wy + 2)])
    d.touch({5: None})
    ev = settle(d)
    run.check("T08", "wheel release in centre emits nothing", not keys(ev) and not mouse(ev), f"{keys(ev)}")
    # RM-04: the relocated wheel overlaps an edge of skill 5, not its centre.
    import math
    covered = "skill5"
    sx, sy = L.center(covered); button_radius = L.radius(covered)
    wheel_radius = L.components["wheel"]["wheelRadiusDp"] * L.density
    distance = math.dist((sx, sy), (wx, wy))
    overlap = wheel_radius + button_radius - distance
    run.check("RM-COVER", "relocated wheel temporarily covers an edge of skill 5", overlap > 2 * L.density,
              f"overlap={overlap / L.density:.1f}dp")
    if overlap > 2 * L.density:
        # Inside both circles, well away from their borders; a second finger must not press skill 5.
        tx = sx + (wx - sx) * button_radius * .7 / distance
        ty = sy + (wy - sy) * button_radius * .7 / distance
        d.clear_log()
        d.touch({5: (wx, wy)}); time.sleep(.1)
        d.touch({5: (wx, wy), 6: (tx, ty)}); time.sleep(.2)
        d.touch({6: None}); time.sleep(.05); d.touch({5: None})
        ev = settle(d)
        run.check("RM-04", f"open wheel blocks {covered} underneath it", not keys(ev) and not mouse(ev), f"{keys(ev)}")
    # A separate thumb can continue moving while the menu is open, and the wheel only commits on release.
    mx, my = L.center("move"); throw = L.radius("move")
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx, my - throw)}); time.sleep(.1)
    d.touch({1: (mx, my - throw), 5: (wx, wy)})
    d.touch({1: (mx, my - throw), 5: wheel_point(L, 0, 90)})
    time.sleep(.2)
    d.screenshot("gaming-wheel")
    during = initial_downs(d.receiver_events())
    d.touch({1: (mx, my - throw), 5: None}); time.sleep(.1)
    after_wheel = initial_downs(d.receiver_events())
    d.touch({1: None}); ev = settle(d)
    run.check("RM-JOYSTICK", "wheel selection preserves independent held movement",
              during == [("down", "KEYCODE_W")] and
              after_wheel == [("down", "KEYCODE_W"), ("down", "KEYCODE_M"), ("up", "KEYCODE_M")] and
              initial_downs(ev)[-1:] == [("up", "KEYCODE_W")] and not held_after(ev) and not mouse(ev),
              f"during={during} after_wheel={after_wheel} end={initial_downs(ev)}")


def t09_shared(d, L, run):
    """Esc pill held while the wheel commits its Escape sector: Esc stays down until the pill lifts."""
    ex, ey = L.center("escape")
    esc = next(i for i, s in enumerate(L.components["wheel"]["sectors"]) if s["action"]["code"] == "KEYCODE_ESCAPE")
    wx, wy = L.center("wheel")
    d.clear_log()
    d.touch({1: (ex, ey)}); time.sleep(.1)
    d.drag(2, [(wx, wy), wheel_point(L, esc, 90)]); d.touch({1: (ex, ey), 2: None}); time.sleep(.3)
    mid = initial_downs(settle(d, .2))
    d.touch({1: None})
    ev = settle(d)
    ok = mid == [("down", "KEYCODE_ESCAPE")] and initial_downs(ev) == [("down", "KEYCODE_ESCAPE"), ("up", "KEYCODE_ESCAPE")]
    run.check("T09", "two controls share Esc: held until last owner lifts", ok, f"mid={mid} end={initial_downs(ev)}")


def wheel_interrupted(d, fx, L, run):
    """Wheel open on a sector, joystick holding W, then the session pauses (screen off): nothing commits, W released."""
    mx, my = L.center("move"); r = L.radius("move"); wx, wy = L.center("wheel")
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx, my - r)}); time.sleep(.2)
    d.touch({1: (mx, my - r), 5: (wx, wy)}); time.sleep(.05)
    d.touch({1: (mx, my - r), 5: wheel_point(L, 0, 90)}); time.sleep(.2)
    d.sh("input keyevent KEYCODE_SLEEP"); time.sleep(1.5)
    d.touch({5: None, 1: None}); time.sleep(.3)
    ev = d.receiver_events()
    d.sh("input keyevent KEYCODE_WAKEUP"); d.sh("wm dismiss-keyguard"); time.sleep(1)
    k = initial_downs(ev)
    ok = ("down", "KEYCODE_W") in k and ("down", "KEYCODE_M") not in k and not held_after(ev)
    run.check("RM-02", "interrupted wheel never commits; movement released", ok, f"keys={k} held={held_after(ev)}")


def stop_mid_gesture(d, fx, L, run):
    """Stop in the control bar while moving, looking and holding a skill: everything released, session off."""
    mx, my = L.center("move"); r = L.radius("move"); sx, sy = L.center("skill2"); cx, cy = L.center("camera")
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx + r, my - r)}); time.sleep(.1)
    d.touch({1: (mx + r, my - r), 2: (sx, sy)}); time.sleep(.1)
    d.touch({1: (mx + r, my - r), 2: (sx, sy), 3: (cx, cy)}); time.sleep(.1)
    d.touch({1: (mx + r, my - r), 2: (sx, sy), 3: (cx + 20, cy)}); time.sleep(.1)
    rect = L.rect
    d.touch({1: (mx + r, my - r), 2: (sx, sy), 3: (cx + 20, cy), 4: (rect[2] - 35 * L.density, rect[1] + 14 * L.density)}); time.sleep(1.5)
    ev = d.receiver_events(); log = d.fold_log()
    d.touch({1: None, 2: None, 3: None, 4: None})
    k = initial_downs(ev)
    ok = {("down", "KEYCODE_W"), ("down", "KEYCODE_D"), ("down", "KEYCODE_2")} <= set(k) and not held_after(ev) and "state=DISABLED" in log
    run.check("T01b", "Stop during movement + camera + held skill releases all", ok, f"keys={k} held={held_after(ev)} disabled={'state=DISABLED' in log}")


def mouse_buttons(d, L, run):
    lx, ly = L.center("lmb")
    capture(d, True)
    d.clear_log()
    d.touch({6: (lx, ly)}); time.sleep(.2); d.touch({6: None})
    ev = mouse(settle(d))
    pressed = [e for e in ev if e["buttons"] & 1]
    released = ev and ev[-1]["buttons"] == 0
    capture(d, False)
    run.check("F-03b", "mouse button down/up delivered (LMB, captured)", bool(pressed) and bool(released), f"{[(e['action'], e['buttons']) for e in ev]}")


def zoom_and_middle(d, L, run):
    """+ / - send Page Up / Page Down; MMB sends a middle click (button bit 4) to the captured pointer."""
    d.clear_log()
    for cid in ("zoom-in", "zoom-out"):
        x, y = L.center(cid); d.touch({6: (x, y)}); time.sleep(.1); d.touch({6: None}); time.sleep(.1)
    k = initial_downs(settle(d))
    run.check("ZOOM", "+ sends Page Up, - sends Page Down",
              k == [("down", "KEYCODE_PAGE_UP"), ("up", "KEYCODE_PAGE_UP"), ("down", "KEYCODE_PAGE_DOWN"), ("up", "KEYCODE_PAGE_DOWN")], f"{k}")
    d.clear_log()
    for cid in ("autorun", "weapon-swap", "swap"):
        x, y = L.center(cid); d.touch({6: (x, y)}); time.sleep(.1); d.touch({6: None}); time.sleep(.1)
    k = initial_downs(settle(d))
    run.check("ACTIONS", "Autorun sends R, weapon Swap sends Q, F1 button sends F1",
              k == [(a, c) for c in ("KEYCODE_R", "KEYCODE_Q", "KEYCODE_F1") for a in ("down", "up")], f"{k}")
    capture(d, True)
    d.clear_log()
    x, y = L.center("mmb"); d.touch({6: (x, y)}); time.sleep(.2); d.touch({6: None})
    ev = mouse(settle(d))
    capture(d, False)
    run.check("MMB", "middle mouse button down/up", any(e["buttons"] & 4 for e in ev) and bool(ev) and ev[-1]["buttons"] == 0,
              f"{[(e['action'], e['buttons']) for e in ev]}")


def t12_focus_loss(d, L, run):
    mx, my = L.center("move"); r = L.radius("move")
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx, my - r)}); time.sleep(.3)
    # Something else takes focus while W is held.
    d.sh("am start -W -a android.settings.SETTINGS"); time.sleep(1.5)
    d.touch({1: (mx + 1, my - r)}); time.sleep(.3)
    ev = d.receiver_events()
    log = d.fold_log()
    d.touch({1: None})
    w_released = ("up", "KEYCODE_W") in keys(ev) and "KEYCODE_W" not in held_after(ev)
    run.check("T12", "focus loss releases held keys and stops injection", w_released and "SUSPENDED" in log, f"keys={initial_downs(ev)} suspended={'SUSPENDED' in log}")


def t13_shizuku_death(d, L, run):
    mx, my = L.center("move"); r = L.radius("move")
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx, my - r)}); time.sleep(.3)
    pid = d.sh("pidof foldkbm.app:input").strip()
    d.sh(f"kill -9 {pid}") if pid else None
    time.sleep(1.5)
    d.touch({1: None})
    ev = d.receiver_events(); log = d.fold_log()
    released = "KEYCODE_W" not in held_after(ev)
    run.check("T13", "backend death: held keys released by device teardown, error surfaced",
              released and "ERROR" in log, f"held={held_after(ev)} error={'ERROR' in log} pid={pid}")


def t14_client_death(d, fx, run, L):
    """App process killed with W held: the service's death recipient releases W; a new session starts clean."""
    mx, my = L.center("move"); r = L.radius("move")
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx, my - r)}); time.sleep(.3)
    pid = d.sh("pidof foldkbm.app").strip()
    d.sh(f"kill -9 {pid}") if pid else None
    time.sleep(1.5)
    d.touch({1: None})
    ev = d.receiver_events()
    released = ("down", "KEYCODE_W") in keys(ev) and "KEYCODE_W" not in held_after(ev)
    fx.stop(); d.sh("cmd statusbar collapse")
    try:
        L2 = Layout(d, fx.start("gw2-casual"), "gw2-casual")
        d.clear_log()
        sx, sy = L2.center("skill1"); d.touch({1: (sx, sy)}); time.sleep(.1); d.touch({1: None})
        fresh = initial_downs(settle(d)) == [("down", "KEYCODE_1"), ("up", "KEYCODE_1")]
    except RuntimeError as e:
        fresh = False
    run.check("T14", "client death releases held keys; restart gives a clean session", released and fresh,
              f"pid={pid} released={released} fresh={fresh}")


def t11_screen_off(d, L, run):
    mx, my = L.center("move"); r = L.radius("move")
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx, my - r)}); time.sleep(.3)
    d.sh("input keyevent KEYCODE_SLEEP"); time.sleep(1.5)
    ev = d.receiver_events(); log = d.fold_log()
    d.touch({1: None})
    d.sh("input keyevent KEYCODE_WAKEUP"); d.sh("wm dismiss-keyguard"); time.sleep(1.5)
    log2 = d.fold_log()
    ok = "KEYCODE_W" not in held_after(ev) and "SUSPENDED" in log and "state=ACTIVE" not in log2.split("SUSPENDED")[-1]
    run.check("T11a", "screen off suspends, releases, no auto-resume", ok, f"held={held_after(ev)}")


def t11_fold(d, L, run):
    mx, my = L.center("move"); r = L.radius("move")
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx, my - r)}); time.sleep(.3)
    d.posture(pb.Posture.POSTURE_CLOSED); time.sleep(2.5)
    ev = d.receiver_events(); log = d.fold_log()
    d.touch({1: None})
    d.posture(pb.Posture.POSTURE_OPENED); time.sleep(2.5)
    d.sh("input keyevent KEYCODE_WAKEUP"); d.sh("wm dismiss-keyguard"); time.sleep(1)
    log2 = d.fold_log()
    ok = "KEYCODE_W" not in held_after(ev) and ("SUSPENDED" in log or "DISABLED" in log) and "state=ACTIVE" not in log2.split("SUSPENDED")[-1]
    run.check("T11b", "fold closed suspends, releases, no auto-resume", ok, f"held={held_after(ev)} log_tail={log[-300:]}")


def t01_disable(d, fx, run):
    d.clear_log()
    fx.tile_tap(); time.sleep(3)
    log = d.fold_log(); tasks = d.tasks()
    controls_gone = not any(t["pkg"] == "foldkbm.app" and t["visible"] for t in tasks)
    target = next((t for t in tasks if t["pkg"] == "foldkbm.diag"), None)
    w, h = d.size()
    full = target and target["bounds"] == [0, 0, w, h]
    run.check("T01", "tile disable: controls removed, target restored fullscreen", "state=DISABLED" in log and controls_gone and bool(full),
              f"target={target and target['bounds']} controls_gone={controls_gone}")
    m = re.search(r"latency (.*)", log)
    return m.group(1) if m else "not recorded"


def t10_profile_switch(d, L, run):
    """Profile switch with a key held: everything is released before the desktop layout takes input."""
    mx, my = L.center("move"); r = L.radius("move")
    rect = L.rect
    d.clear_log()
    d.touch({1: (mx, my)}); d.touch({1: (mx, my - r)}); time.sleep(.3)
    # The profile button sits in the bar, right of centre: width-330dp .. width-154dp.
    bx = rect[2] - 242 * L.density; by = rect[1] + 14 * L.density
    d.touch({7: (bx, by)}); time.sleep(.1); d.touch({7: None}); time.sleep(1.5)
    ev = d.receiver_events(); log = d.fold_log()
    d.touch({1: None})
    switched = re.search(r"profile=(?!gw2-casual )([\w-]+) status=Paused: switching profile", log)
    after = log[switched.start():] if switched else ""
    ok = "KEYCODE_W" not in held_after(ev) and "state=ACTIVE" in after
    run.check("T10", "profile switch releases held input then activates new profile", ok, f"held={held_after(ev)} log={log[-300:]}")


def park_cursor(d, L):
    """An uncaptured cursor goes to whatever window it is over. Steer it to the middle of the target using
    the receiver's own reported position, with small trackpad strokes so it never runs into an edge zone."""
    px, py = L.center("pad")
    tx1, ty1, tx2, ty2 = d.task("foldkbm.diag")["bounds"]
    goal = ((tx1 + tx2) / 2, (ty1 + ty2) / 2)
    pos = None
    for _ in range(8):
        d.clear_log()
        if pos is None:
            stroke = (0, -60)
        else:
            gain = L.density / (L.components["pad"].get("sensitivity", 1.5) * 2)  # touch px per cursor px
            stroke = ((goal[0] - pos[0]) * gain, (goal[1] - pos[1]) * gain)
            stroke = tuple(max(-250, min(250, v)) for v in stroke)
            if abs(goal[0] - pos[0]) < 150 and abs(goal[1] - pos[1]) < 150:
                return
        d.drag(1, [(px, py)] + [(px + stroke[0] * i / 6, py + stroke[1] * i / 6) for i in range(1, 7)]); d.touch({1: None}); time.sleep(.5)
        moves = [e for e in d.receiver_events() if e["kind"] == "mouse"]
        if moves:
            pos = (moves[-1]["x"] + tx1, moves[-1]["y"] + ty1)


def desktop(d, L, run):
    kb = L.components["keys"]
    rows = kb["rows"]
    x1, y1, x2, y2 = L.box("keys")
    def key_center(code):
        rh = (y2 - y1) / len(rows)
        for ri, row in enumerate(rows):
            total = sum(k.get("width", 1) for k in row); x = x1
            for k in row:
                w = (x2 - x1) * k.get("width", 1) / total
                if k["key"] == code: return x + w / 2, y1 + rh * (ri + .5)
                x += w
        raise KeyError(code)
    def tap(code, fid=1):
        d.touch({fid: key_center(code)}); time.sleep(.06); d.touch({fid: None}); time.sleep(.06)
    d.clear_log()
    for c in "HI": tap(f"KEYCODE_{c}")
    # Ctrl+C as a chord.
    d.touch({1: key_center("KEYCODE_CTRL_LEFT")}); time.sleep(.05)
    d.touch({1: key_center("KEYCODE_CTRL_LEFT"), 2: key_center("KEYCODE_C")}); time.sleep(.05)
    d.touch({2: None}); time.sleep(.05); d.touch({1: None}); time.sleep(.05)
    # Sticky shift then A, then F5.
    tap("KEYCODE_SHIFT_LEFT"); tap("KEYCODE_A"); tap("KEYCODE_F5")
    ev = settle(d)
    k = initial_downs(ev)
    chord = next((e for e in ev if e["kind"] == "key" and e["key"] == "KEYCODE_C" and e["action"] == "down"), None)
    shifted = next((e for e in ev if e["kind"] == "key" and e["key"] == "KEYCODE_A" and e["action"] == "down"), None)
    ok = (k[:4] == [("down", "KEYCODE_H"), ("up", "KEYCODE_H"), ("down", "KEYCODE_I"), ("up", "KEYCODE_I")]
          and chord and chord["meta"] & 0x1000 and shifted and shifted["meta"] & 0x1
          and ("down", "KEYCODE_F5") in k and not held_after(ev))
    run.check("T18", "desktop typing, Ctrl+C chord meta, sticky Shift, F5", bool(ok),
              f"keys={k} ctrl_meta={chord and chord['meta']} shift_meta={shifted and shifted['meta']}")
    px, py = L.center("pad")
    park_cursor(d, L)
    d.clear_log()
    d.drag(1, [(px, py)] + [(px + 8 * i, py) for i in range(1, 8)]); d.touch({1: None}); time.sleep(.4)
    d.touch({1: (px, py)}); time.sleep(.05); d.touch({1: None}); time.sleep(.1)   # tap
    d.touch({1: (px, py)}); time.sleep(.05)                                       # tap-and-hold drag
    d.drag(1, [(px + 8 * i, py) for i in range(1, 6)]); d.touch({1: None}); time.sleep(.4)
    d.touch({1: (px, py), 2: (px + 120, py)}); time.sleep(.03)                    # two-finger scroll
    for i in range(1, 8): d.touch({1: (px, py + 20 * i), 2: (px + 120, py + 20 * i)}); time.sleep(.02)
    d.touch({1: None, 2: None})
    ev = mouse(settle(d))
    moved = sum(e["relX"] for e in ev if e["buttons"] == 0)
    dragged = [e for e in ev if e["buttons"] & 1 and e["relX"] > 0]
    scrolled = sum(e["vscroll"] for e in ev)
    ok = moved > 0 and dragged and scrolled < 0 and ev[-1]["buttons"] == 0
    run.check("T19", "trackpad move, tap, drag with LMB held, two-finger scroll", bool(ok),
              f"moved={moved} drag_events={len(dragged)} vscroll={scrolled} last_buttons={ev and ev[-1]['buttons']}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", default="emulator-5554")
    ap.add_argument("--grpc", type=int, default=8554)
    a = ap.parse_args()
    latency = "not recorded"
    EVIDENCE.mkdir(exist_ok=True)
    lock = open(f"/tmp/foldkbm-qa-{a.serial}.lock", "w")
    fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)  # one interactive worker per emulator
    d = Device(a.serial, a.grpc)
    fx = Fixture(d)
    run = Run()
    meta = dict(serial=a.serial, sdk=d.sh("getprop ro.build.version.sdk").strip(), release=d.sh("getprop ro.build.version.release").strip(),
                device=d.sh("getprop ro.product.model").strip(), shizuku=d.sh("dumpsys package moe.shizuku.privileged.api | grep -m1 versionName").strip(),
                commit=subprocess.run(["git", "-C", str(ROOT), "rev-parse", "--short", "HEAD"], capture_output=True, text=True).stdout.strip())
    d.sh("settings put system accelerometer_rotation 0"); d.sh("settings put system user_rotation 1")
    d.posture(pb.Posture.POSTURE_OPENED)
    try:
        fx.grant_shizuku()
        rect = fx.start("gw2-casual")
        L = Layout(d, rect, "gw2-casual")
        tgt = d.task("foldkbm.diag")
        run.check("F-04", "target upper, controls lower, target keeps focus",
                  tgt["bounds"][3] <= rect[1] and d.focus() == "foldkbm.diag", f"target={tgt['bounds']} control={rect} focus={d.focus()}")
        d.screenshot("gaming-active")
        sx, sy = L.center("skill2")
        d.touch({7: (sx, sy)}); time.sleep(.16); d.screenshot("gaming-pressed"); d.touch({7: None})
        problems = L.audit()
        run.check("UX-03", "gaming layout inside insets, no overlaps, targets >= 40dp", not problems, "; ".join(problems))
        ax1, ay1, ax2, ay2 = L.area(); wx, wy = L.center("wheel")
        radius = L.components["wheel"]["wheelRadiusDp"] * L.density
        wheel_x = min(max(wx, ax1 + radius), ax2 - radius)
        wheel_y = min(max(wy, ay1 + radius), ay2 - radius)
        run.check("RM-LOC", "trigger at 82% x 39% in safe surface; wheel cannot clip",
                  abs((wx - ax1) / (ax2 - ax1) - .82) < .015 and
                  abs((wy - ay1) / (ay2 - ay1) - .39) < .015 and
                  ax1 <= wheel_x - radius and wheel_x + radius <= ax2 and
                  ay1 <= wheel_y - radius and wheel_y + radius <= ay2,
                  f"trigger=({wx:.0f},{wy:.0f}) wheel=({wheel_x:.0f},{wheel_y:.0f}) radius={radius:.0f} safe={L.area()}")
        log = d.fold_log()
        run.check("F-01", "Shizuku UserService connects as shell and arms", "state=ACTIVE" in log, log[-300:])
        t02_t03_joystick(d, L, run)
        cam = t04_camera(d, L, run)
        run.check("F-03", "captured pointer receives SOURCE_MOUSE_RELATIVE deltas", bool(cam) and all(e["source"] == 0x20004 for e in cam),
                  f"sources={sorted({e['source'] for e in cam})}")
        mouse_buttons(d, L, run)
        zoom_and_middle(d, L, run)
        t05_concurrent(d, L, run)
        t06_skill(d, L, run)
        t07_t08_wheel(d, L, run)
        t09_shared(d, L, run)
        wheel_interrupted(d, fx, L, run)
        L = Layout(d, fx.start("gw2-casual"), "gw2-casual")
        t10_profile_switch(d, L, run)
        L = Layout(d, fx.start("desktop"), "desktop")
        d.screenshot("desktop-active")
        desktop(d, L, run)
        fx.select_profile("gw2-casual")
        latency = t01_disable(d, fx, run)
        print("latency (touch -> backend ack, emulator):", latency)

        L = Layout(d, fx.start("gw2-casual"), "gw2-casual")
        stop_mid_gesture(d, fx, L, run)
        L = Layout(d, fx.start("gw2-casual"), "gw2-casual")
        t12_focus_loss(d, L, run)
        L = Layout(d, fx.start("gw2-casual"), "gw2-casual")
        t11_screen_off(d, L, run)
        L = Layout(d, fx.start("gw2-casual"), "gw2-casual")
        t11_fold(d, L, run)
        L = Layout(d, fx.start("gw2-casual"), "gw2-casual")
        t13_shizuku_death(d, L, run)
        L = Layout(d, fx.start("gw2-casual"), "gw2-casual")
        t14_client_death(d, fx, run, L)
    finally:
        for fid in range(1, 8):
            try: d.touch({fid: None})
            except Exception: pass
        d.posture(pb.Posture.POSTURE_OPENED)
        fx.stop()
    meta["latency"] = latency
    for tid, why in [("F-05/T16/T17", "needs the owner's Pixel and GeForce NOW (physical gate)"),
                     ("T20", "Linux desktop session (Termux X11/Andronix) not installed on the emulator")]:
        run.blocked(tid, "physical/manual", why)
    report = dict(meta=meta, results=run.results)
    (EVIDENCE / "report.json").write_text(json.dumps(report, indent=1))
    fails = [r for r in run.results if r["result"] == "fail"]
    print(f"\n{sum(r['result'] == 'pass' for r in run.results)} pass, {len(fails)} fail, "
          f"{sum(r['result'] == 'blocked' for r in run.results)} blocked -> {EVIDENCE / 'report.json'}")
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
