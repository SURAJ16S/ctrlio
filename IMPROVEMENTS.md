# Ctrlio audit (second pass, after the racing release)

"Verified" = a test, lint run or a real run on the phone showed it. "Unverified" = never checked on real hardware.

## 1. Results of this audit

| Check | Result |
|---|---|
| Phone unit tests (engine, protocol, layouts, sharing, gyro, sequences, tilt, racing) | pass |
| Server tests (10 unit, 20 simulation incl. 30 % loss/replay/panic, 1 UDP end to end) | pass |
| Android lint | 1 error found and fixed (see F1); 7 warnings, 3 fixed, 4 left on purpose |
| Server clippy | no errors; unused code removed; 11 style hints left (harmless) |
| Manifest | no debuggable flag, no cleartext/web view, backup off; one exported activity with a `ctrlio://layout` link, which only opens an import preview |
| Permissions | internet, network and Wi-Fi state, vibrate, wake lock (for the Wi-Fi lock), camera only through the QR scanner. No location, contacts, storage, microphone or advertising ID |
| Network | UDP only; encrypted and authenticated (ChaCha20-Poly1305, X25519), single-use pairing code, per-IP rate limit, replay window |

## 2. Findings

### Fixed in this audit
- **F1 (was a crash risk on Android 7-10):** the refresh-rate code called `Activity.display`, which exists only from Android 11. It was wrapped so it would not crash, but it silently did nothing on older phones. Now uses the `windowManager` display on all versions.
- **F2:** the pedal glow rebuilt its gradient every frame while a pedal was held. Now rebuilt only when strength, colour or height changes.
- **F3:** the game view did not report clicks to accessibility services (`performClick`). Added.
- **F4:** PROTOCOL.md did not describe the PONG roster fields or the ACCEPT flags. Documented.
- **F5:** unused server code (old stick helper, two colour constants) removed so the build has no warnings of our own.

### Open, in order of importance
1. **Wheel direction, strength and range are unverified in a real game.** The maths is unit-tested (both landscape orientations, clockwise = right), and the screen showed live angles, but nobody has driven a car with it. Check clockwise turns the car right; if not, add an Invert switch.
2. **Gyro aim, QR scan with the camera and the `ctrlio://` link are unverified on the phone.**
3. **No real game has been run through ViGEm.** Use Tester -> From Windows (XInput) once with the ViGEmBus driver installed.
4. **Game vibration is not wired** (decided not needed). The server and phone code exist; only the force-feedback callback is missing.
5. **The Racing preset sends keyboard keys** (Space, Shift, L, H) as well as gamepad buttons, so it runs in "both" mode. Games that read only a gamepad ignore them; games that read keyboard first may conflict. Easy to change by copying the layout.
6. **Phone identity key is stored in plain app storage**; server key and trusted list in plain files. Acceptable for a home tool; Android Keystore and Windows DPAPI would harden both.
7. **Debug APK (13 MB), unsigned exe.** A release build with shrinking would be about 5-6 MB; code signing removes the Windows SmartScreen warning.
8. **Pedals are one finger each**; two fingers on one pedal are ignored (intended), but sliding off the pill edge keeps the value until release.
9. **Strings are hard-coded**; nothing is translatable yet.
10. **Dependencies are behind** (activity-compose 1.9.3 vs 1.13, lifecycle 2.8.7 vs 2.11). Not security fixes; update with a test run.
11. **Rotation 2 (reverse portrait) of the tilt formula is untested**; the wheel only runs in landscape, so this has no effect today.

### Privacy
No analytics, ads, accounts or advertising ID. The default device name is "My phone"; no phone model is read. The only contact details in the app are the ones you chose to put in the Support card (links and UPI id, used only as links on the phone). The email address of the "Report an issue" button is opened in your mail app and nothing is attached.

## 3. Features added since the first audit
Gamepad tester, minimal PC and phone look, layout share by QR/link, macros, gyro aiming, type/voice/clipboard to PC, multi-player roster badge, Wi-Fi low-latency lock + top refresh rate, racing layout (tilt wheel, analog pedals, gears, rewind, lights, horn), connect button that disconnects, responsive PC window.

## 4. Suggested next steps
1. Drive a car once: verify wheel direction, pedals and keys in a real game (item 1, 3, 5).
2. Release build and signed exe (item 7).
3. Roadmap v1.1/v1.2 items in ROADMAP.md: latency read-out, single-instance guard, tray icon, installer.
