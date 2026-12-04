# Profile schema (version 1)

A profile is one JSON file. It is parsed and fully validated by `foldkbm.core.Profiles.parse`; anything that fails is rejected with a message and never replaces a working profile.

```json
{
  "schemaVersion": 1,
  "id": "gw2-casual",
  "name": "GW2 Casual",
  "mode": "gaming",
  "target": { "packageName": null },
  "components": [ ... ]
}
```

| Field | Rule |
|---|---|
| `schemaVersion` | Must be `1`. Other versions are rejected. |
| `id` | `[a-z0-9-]{1,40}`. Also the file name. Importing an existing id replaces that profile. |
| `name` | 1 to 60 characters. |
| `mode` | `gaming` or `desktop`. |
| `designAspect` | Width / height of the surface the layout was designed for (default 2). Overlaps between round controls are checked at this aspect. |
| `components` | 1 to 200, unique `id`s. Unknown fields anywhere are rejected. |
| File size | 256 KiB maximum. |

## Components

Every component has `id`, `type`, `bounds` and optional `z`. Buttons, camera zones and radial menus also take `shape`: `rect` (default) or `circle`.

`bounds` is `[x, y, width, height]` as fractions of the control surface: below the control bar, inside the navigation bar and gesture insets. All inside 0..1. A `circle` is the largest circle centred in its bounds, so it stays round on any screen, and only touches inside the circle hit it. Two components may overlap only if their `z` differs; the higher `z` receives the touch.

| `type` | Fields | Behaviour |
|---|---|---|
| `joystick` | `keys` {`up`,`down`,`left`,`right`: key}, `radiusDp` 20..200 (fits bounds), `deadzone` 0..0.9 (0.18), `hysteresisDegrees` 0..20 (5), `floating` (true) | 8 directions; diagonals hold two keys; keys held, never repeated. Floating: the stick centres where the thumb lands anywhere in `bounds`. |
| `cameraZone` | `sensitivityX`, `sensitivityY` 0.05..10 (1), `invertY`, `tapAction` (none) | Relative mouse from finger motion. No motion on touch-down or lift. |
| `button` | `action`, `label`, optional `icon` | Held while the finger is down. |
| `radialMenu` | `sectors` (2..8 of {`label`, `action`, optional `icon`}), `deadzoneDp` 8..120 (24), `wheelRadiusDp` 40..240 (110), `label`, optional `icon` | Hold the trigger to open the wheel, move in a direction, release to commit one action. Sector 0 is up, clockwise. Selection is by direction from where the thumb landed, so a short flick past the deadzone is enough. Releasing in the centre, a cancelled touch, a pause or Stop commits nothing. The wheel is drawn inside the surface even when the trigger is near an edge, and while it is open a finger landing on it presses nothing underneath. A light tick plays on each sector change. |
| `keyboard` | `rows`: list of rows of {`key`, `width` 0.25..10 (1), `label`} | Each finger owns its key. A modifier tapped alone latches for the next key. |
| `trackpad` | `sensitivity` 0.05..10 (1.5), `tapToClick` (true) | Move, tap = left click, tap-then-hold = drag, two fingers = scroll, two-finger tap = right click. |

## Actions

```json
{ "type": "key", "code": "KEYCODE_M" }
{ "type": "mouse", "code": "MOUSE_LEFT" }
```

Only names in the allowlist (`foldkbm.core.Keys.byName`) are accepted: letters, digits, F1 to F12, punctuation, navigation, modifiers, `MOUSE_LEFT`, `MOUSE_RIGHT`, `MOUSE_MIDDLE`. There are no macros, sequences, timers, scripts or shell commands, and the format has no way to express them.

Optional `icon` values are typed and validated: `radial`, `jump`, `dodge`, `interact`, `swap`, `map`, `inventory`, `hero`, `trading`, `close`, `guild`, `mastery`, `mount`, `autorun`. A profile without icons renders its labels, including imported version-1 profiles. An unknown icon is rejected rather than loading a missing glyph. The built-in font assets and their OFL/Apache licenses ship locally with the APK.

## GW2 Casual layout

```
 [Esc][Target][F1][F2][F3][F4][F5]       [-][+][LMB][MMB][RMB]
                                         0  9
                                      8      5    (Menu)        F1
                                    7    4      (     )         F
     ( floating                    6   3     ( Camera )   Jump  Swap
       joystick )                     2      (       )   Dodge  Autorun
                                       1
```

Left thumb: floating joystick (190dp throw) anywhere in the lower-left. Right thumb: round camera disc with skills 1 to 5 on an inner arc and 6 to 0 on an outer arc; Dodge (largest) and Jump just left of the right edge; Autorun, weapon Swap, Interact and F1 down the far-right column; the Menu trigger above-right of the camera at about 82% width × 39% height, between skill 5 and the action column. Top row is a single compact strip.

Bindings assume GW2 defaults: W A S D, 1 to 0, F1 to F5, Space jump, V dodge, F interact, Tab target, Esc, R autorun. Q is weapon swap here; GW2 binds Q to strafe left by default, so rebind weapon swap to Q in GW2. The top-right action button sends F1. The - and + buttons send Page Down and Page Up for camera zoom; MMB is a middle mouse click. Wheel: Map M, Inventory I, Hero H, Trading O, Escape, Guild G, Mastery J, Mount X. Mount and mastery have no GW2 default; X and J are placeholders, so set them to your own bindings.

The layout is generated by `qa/gen_gw2_profile.py`, which also checks spacing and minimum target size. Edit that script and rerun it rather than hand-editing coordinates.

When an app update ships a new built-in, an untouched copy updates itself. A copy you imported over is never replaced. An unknown copy from an older build is preserved byte-for-byte as `<id>.json.bak` before replacement.
