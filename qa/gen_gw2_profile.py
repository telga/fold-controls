#!/usr/bin/env python3
"""Generates the built-in gw2-casual profile and checks its geometry.

Layout is designed in dp on the Fold's landscape control surface (W x H below, after the control bar,
padding and navigation inset). Bounds are written normalized; circles keep their shape at any aspect
because the engine draws a circle as the largest one centred in its bounds.

Run: python3 qa/gen_gw2_profile.py   (rewrites input-core/src/main/resources/profiles/gw2-casual.json)
"""
import itertools
import json
import math
from pathlib import Path

W, H = 870.0, 349.0           # dp, Pixel Fold-class inner display in landscape, lower half
GAP = 6.0                      # minimum dp between drawn controls
PILL_TOP, PILL_BOTTOM = 2.0, 42.0

# Right thumb cluster: camera disc, skills 1-5 on an inner arc, 6-0 on an outer arc (angles from +x, CCW).
CAMERA = (608.0, 241.0, 104.0)  # centre x, centre y, radius (enlarged; arcs follow it)
INNER_R, INNER_ANGLES, INNER_D = 138.0, [205, 177, 149, 121, 93], 56.0
OUTER_R, OUTER_FROM, OUTER_TO, OUTER_D = 195.0, 180.0, 100.0, 46.0

SECTORS = [("Map", "KEYCODE_M", "map"), ("Inventory", "KEYCODE_I", "inventory"),
           ("Hero", "KEYCODE_H", "hero"), ("Trading", "KEYCODE_O", "trading"),
           ("Escape", "KEYCODE_ESCAPE", "close"), ("Guild", "KEYCODE_G", "guild"),
           ("Mastery", "KEYCODE_J", "mastery"), ("Mount", "KEYCODE_X", "mount")]


def build():
    comps, geo = [], {}

    def norm_circle(cx, cy, d):
        return [round((cx - d / 2) / W, 4), round((cy - d / 2) / H, 4), round(d / W, 4), round(d / H, 4)]

    def norm_box(x1, y1, x2, y2):
        return [round(x1 / W, 4), round(y1 / H, 4), round((x2 - x1) / W, 4), round((y2 - y1) / H, 4)]

    def button(cid, label, code, cx, cy, d, kind="key", icon=None):
        c = {"id": cid, "type": "button", "shape": "circle", "bounds": norm_circle(cx, cy, d),
             "action": {"type": kind, "code": code}, "label": label}
        if icon:
            c["icon"] = icon
        comps.append(c)
        geo[cid] = ("c", cx, cy, d / 2)

    def pill(cid, label, code, x1, x2, kind="key"):
        comps.append({"id": cid, "type": "button", "bounds": norm_box(x1, PILL_TOP, x2, PILL_BOTTOM),
                      "action": {"type": kind, "code": code}, "label": label})
        geo[cid] = ("r", x1, PILL_TOP, x2, PILL_BOTTOM)

    # Left thumb: floating stick anywhere in the lower-left region; 95dp throw (190dp, ~22% under v1).
    comps.append({"id": "move", "type": "joystick", "bounds": norm_box(0, PILL_BOTTOM + 50, 280, H), "radiusDp": 95,
                  "keys": {"up": "KEYCODE_W", "down": "KEYCODE_S", "left": "KEYCODE_A", "right": "KEYCODE_D"},
                  "deadzone": 0.18, "hysteresisDegrees": 5, "floating": True})

    cx, cy, cr = CAMERA
    comps.append({"id": "camera", "type": "cameraZone", "shape": "circle", "bounds": norm_circle(cx, cy, 2 * cr),
                  "sensitivityX": 1.0, "sensitivityY": 1.0})
    geo["camera"] = ("c", cx, cy, cr)
    for k, a in zip("12345", INNER_ANGLES):
        r = math.radians(a)
        button("skill" + k, k, "KEYCODE_" + k, cx + INNER_R * math.cos(r), cy - INNER_R * math.sin(r), INNER_D)
    for i, k in enumerate("67890"):
        r = math.radians(OUTER_FROM - (OUTER_FROM - OUTER_TO) * i / 4)
        button("skill" + k, k, "KEYCODE_" + k, cx + OUTER_R * math.cos(r), cy - OUTER_R * math.sin(r), OUTER_D)

    # Right edge column: the panic buttons biggest and lowest, nearest the resting thumb.
    rx = W - 40
    # Dodge/Jump step left one column; Autorun and weapon swap take the far-right slots.
    lx = rx - 74
    button("dodge", "Dodge", "KEYCODE_V", lx, H - 38, 68, icon="dodge")
    button("jump", "Jump", "KEYCODE_SPACE", lx, H - 118, 58, icon="jump")
    button("autorun", "Autorun", "KEYCODE_R", rx, H - 38, 56, icon="autorun")
    button("weapon-swap", "Swap", "KEYCODE_Q", rx, H - 112, 56, icon="swap")
    button("interact", "F", "KEYCODE_F", rx, H - 186, 50, icon="interact")
    button("swap", "F1", "KEYCODE_F1", rx, H - 246, 50)

    # Right-thumb radial trigger in the open pocket between skill 5 and the action column.
    # The wheel opens temporarily over nearby controls; its centre stays on the trigger at this aspect.
    wx, wy = W * 0.82, H * 0.39
    comps.append({"id": "wheel", "type": "radialMenu", "shape": "circle", "bounds": norm_circle(wx, wy, 60),
                  "label": "Menu", "icon": "radial", "deadzoneDp": 24, "wheelRadiusDp": 110,
                  "sectors": [{"label": l, "action": {"type": "key", "code": c}, "icon": icon} for l, c, icon in SECTORS]})
    geo["wheel"] = ("c", wx, wy, 30)

    # Top row: compact pills, menus left, mouse buttons right.
    pill("escape", "Esc", "KEYCODE_ESCAPE", 8, 80)
    pill("target", "Target", "KEYCODE_TAB", 88, 172)
    for i in range(5):
        x = 188 + 72 * i
        pill(f"f{i + 1}", f"F{i + 1}", f"KEYCODE_F{i + 1}", x, x + 64)
    # Camera zoom (GW2 default Page Up / Page Down), clear of skill 0 below.
    pill("zoom-out", "-", "KEYCODE_PAGE_DOWN", 606, 654)
    pill("zoom-in", "+", "KEYCODE_PAGE_UP", 662, 710)
    pill("lmb", "LMB", "MOUSE_LEFT", 718, 762, "mouse")
    pill("mmb", "MMB", "MOUSE_MIDDLE", 770, 814, "mouse")
    pill("rmb", "RMB", "MOUSE_RIGHT", 822, 866, "mouse")

    profile = {"schemaVersion": 1, "id": "gw2-casual", "name": "GW2 Casual", "mode": "gaming",
               "target": {"packageName": None}, "designAspect": round(W / H, 3), "components": comps}
    return profile, geo


