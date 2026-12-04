# Installing foldkbm on your phone

About 10 minutes the first time.

## 1. Get the APK onto the phone

Build it (or use the copy in `dist/`):

```fish
cd ~/Projects/fold-controls
./gradlew :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk dist/foldkbm-0.6.apk
```

Then either:

- **USB / wireless adb:** `adb install -r dist/foldkbm-0.6.apk`
- **No adb:** send the APK to yourself (Drive, KDE Connect, email), open it on the phone, allow "Install unknown apps" for that app when Android asks.

Later builds install over this one and keep your settings, because they're signed with the same dogfood key (`~/.config/foldkbm/dogfood.jks`). Back that key up; if it's lost, the next build needs an uninstall first.

## 2. Start Shizuku

1. Install **Shizuku** from the Play Store and open it.
2. Settings → Developer options → turn on **Wireless debugging** (connect to Wi-Fi first).
3. In Shizuku, tap **Pairing**, then pair from the Wireless debugging screen with the code shown.
4. Tap **Start**. It should say "Shizuku is running".

Shizuku stops when the phone reboots. Repeat step 4 after a reboot (pairing is remembered).

## 3. Set up foldkbm

1. Open **foldkbm**.
2. Tap **Allow Shizuku access**, then **Allow** in the dialog.
3. Tap **Add tile to Quick Settings** → **Add tile**.
4. Pick **GW2 Casual** (or **Desktop**).

## 4. Play

1. Unfold the phone and turn it **sideways**.
2. Open GeForce NOW and start Guild Wars 2. In GW2 settings, turn on **Action Camera**.
3. Pull down Quick Settings and tap **foldkbm**. The game moves to the top half and the controls appear underneath.
4. If the bar says **PAUSED**, tap the game once, then **Resume**.
5. Done: tap the tile again, or **Stop** in the control bar. The game goes back to full screen.

Controls: left thumb anywhere bottom-left = joystick (WASD). Right thumb: the round **LOOK** disc, skills 1 to 5 around it, 6 to 0 on the outer ring, Dodge and Jump beside the right edge, Autorun (R) / Swap (Q) / F / F1 down the far right. **MENU** sits above-right of the camera, between skill 5 and the action column: hold, flick toward an option, let go. Let go in the middle to cancel; the left joystick can stay held while the menu is open. Top strip: Esc, Target, F1 to F5, **-** (Page Down / zoom out), **+** (Page Up / zoom in), LMB, **MMB** (middle mouse click), RMB. The bar above switches profile (`GW2 Casual`), resumes and stops.

Mount (X) and Mastery (J) on the wheel are placeholders: GW2 has no default for them. Set the same keys in GW2, or change the profile (below).

## 5. When something is off

Open foldkbm → **Copy debug report**, paste it in a note, and fill in what you were doing. The report holds device, build, state, latency and the app's own log. It never contains keys you pressed.

Worth noting in particular:
- Anything that stays held after you lift your finger (critical).
- Input landing outside the game.
- Camera feeling wrong: too fast, slow, jumpy.
- Buttons you keep missing or hitting by accident (say which, and which thumb).

To change bindings: **Export selected profile**, edit the JSON (see `docs/profiles.md`), **Import profile**. A bad file is rejected and your current profile stays.
