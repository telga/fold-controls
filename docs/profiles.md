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
| `components` | 1 to 200, unique `id`s. Unknown fields anywhere are rejected. |
| File size | 256 KiB maximum. |

## Components

Every component has `id`, `type`, `bounds` and optional `z`.

`bounds` is `[x, y, width, height]` as fractions of the control surface (below the control bar), all inside 0..1. Two components may overlap only if their `z` differs; the higher `z` receives the touch.

| `type` | Fields | Behaviour |
|---|---|---|
| `joystick` | `keys` {`up`,`down`,`left`,`right`: key}, `deadzone` 0..0.9 (0.18), `hysteresisDegrees` 0..20 (5), `floating` (true) | 8 directions; diagonals hold two keys; keys held, never repeated. |
| `cameraZone` | `sensitivityX`, `sensitivityY` 0.05..10 (1), `invertY`, `tapAction` (none) | Relative mouse from finger motion. No motion on touch-down or lift. |
| `button` | `action`, `label` | Held while the finger is down. |
| `radialMenu` | `sectors` (2..8 of {`label`, `action`}), `deadzoneDp` 8..120 (24), `label` | Hold, swipe, release commits one action. Sector 0 is up, clockwise. Centre or cancel commits nothing. |
| `keyboard` | `rows`: list of rows of {`key`, `width` 0.25..10 (1), `label`} | Each finger owns its key. A modifier tapped alone latches for the next key. |
| `trackpad` | `sensitivity` 0.05..10 (1.5), `tapToClick` (true) | Move, tap = left click, tap-then-hold = drag, two fingers = scroll, two-finger tap = right click. |

## Actions

```json
{ "type": "key", "code": "KEYCODE_M" }
{ "type": "mouse", "code": "MOUSE_LEFT" }
```

Only names in the allowlist (`foldkbm.core.Keys.byName`) are accepted: letters, digits, F1 to F12, punctuation, navigation, modifiers, `MOUSE_LEFT`, `MOUSE_RIGHT`, `MOUSE_MIDDLE`. There are no macros, sequences, timers, scripts or shell commands, and the format has no way to express them.

## GW2 bindings

The built-in `gw2-casual` assumes GW2 defaults: W A S D, 1 to 0, F1 to F4, Space jump, V dodge, F interact, Tab target, grave (`` ` ``) weapon swap, M I H O menus, Esc. Mount, mastery and action-camera toggles are not bound; check your own bindings, export the profile, edit, and import it back.
