# foldkbm

A fold-aware Android control surface. The app you want to control (a game in GeForce NOW, a Linux desktop, any Android app) runs in the upper half of an unfolded phone; the lower half becomes touch controls that send real keyboard and mouse events to it.

- **Gaming profile:** movement joystick (held W/A/S/D with diagonals), relative-mouse camera zone, skill and menu buttons, a radial menu, mouse buttons.
- **Desktop profile:** full keyboard with chords and sticky modifiers, trackpad with tap, tap-and-drag and two-finger scroll.
- **Quick Settings tile** to turn it on and off. Turning it off releases every key and restores the target fullscreen.

No root, no game modification, no automation: one touch makes one deliberate input.

> Status: private MVP. Emulator gates pass (see [docs/STATUS.md](docs/STATUS.md)). The physical gate (Pixel + GeForce NOW + Guild Wars 2) has not been run yet.

## How it works

```
ControlView (touch, by pointer id)
  -> input-core Surface        pure Kotlin: joystick, camera, buttons, radial, keyboard, trackpad
  -> HeldInputs                 the one place key/button down/up is decided (reference counted)
  -> Controller                 session state, epoch, ordered bounded queue
  -> Shizuku UserService        runs as the shell user
  -> /system/bin/uinput         one virtual keyboard + relative mouse
  -> Android input -> focused app (upper split)
```

- The control surface is a normal activity placed in the lower half of Android's own split-screen. Its window is not focusable, so the game keeps keyboard focus while your fingers land on the controls.
- The backend checks the target still has focus before every new key press and every 250 ms while anything is held. If focus moves (notification shade, another app, lock screen) it releases everything and pauses. Resuming is manual.
- If the app process dies, the service releases what it held. If the service dies, its uinput device closes and Android cancels everything that device was holding.

## Requirements

- Android 14+ (built and tested against API 36).
- [Shizuku](https://shizuku.rikka.app/) running (Wireless debugging or adb). No root.

## Use

Phone install and dogfood guide: [docs/INSTALL.md](docs/INSTALL.md).

1. Install Shizuku and start it.
2. Open foldkbm, tap **Allow Shizuku access**, then **Add tile to Quick Settings**.
3. Pick a profile.
4. Open your game, pull down Quick Settings, tap **foldkbm**. The game moves to the top and the controls appear below.
5. Tap the tile again (or **Stop** in the control bar) to finish.

The control bar at the top of the lower half shows the state (ACTIVE / PAUSED), switches profile, resumes after a pause, and stops.

Guild Wars 2: enable Action Camera in game; the camera zone sends relative mouse motion, which GeForce NOW forwards as mouse look when it has pointer capture.

## Build and test

```fish
mise use -g java@temurin-21
set -x ANDROID_HOME ~/Android/Sdk
./gradlew :input-core:test assembleDebug
```

Outputs: `app/build/outputs/apk/debug/app-debug.apk` and `diagnostic-receiver/build/outputs/apk/debug/diagnostic-receiver-debug.apk`.

Emulator end-to-end suite (drives the emulator's touchscreen over its gRPC port, never your desktop):

```fish
emulator -avd fold36 -no-window -no-audio -grpc 8554 &
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r diagnostic-receiver/build/outputs/apk/debug/diagnostic-receiver-debug.apk
# Shizuku must be installed and started on the emulator, see docs/STATUS.md
uv venv qa/.venv; uv pip install --python qa/.venv/bin/python grpcio grpcio-tools
cp ~/Android/Sdk/emulator/lib/emulator_controller.proto qa/proto/
cd qa; .venv/bin/python -m grpc_tools.protoc -Iproto --python_out=. --grpc_python_out=. proto/emulator_controller.proto; cd ..
qa/.venv/bin/python qa/fold_qa.py
```

Results go to `evidence/report.json` (ignored by git).

## Profiles

Profiles are versioned JSON, validated before use. See [docs/profiles.md](docs/profiles.md). Built-ins: `input-core/src/main/resources/profiles/`. Import, export and reset are in Settings. A profile that fails validation is rejected and the working one stays.

## Security model

See [docs/security.md](docs/security.md).

## Not affiliated

Not affiliated with Google, NVIDIA or ArenaNet. Check GeForce NOW's and the game's current terms before use.
