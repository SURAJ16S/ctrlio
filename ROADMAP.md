# Ctrlio roadmap: from "works" to "best in class"

Competitors compared (from general knowledge of their public feature lists, not re-verified today): Touch, Unified Remote, Monect PC Remote, Steam Link / Remote Play, and the many "virtual gamepad" apps. Status below is for Ctrlio as built.

## 1. Where Ctrlio stands

| Area | Ctrlio now | Typical competitor |
|---|---|---|
| Gamepad (Xbox 360 via ViGEm) | Yes, up to 4 pads | Yes (Touch, Monect) |
| Keyboard, mouse, touchpad on one screen | Yes | Often separate apps/modes |
| Layout editor, groups, copy, undo | Yes | Basic or paid |
| Macros / sequences | Yes | Paid or missing |
| Share layouts by QR/link | Yes | Rare |
| Gyro aiming | Yes (unverified on device) | Some |
| Type / voice / clipboard to PC | Yes | Unified Remote (paid) |
| Encrypted, authenticated, pair-once | Yes | Often plain UDP/TCP |
| Built-in gamepad tester | Yes | No |
| No ads, no analytics, offline | Yes | Rare |
| Low-latency Wi-Fi mode | **No** | Few |
| Tray icon, installer, auto-update | **No** | Yes |
| Other input: PS4/DualShock, motion | **No** | Few |

Our edge is already real: security, privacy, one-screen mixed input, sharing, tester. The gaps are feel (haptics, latency), polish (tray, installer) and reach (per-game profiles, remote play).

## 2. Plan, in releases

### v1.1 "Feels great" (fix the gaps people notice in minutes)
1. **Wi-Fi low-latency lock + max refresh rate** while playing.
2. **Latency HUD**: ping, jitter, loss %, optional overlay, with a "weak Wi-Fi" hint.
3. **Verify on real hardware**: gyro direction, QR scan, deep link, typing, a real game via Tester -> Windows.
4. **Single-instance guard** and default network adapter = the one with the default route.
5. **Back-button safety** during play (press twice).
6. **Release build** (R8, signed, about 5-6 MB) and version/changelog.

### v1.2 "Polish and trust"
8. **Tray icon**: close-to-tray, quick Release all, status colour, start with Windows.
9. **Installer + code signing** (removes SmartScreen warning); optional bundled ViGEmBus install step.
10. **Firewall helper button** and ViGEmBus missing -> one-click install link.
11. **mDNS discovery** so Quick connect works where broadcast is blocked.
12. **Keystore-wrapped phone key**, DPAPI for server key.
13. **Accessibility + strings.xml** (TalkBack labels, translation-ready), Hindi first.

### v1.3 "Smarter than the others"
14. **Last-used layout remembered per PC.**
15. **Editor depth**: stick dead zone and response curve, trigger analog mode, touchpad sensitivity, pages.
16. **Button-feel options**: haptic tap strength, press sound, show-touches debug.
17. **Auto-calibration wizard** for sticks and gyro.
18. **Layout gallery**: curated presets (racing wheel using tilt, FPS, fighting, emulator, media remote) shipped in the app.

### v2.0 "Reach"
19. **Racing wheel mode**: tilt-to-steer, pedals as triggers.
20. **Second device as extra controls** (a tablet as a macro deck, the phone as the pad).
21. **PS4/DualShock output** (touchpad, gyro to games that read it), selectable per phone.
22. **Plugin-style PC actions**: media keys, volume, launch app, lock PC, as macro targets.

## 3. What to skip
- Game vibration to the phone (decided not needed; server and phone code for it already exist, only the wiring is missing, so it is a small add later).
- Automatic per-game layout switching.
- PC screen preview and play outside the home network.
- Full video streaming (Steam Link/Moonlight do it better).
- Accounts, cloud sync, analytics: they would undermine the privacy edge.
- iOS: large cost; revisit only after v1.2.

## 4. Success checks per release
- v1.1: input-to-game latency measured (target under 20 ms on 5 GHz), zero stuck keys in the loss test.
- v1.2: a stranger can install, pair and play in under 3 minutes without help.
- v1.3: a new player can pick a ready-made layout and edit it without reading help.
