# Security model

Fold Controls injects keyboard and mouse input as the shell user (through Shizuku). That is a real privilege, so the design keeps it narrow.

## What the privileged side can do

The Shizuku UserService (`app/src/main/java/fold/controls/InputService.kt`) exposes a fixed AIDL interface:

| Call | Does |
|---|---|
| `findTarget` | Reads `am stack list`; returns the top task not owned by Fold Controls, SystemUI or the launcher. |
| `split` / `unsplit` | Moves that task into Android's native split-screen and back. |
| `focusedPackage` | Reads the focused window from `dumpsys window displays`. |
| `arm` / `disarm` | Starts or stops accepting input for one session epoch and one target package. |
| `submit` | Key down/up, relative motion and scroll for codes in the key allowlist. |
| `releaseAll` | Releases everything the service holds. |

There is no generic command, file or shell endpoint. Every shell command it runs is a fixed argv; the only arguments are integers and package names parsed from the system's own output.

## Safety invariants

- **Only the target gets input.** A new key press is accepted only while the armed target package holds focus. While anything is held, focus is rechecked every 250 ms; if it moves (notification shade, another app, lock screen, permission dialog), everything is released and the session pauses. Pausing never resumes on its own.
- **No stuck input.** `HeldInputs` is the only place that decides key/button transitions and is reference counted per owner. The service keeps a ledger of what it actually pressed and releases it on disarm, epoch change, client death, focus loss, screen off, fold closed, rotation and profile switch. If the service process itself dies, its uinput device is closed and Android cancels its held keys.
- **No stale input.** Every command carries the session epoch; the service drops commands from any other epoch.
- **No automation.** Each command comes from a touch. Profiles cannot express sequences, repeats, timers or macros.
- **No collection.** The app does not log or store typed keys. Logs record session state changes and latency only. The diagnostic receiver logs input by design and is a separate test-only APK; do not install it for normal use.
- **No network.** The app has no INTERNET permission.

## Known limits

- **Mouse clicks and scrolls follow the cursor, not keyboard focus.** The focus check covers key presses. With an uncaptured cursor (desktop trackpad), a click lands on whatever window is under the cursor, which can be the split divider or system bars. Android gives the shell no supported way to read the cursor position, so this is not enforced. In gaming mode the target holds pointer capture, so clicks go to it.
- Focus checks race with focus changes: a key pressed in the same few milliseconds as a focus change can reach the newly focused window before the next check. The window is at most one check interval (100 ms cached for presses).
- Window and focus state is read by parsing `dumpsys` / `am` text. Output changes across Android versions would show up as a refusal to start or arm, not as injection into the wrong window.
- Shizuku itself, once authorised, lets this app run code as the shell user. Only authorise builds you trust.
