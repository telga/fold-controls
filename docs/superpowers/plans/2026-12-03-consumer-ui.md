# FoldKBM Consumer UI Implementation Plan

> **For agentic workers:** Execute tasks in order; preserve input ownership, release and focus invariants.

**Goal:** Replace the prototype-looking control and settings UI with a cohesive dark-slate handheld interface, relocating only the radial trigger.

**Architecture:** Keep the input engine and normalized control bounds. Change the generated GW2 profile only for the wheel trigger; add optional, validated icon identifiers to profile buttons/sectors; use locally bundled Inter and Material Icons Round with their licenses. Centralize visual tokens and component artwork in the Android app. Renderer-only animations never postpone input dispatch.

**Tech Stack:** Kotlin Android Canvas, native View/Drawable/Typeface, kotlinx.serialization, Python profile generator and gRPC emulator QA.

**Spec:** User request, December 3, 2026, for complete FoldKBM visual UI/UX redesign and radial trigger at ~82%×39%.

## Global constraints

- Keep camera, joystick, skill arcs and other control geometry; only wheel trigger moves.
- Neutral #101114/#181A20/#22252D, border #353944, text #F1F3F5/#9299A6, accent #A5B4FC; green only active/success; muted red for Stop.
- No backend changes, no delayed input, no lost cancellation, no accidental wheel-through touch, no clipped wheel, no new runtime dependency.
- SVG/icon font and text font licenses travel with bundled assets.

## Review focus

1. New trigger must not overlap nearby skill/action circles at design and emulator aspect; test generator geometry and runtime audit.
2. Short flick uses touch-down origin even if wheel drawing clamps; test sector hit/centre cancel in core and emulator.
3. Wheel must block touches beneath it while a separate held joystick continues; test concurrent input and cancellation.
4. Pause, Stop and profile changes must drop visual animations as well as held input; test emulator lifecycle and no stale wheel frame.
5. Font/icon fallback and accessibility: test profile import with no icons, state text and Settings labels on the foldable screenshot.

## Tasks

### 1. Profile geometry and icons
- [ ] Add failing core test for wheel centre (0.82W, 0.39H), unchanged camera/skills, in-bounds wheel and concurrent joystick+wheel with cancellation.
- [ ] Add failing parse/round-trip test for optional icon identifiers and invalid icon rejection.
- [ ] Move trigger only in `qa/gen_gw2_profile.py`; generate JSON and run geometry checks.
- [ ] Extend `Profile.kt` for optional typed glyphs on buttons, trigger and sectors; update generator bindings and profile docs. Run `:input-core:test`.

### 2. Shared visual system and drawing
- [ ] Bundle Inter variable and Material Icons Round (OFL/Apache 2.0), add license files.
- [ ] Add app visual tokens (colors, typography, spacing, radii, depth, icon mapping, timing) and shared button/card drawables.
- [ ] Replace outlined controls with filled layered skills/utility/action surfaces, joystick rings and tick marks, camera dot-grid/crosshair, clear pressed/held/disabled states, icons and consistent typography; preserve touch dispatch.
- [ ] Redesign toolbar, wheel sectors/centre/overlay with visual-only open/selection/close animations; run build and core tests.
- [ ] Apply tokens/components to desktop keyboard, trackpad, Settings and profile choices, preserving labels and action handlers.

### 3. Visual and functional proof
- [ ] Build/install release on foldable emulator; capture before/after idle, active/pressed, wheel, desktop and Settings screenshots; inspect visually and adjust.
- [ ] Extend emulator QA for relocated trigger coordinates, sector selection/cancel and simultaneous movement with wheel; run full suite twice, including exact signed release APK.
- [ ] Obtain independent code/visual review, fix concrete issues, verify signed versioned APK and report physical-device limitations.