def problems(geo):
    out = []

    def extent(g):
        return (g[1] - g[3], g[2] - g[3], g[1] + g[3], g[2] + g[3]) if g[0] == "c" else g[1:]

    for a, b in itertools.combinations(geo, 2):
        ga, gb = geo[a], geo[b]
        if ga[0] == gb[0] == "c":
            gap = math.hypot(ga[1] - gb[1], ga[2] - gb[2]) - ga[3] - gb[3]
        elif "c" in (ga[0], gb[0]):
            c, r = (ga, extent(gb)) if ga[0] == "c" else (gb, extent(ga))
            nx, ny = min(max(c[1], r[0]), r[2]), min(max(c[2], r[1]), r[3])
            gap = math.hypot(c[1] - nx, c[2] - ny) - c[3]
        else:
            A, B = extent(ga), extent(gb)
            gap = max(B[0] - A[2], A[0] - B[2], B[1] - A[3], A[1] - B[3])
        if gap < GAP:
            out.append(f"{a}/{b} gap {gap:.1f}dp")
    for k, g in geo.items():
        x1, y1, x2, y2 = extent(g)
        if x1 < 0 or y1 < 0 or x2 > W or y2 > H:
            out.append(f"{k} outside surface")
        if min(x2 - x1, y2 - y1) < 40:
            out.append(f"{k} under 40dp")
    return out


if __name__ == "__main__":
    profile, geo = build()
    bad = problems(geo)
    if bad:
        raise SystemExit("layout problems:\n  " + "\n  ".join(bad))
    out = Path(__file__).resolve().parent.parent / "input-core/src/main/resources/profiles/gw2-casual.json"
    out.write_text(json.dumps(profile, indent=1) + "\n")
    print(f"wrote {out} ({len(profile['components'])} components, no layout problems)")
