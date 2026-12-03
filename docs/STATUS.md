# Status and feasibility evidence

Emulator: `sdk_gphone64_x86_64`, Android 16 (API 36), AVD `pixel_10_pro_fold` profile, landscape, posture OPENED. Shizuku 13.6.0 (started over adb, server uid 2000 `shell`). Input driven through the emulator's gRPC `sendTouch` (the emulator's own touchscreen), never `adb shell input`. Delivery asserted from the diagnostic receiver's event log, not screenshots.

Last full run against the signed v0.4 release APK: **33 pass, 0 fail, 2 blocked** on the foldable emulator. Two consecutive runs at this count passed; `evidence/report.json` records the latest run. Physical thumb reach and GeForce NOW compatibility are not emulator-verified.

## Feasibility gates (spec section 2)

| Gate | Result | How |
|---|---|---|
| F-01 Shizuku UserService | **Pass (emulator)** | UserService runs as uid 2000, binds, arms, survives use. Reconnect after death: T13/T14. |
| F-02 Keyboard injection | **Pass (emulator)** | `/system/bin/uinput` virtual keyboard from the shell user. W+D held together, modifiers carry meta (Ctrl+C meta 0x1000, Shift 0x1), releases exact. |
| F-03 Relative mouse | **Pass (emulator)** | Same uinput device has REL_X/REL_Y/REL_WHEEL/REL_HWHEEL and BTN_LEFT/RIGHT/MIDDLE. With pointer capture the target receives `SOURCE_MOUSE_RELATIVE` deltas matching the input exactly. Without capture the deltas move the system cursor (desktop mode). |
| F-04 Partition + focus | **Pass (emulator)** | WM Shell native split: target in the upper stage, controls in the lower. Lower window is `FLAG_NOT_FOCUSABLE`, so the target keeps key focus while touches land on the controls. |
| F-05 GFN on Pixel | **Not run** | Needs your Pixel 11 Pro Fold, GeForce NOW and GW2. |
| F-06 Lifecycle + posture | **Pass (emulator)** | Fold closed, screen off, focus loss, service death, client death, profile switch, tile off: all release held keys; no auto-resume. |
| F-07 Emulator test loop | **Pass** | `qa/fold_qa.py`: build-independent driver, emulator lock, evidence in `evidence/report.json`. Reusable procedure in the Hermes skill `android-emulator-qa`. |

API used: Shizuku 13.1.5 `bindUserService`; `/system/bin/uinput -` (JSON register/inject); `dumpsys activity service SystemUIService WMShell splitscreen moveToSideStage|exitSplitScreen`; `am stack list`; `dumpsys window displays`.

## Acceptance tests (spec section 11)

| ID | Result |
|---|---|
| T01 tile enable/disable, restore fullscreen | Pass |
| T02 joystick cardinal / diagonal / neutral | Pass |
| T03 hysteresis across the 22.5° boundary | Pass |
| T04 camera drag / lift / reposition, no jump | Pass |
| T05 movement + camera + skill, three fingers | Pass |
| T06 skill hold / release / cancel | Pass |
| T07 wheel commits exactly one action, no camera leak | Pass |
| RM-LOC relocated trigger at 82% × 39%, wheel clamped in safe area | Pass (core + emulator) |
| RM-COVER / RM-04 open wheel intercepts touches on the covered edge of skill 5 | Pass |
| RM-JOYSTICK joystick stays held while wheel selects and releases | Pass |
| RM-03 / RM-06 sector boundary and short-flick accuracy | Pass |
| T08 wheel centre / cancel emits nothing | Pass |
| T09 shared key held until the last owner releases | Pass |
| T10 profile switch releases everything first | Pass |
| T11 fold closed, screen off: suspend, release, no auto-resume | Pass |
| T12 focus loss stops injection | Pass |
| T13 backend death: release via device teardown, error shown | Pass |
| T14 client death: release, clean restart | Pass |
| T15 malformed profile rejected, old kept | Pass (unit) |
| T16 / T17 GW2 on GFN on Pixel, 30-minute session | Not run: physical |
| T18 desktop typing, chords, sticky modifier, F-keys | Pass |
| T19 trackpad move / tap / drag / two-finger scroll | Pass |
| T20 Linux desktop session | Not run: no Termux X11 on the emulator |
| T21 latency + random cancellation | Pass: 1,000 randomized gesture rounds with zero stuck keys (unit); touch-to-ack p50 0.4 ms, p95 8.6 ms, p99 9.7 ms, 0 overflow (emulator, n=135) |
| T22 clean install onboarding | Partly: settings flow exists; not walked by a new user |

Latency is touch receipt to backend acknowledgement. It does not include delivery to the target or GFN network time.

## Visual evidence

`dist/before-after-v0.4.png` compares the v0.3 and v0.4 gaming idle/wheel surfaces at the same crop. Individual v0.4 captures: `dist/gaming-layout-v0.4.png`, `dist/gaming-pressed-v0.4.png`, `dist/gaming-wheel-v0.4.png`, `dist/desktop-v0.4.png`, `dist/settings-v0.4.png`, `dist/settings-bottom-v0.4.png`. The wheel screenshot was taken with W held on the joystick and Map highlighted. Emulator screenshots establish layout and rendering, not physical thumb comfort; those need the phone.

## Known limitations

- **Unverified on hardware.** Pixel window behaviour, Shizuku over Wireless debugging, and how GeForce NOW treats a uinput mouse are unknown until F-05.
- **Focus after split can lag.** If the target does not have focus within 2 s of splitting, the session starts PAUSED; tap the game, then **Resume** in the control bar.
- **Window and focus state is parsed from `dumpsys`/`am` text.** A format change on another Android version shows up as a refusal to start, not wrong-window input.
- **Split ratio is Android's default (50/50).** Configurable split (UX-01) and size/opacity/handedness settings (UX-05) are not built.
- **Haptics:** one fixed tick on key transitions and a light tick on wheel-sector changes; no per-control intensity.
- **No IME text entry (DT-06).** The keyboard sends raw keys only.

## Running the physical gate (F-05, T16, T17)

1. Install Shizuku on the Pixel and start it through Wireless debugging.
2. `adb install -r dist/foldkbm-0.4.apk` (needs your OK: it installs on your phone).
3. Open foldkbm, allow Shizuku, add the tile, pick GW2 Casual.
4. Unfold, rotate to landscape, open GeForce NOW and start GW2. Enable Action Camera.
5. Tap the tile. Check: run (W + diagonals), look around (camera zone), use skills while moving, open Map from the wheel, stop the tile and confirm nothing stays held.
6. Note anything odd using the dogfood template in the spec (section 13).
