<p align="center"><img src="branding/icon-256.png" width="128" alt="Ctrlio icon"></p>

<h1 align="center">Ctrlio</h1>
<p align="center"><b>Turn your Android phone into a wireless gamepad, steering wheel, keyboard, mouse and slide remote for your Windows PC.</b></p>

## Download

| | File | Size | |
|---|---|---|---|
| **Phone (Android 7+)** | `ctrlio.apk` | 13 MB | [**Download**](https://github.com/SURAJ16S/ctrlio/raw/main/Ctrlio-Release/ctrlio.apk) |
| **PC app (Windows 10/11)** | `ctrlio-gui.exe` | 6 MB | [**Download**](https://github.com/SURAJ16S/ctrlio/raw/main/Ctrlio-Release/ctrlio-gui.exe) |
| PC, no window (optional) | `ctrlio-server.exe` | 0.7 MB | [Download](https://github.com/SURAJ16S/ctrlio/raw/main/Ctrlio-Release/ctrlio-server.exe) |

That is all you need: install the APK on the phone, run the PC app, then follow the [quick start](#1-quick-start). Gamepad modes also need the free ViGEmBus driver on the PC. The files are not code-signed, so Windows and Android will show a warning the first time.

Ctrlio has two parts:

| Part | What it is | Where |
|---|---|---|
| **Ctrlio for Android** | The controller you hold. Touch layouts, tilt steering, gyro aiming, typing. | `android/` |
| **Ctrlio for Windows** | A small app on your PC that receives the inputs and turns them into a virtual Xbox 360 controller, keyboard and mouse. | `server/` (ready-made files are in `Ctrlio-Release/`) |

They talk over your own Wi-Fi, or over a **USB cable** with USB tethering, using an encrypted UDP protocol (GLP v1, see [PROTOCOL.md](PROTOCOL.md)). There are **no accounts, no ads, no analytics and nothing goes to the internet.**

> Ctrlio was previously called Padwave during development.

---

## Contents

1. [Quick start](#1-quick-start)
2. [Requirements](#2-requirements)
3. [The Windows app](#3-the-windows-app)
4. [The Android app](#4-the-android-app)
5. [Built-in controllers (every button)](#5-built-in-controllers-every-button)
6. [Layout editor](#6-layout-editor)
7. [Sharing layouts](#7-sharing-layouts)
8. [Special features in detail](#8-special-features-in-detail)
9. [Security and privacy](#9-security-and-privacy)
10. [Troubleshooting](#10-troubleshooting)
11. [Building from source](#11-building-from-source)
12. [Project layout and documents](#12-project-layout-and-documents)
13. [Limits and honest status](#13-limits-and-honest-status)

---

## 1. Quick start

1. **Install the gamepad driver (once, only for gamepad modes).** Install the free *ViGEmBus* driver on the PC. Without it, keyboard, mouse, slides and typing still work; gamepad layouts show a yellow warning.
2. **Start the PC app.** Double-click `ctrlio-gui.exe`. Windows may show "Windows protected your PC" because the file is not code-signed: choose *More info → Run anyway*. Allow the network prompt from Windows Firewall.
3. **Install the phone app.** Install `ctrlio.apk` on your phone (allow installing from your file manager or browser if asked).
4. **Pair.** On the PC open **Pair a phone → Start pairing**. On the phone tap **Find my PC** (or **Pair by QR** and scan the code). A 6-digit code and QR appear for 2 minutes.
5. **Play.** Pick a controller tile (Xbox, Racing, Mouse, Keyboard, Slides) and tap the big round connect button. Next time the phone reconnects by itself, no code needed.

Phone and PC must be on the **same Wi-Fi** (5 GHz gives the lowest delay), or connected by a **USB cable with USB tethering** on (see [wired connection](#8-special-features-in-detail)).

---

## 2. Requirements

| | Minimum |
|---|---|
| PC | Windows 10 or 11 (64-bit). ViGEmBus driver for gamepad output. |
| Phone | Android 7.0 or newer. A gyroscope is needed only for gyro aiming; an accelerometer (all phones) for the steering wheel. |
| Network | Same local network. UDP port 47615 (changeable). |
| Size | PC app about 6 MB, phone app about 13 MB (debug build). Idle PC server uses about 7 MB of memory and almost no CPU. |

---

## 3. The Windows app

Open `ctrlio-gui.exe`. The top bar shows the server state (**Running • UDP 47615**), **Start / Stop server**, the red **Release all inputs** panic button and its shortcut. The left menu has five pages; on a narrow window it shrinks to icons.

### Devices
Every connected phone gets a card: name, status (**Active**, **Weak connection**, **Inputs released**, **Panic: ignoring input**), pad slot, IP address, time since the last packet and packet loss. Each card shows a **live drawing of the gamepad** that lights up with what that phone is pressing, plus stick/trigger numbers and any keys or mouse buttons held. **Disconnect** removes a phone. Each card also has a **Sound** checkbox (may this phone play the PC's audio) and shows **🔊 playing PC sound** while it does. At the top, **Sound** has three choices, applied at once and remembered: **PC only** (no phone gets sound), **PC + phones** (the PC keeps playing and phones that ask also play it) and **Phones only** (while a phone is playing the PC's sound, the PC itself is silenced).

### Tester
A full **gamepad tester**, like the online ones but built in:
- A drawn Xbox pad lights up live (buttons, both triggers, both sticks with trails).
- A checklist ticks off all **19 inputs** once each has been seen; a progress bar and an "All inputs OK" message at the end.
- Press counts per button, stick reach (push left, right, up, down), trigger maximums, a press log with hold times, and the update rate.
- **Source**: *From a phone* (what the PC received) or *From Windows* (XInput slots 1-4: exactly what a game sees, also works for any physical pad). Guide cannot be read through XInput.
- **Reset test** clears the counters.

### Pair a phone
**Start pairing** opens a 2-minute window with a QR code and a 6-digit code. Pick the right network adapter in **Server address** if you have several (VPN, VMware and so on). A fingerprint is shown so you can check it against the phone when typing the code by hand. A collapsible help block explains the one-time **Windows Firewall** command.

### Trusted
Every paired phone, with its key fingerprint.
- **Revoke** (click twice to confirm) disconnects it at once and forgets it.
- **Allow typing text on this PC** is a per-phone switch, **off by default** (see typing, section 8).
- **Allow PC sound** is a per-phone switch, **on by default** (see PC sound, section 8).

### Settings
| Setting | Meaning |
|---|---|
| Server name | The name phones see. |
| UDP port | Default 47615. Restart the server after changing. |
| Max phones | 1 to 16. Windows only has 4 gamepad slots; phones 5 and up work as keyboard and mouse. |
| Watchdog | If a phone sends nothing for this long (default 400 ms) its keys and buttons are released, so nothing can stay stuck. |
| Disconnect after | Drop a silent phone after this time (default 5 s). |
| Panic shortcut | System-wide hotkey (default Ctrl+Alt+F12). If another program owns it, Ctrlio tries the next choices and retries every 3 seconds. |
| Start server when the app opens | On by default. |
| Start Ctrlio with Windows | Launches minimized at sign-in. |
Press **Apply** to save; **Revert** undoes unsaved edits.

### Panic button and safety
- **Release all inputs** (button or hotkey) lifts every key, mouse button and gamepad button from every phone and ignores input until each phone lets go.
- Packet loss, a dead Wi-Fi, a closed app or a locked phone can never leave a key stuck: the watchdog releases everything.

### Slide highlight circle
When a phone presses its **Highlight** button, a translucent yellow circle (120 px) follows your mouse pointer on top of any app, to point at things in a presentation. It is click-through and never takes focus. Press again to hide; the panic button also hides it.

### Command-line server (optional)
`ctrlio-server.exe` is the same engine without a window, with a coloured console view:
```
ctrlio-server [--port N] [--name NAME] [--data DIR] [--pair] [--dry-run] [--replace]
```
`--pair` opens a pairing window at start; `--dry-run` prints inputs (with a millisecond timestamp) instead of sending them, safe for testing. If another Ctrlio already uses the port it says so and exits; `--replace` closes that one and takes over. The window app does the same with a banner and a **Close it and start here** button.

Pairings and settings live in `%APPDATA%\Ctrlio`. A folder `%APPDATA%\GamepadLink` from an earlier version is kept in use, so existing pairings keep working.

---

## 4. The Android app

### Home
- **Title and status line** ("NEO is paired. Tap the round button to connect.").
- **Controllers**: tiles for the built-in layouts and your own: **Mouse, Xbox, Keyboard, Slides, Racing** and any layout you made (for example a copy named "PES").
- **Bottom dock**: *Controllers*, the big round **connect button** in the middle, and *Menu*. The connect button searches for your PC and opens the last controller. It is the same round button inside the game screen.
- **Edit layouts** card.
- **Wired** card: shows **USB cable connected** when USB tethering is on, or **USB tethering is off** with an **Open** button that jumps to the phone's tethering settings.

### Playing
- Landscape, full screen, screen kept awake, vibration ticks on press (switchable).
- Top icons: **keyboard** (Type on PC, on non-gamepad layouts), **gear** (in-game menu), and the **connect icon** with the live round-trip time (green = linked, amber = connecting, red = offline). **Tapping the connect icon while linked disconnects; tap again to reconnect.**
- **Player badge** at the bottom: "Player 1" plus a ring with one segment per phone slot, lit in each player's colour, so you can see who is playing (8 player colours). Phones 5+ show "keys only".
- **In-game menu** (gear): **PC sound on this phone** (switch, volume, and the measured delay), switch controller, Resume, **Type on PC**, **Edit this layout**, **Disconnect**.
- **Low-latency mode**: while a controller is open the app holds a Wi-Fi low-latency lock and asks for the screen's highest refresh rate. It is released the moment you leave.

### Menu
| Section | What it has |
|---|---|
| Connection | **Find my PC**, **Pair by QR**, **By address** |
| Paired computers | List with **Forget** |
| Controls | **Edit layouts**, **Vibration** switch |
| Mouse | **Pointer speed** slider |
| Speed | **Low-latency mode** switch |
| Tilt aiming | Sensitivity, invert left-right, invert up-down, **Calibrate** |
| Appearance | **Minimal** (dark, blue accent) or **Classic** (warm grey) |
| This phone | Name shown on the PC (default "My phone"; the app never reads your phone model) |
| Tips | Short how-tos |
| Support | **Buy me a chai** (₹10, ₹35, ₹100, paid with any UPI app, no service in between) and **Made by**: GitHub, LinkedIn and **Report an issue** (opens your e-mail app with an empty template, nothing attached) |
| About | Version and privacy statement |

---

## 5. Built-in controllers (every button)

All built-in layouts are read-only; **Edit this layout** saves your own copy.

### Xbox and Xbox 2 (gamepad)
Two arrangements of a twin-stick pad, switchable with the two small circles at the top.

| Control | Sends |
|---|---|
| Left stick (fixed) | Left stick X/Y (press = L3 in *Xbox*) |
| Right stick | Right stick X/Y (press = R3) |
| D-pad (8 directions) | D-pad up/down/left/right |
| A, B, X, Y | A, B, X, Y |
| LB / RB | Left / right bumper |
| LT / RT | Left / right trigger |
| ← and ▶ | Back and Start |
| Round arrow (⟳) | Toggles **gyro aiming** onto the right stick |
Face buttons, centre buttons and shoulders are grouped so they move together in the editor.

### Racing (gamepad + keys)
Tilt the phone like a steering wheel.

| Control | Sends |
|---|---|
| Steering arc | Tilt of the phone (±90° = full lock) to the **left stick X**, with the angle shown in degrees |
| SPEED pedal | Right trigger, analog (finger height = how hard) |
| BRAKE pedal | Left trigger, analog |
| H-BRAKE pedal | Space key |
| CLUTCH pedal | Left Shift key |
| GEAR ▼ / GEAR ▲ | LB / RB |
| D-pad (4 round buttons) | D-pad |
| X, Y, A, B | X, Y, A, B |
| **REWIND** | Y (rewind in Forza Horizon) |
| LIGHTS / HORN | L key / H key |
| CAM | Right-stick click |
| BACK / START | Back / Start |
Each pedal fills from the bottom with a level line and a 0-100 read-out; the whole screen glows softly while a pedal is pressed. Keys are on top of the gamepad (mode "both"); change them by copying the layout.

### Mouse
A touchpad (move, **tap to click**, speeds up when you flick), a **scroll strip**, and **Left / Mid / Right** buttons.

### Keyboard
A full keyboard (Esc, F1-F12, number row, QWERTY rows, Tab, Caps, Shift, Ctrl, Win, Alt, Space, Enter, brackets and punctuation, arrows) **and** a touchpad, scroll strip and three mouse buttons **on one screen**, all live at once, so you can type with one finger and move the mouse with another. Ctrl, Shift, Alt and Win are *sticky*: tap, then the next key (Ctrl, A), or hold with one finger and tap with another. Modifiers always go down first and up last so shortcuts work.

### Slides
Made for presenting from Google Slides in a browser (Prev, Next, Esc, Home also work in PowerPoint).

| Control | Sends |
|---|---|
| Start | Ctrl+F5 (present from the beginning) |
| From here | Ctrl+Shift+F5 (present from the current slide) |
| Black / White | B / W |
| End | Esc |
| First | Home |
| **Laser** | L (Google Slides laser pointer) |
| **Highlight** | Toggles the yellow circle around the PC pointer (section 3) |
| Prev / Next | Left / Right arrow |
| Pointer pad + Click | Mouse movement and left click |
Every small key is a clean 50 ms "tap", so a light touch is never missed.

---

## 6. Layout editor

Open it from **Menu → Edit layouts**, or **Edit this layout** in the game. Three panels so nothing floats over your controls: tools on the left, a phone-shaped screen in the middle (same shape as the play screen), and the inspector on the right.

- **Add**: Button, Combo (several keys at once), Key, Stick, D-pad, Trigger, Touchpad, Scroll, Gyro toggle, Sequence (macro). Up to 128 controls per layout.
- **Move and resize**: drag a control; drag the dot at its corner to resize. A red outline and a warning show overlaps.
- **Groups**: select several controls and **Group these together**; they always move together (like the A B X Y cluster). **Ungroup** any time.
- **Duplicate, Lock, Unlock all, Delete**, **Undo / Redo** for everything.
- **Colour** per control or for a whole selection, label text, opacity.
- **What a control presses**: gamepad buttons and axes, any keyboard key, modifier combos, mouse buttons. Behaviours: **Hold**, **Quick tap**, **On/off** (toggle), **Repeat** (turbo, 1-30 presses per second), **Sticky key** (for Ctrl/Shift/Alt).
- **Sequence (macro) editor**: a list of steps, **Press**, **Hold**, **Wait**; up to 32 steps and 4.8 seconds in total. One tap runs it, at a fixed timeline, never looped.
- **Save** keeps your layout; leaving with unsaved changes asks first.

---

## 7. Sharing layouts

In **Edit layouts**, choose a layout and **Share**:
- A **QR code** another phone can scan (**Import → Scan a QR code**), or
- A **link** (`ctrlio://layout/…`) you send through any chat; tapping it opens Ctrlio with a preview and **Import**.

The link contains the whole layout, compressed, so nothing is uploaded anywhere. Imports are checked strictly (size, unknown controls, impossible values) and saved as a **new copy** with a fresh id, so they can never overwrite one of yours. The file format is documented in [LAYOUT_SCHEMA.md](LAYOUT_SCHEMA.md).

---

## 8. Special features in detail

- **Gyro aiming**: the round arrow button on gamepad layouts switches phone tilt onto the right stick. Tune in **Menu → Tilt aiming** (sensitivity 0.3-3×, invert left-right / up-down, **Calibrate** with the phone flat and still to remove drift).
- **Steering wheel**: the Racing layout reads the accelerometer, smooths it, applies a small dead zone and sends the angle as left-stick X. Works in landscape either way up.
- **Type on PC**: the keyboard icon opens a box to **type, speak (voice typing) or paste the phone's clipboard** and send it to whichever PC window has focus (long text is cut into small pieces and re-sent until acknowledged). You must switch on **Trusted → Allow typing text on this PC** for that phone first.
- **Multiple players**: up to 4 phones get their own virtual Xbox pad (Player 1-4); a fifth and beyond (up to the server's Max phones, 16) get keyboard and mouse. The badge shows who is who.
- **Low latency**: see section 4; the app holds the Wi-Fi lock and a high refresh rate only while a controller is open.
- **Reconnect by itself**: paired phones reconnect with no code, and the phone remembers the last controller.
- **Auto-discovery**: **Find my PC** broadcasts on your network and also tries addresses directly.
- **Wired connection (USB tethering)**: plug the phone into the PC with a data cable and turn on **USB tethering** on the phone (the **Wired** card has a shortcut). Windows adds the network adapter by itself and nothing needs installing. The round connect button tries the cable first, and the status line says "· USB". The same pairing works over Wi-Fi and the cable. Round-trip time is about 1 ms. Note that with tethering on, Windows may also send its internet traffic through the phone's mobile data.
- **PC sound on the phone**: in the in-game menu switch on **PC sound on this phone** to hear what the PC is playing through the phone's speaker or headphones. The PC keeps playing as usual. The PC captures its output with Windows' own loopback (no driver), sends it **uncompressed** (48 kHz stereo, 16-bit, so no quality loss, about 1.5 Mbit/s per phone, in 5 ms pieces, encrypted like everything else), and the phone plays it through a buffer that adapts to the link: it starts at about 30 ms, grows (up to 120 ms) whenever it runs dry so a late packet is not heard as a gap, and shrinks again (down to 15 ms) after a quiet stretch. It never piles up: if the Wi-Fi stalls, old audio is dropped. The in-game menu shows the current delay and the number of dropouts. The PC owner controls it in the PC app: the **Sound** choice (PC only, PC + phones, Phones only) and each phone's **Sound** checkbox. **Phones only** mutes the PC's output while a phone listens and puts it back exactly as it was when none does or Ctrlio closes; if Ctrlio is ever killed while muting, the next start restores it. Bluetooth headphones add 100-200 ms that Ctrlio cannot remove; wired or USB-C headphones or the phone speaker are the fast way.

---

## 9. Security and privacy

- **Pairing**: a one-time 6-digit code (valid 2 minutes, burned after 5 wrong tries) plus the PC's public key in the QR code. Typing the code instead of scanning shows a fingerprint to compare.
- **Encryption**: X25519 key exchange, HKDF key derivation, **ChaCha20-Poly1305** on every packet, with a replay window and a per-address rate limit. A phone that is not paired cannot send inputs.
- **Typing is off by default** and is a per-phone switch on the PC. **PC sound** is sent only to phones that ask for it and are allowed by the PC, over the same encrypted channel.
- **No data collection**: no accounts, ads, analytics, advertising ID, location, contacts, storage or microphone permission (voice typing uses Android's own recogniser). The app does not read your phone model; the default name is "My phone".
- **Permissions used**: network, Wi-Fi state (to find the PC), vibrate, wake lock (for the Wi-Fi low-latency lock), and camera only inside the QR scanner.
- **Stored on the phone**: your pairing keys and layouts. **Stored on the PC**: its key, the trusted list and settings, in `%APPDATA%\Ctrlio`. These are plain files, fine for a home PC; do not share that folder.
- **Imported layouts are data, never code.**

---

## 10. Troubleshooting

| Problem | What to do |
|---|---|
| Phone cannot find the PC | Same Wi-Fi? Some routers isolate "guest" devices or block broadcasts: use **By address** or **Pair by QR**. Allow Ctrlio through the Windows Firewall (the Pair page has a one-line command). |
| Wrong address in the QR | On **Pair a phone** choose the right adapter in *Server address* (VPN and virtual adapters can be picked by mistake). |
| "Could not listen on UDP port" | Another program uses the port. Ctrlio now names it. If it is another Ctrlio, the app offers **Close it and start here** (or use `--replace` on the console server). Otherwise close that program or change the port in Settings. |
| No sound on the phone | Switch on **PC sound on this phone** in the in-game menu, and check on the PC that **Sound** is not set to **PC only** and that phone's **Sound** box is ticked. Something must be playing on the PC's default output. |
| PC went silent | You chose **Phones only** and a phone is playing the sound. Choose **PC + phones** in the PC app. If Ctrlio was force-closed, starting it again restores the PC's sound. |
| Sound is delayed or crackles | Check the dropout count in the in-game menu: if it keeps rising, use 5 GHz Wi-Fi or USB tethering. Bluetooth headphones add 100-200 ms; use wired headphones or the phone speaker. |
| No USB link | Use a data cable (not charge-only), turn on **USB tethering** on the phone, and wait a few seconds for Windows to add the adapter. |
| Yellow "ViGEmBus not available" | Install the ViGEmBus driver and restart Ctrlio; keyboard and mouse work meanwhile. |
| "Hotkey unavailable" | Another program owns Ctrl+Alt+F12. Ctrlio tries other combinations by itself; you can pick one in Settings. The red button always works. |
| Keys not reaching a game | Run the game normally; if it runs as administrator, run Ctrlio as administrator too. |
| Controls feel delayed | Use 5 GHz Wi-Fi, keep **Low-latency mode** on, and check the ms readout (green is good). |
| Typing does nothing | Turn on **Allow typing text on this PC** for that phone in **Trusted**. |
| A pad button shows in the Tester but not in the game | Check the Tester's **From Windows** view: if it lights there, the game's own binding is the problem. |
| Slides: Black / White / End do nothing | They only work while a slideshow is running (press Start first). |

---

## 11. Building from source

**PC (Rust, Windows):**
```powershell
cd server
cargo test --release
cargo build --release          # ctrlio-gui.exe and ctrlio-server.exe in target\release
```
The build embeds the icon with `winresource`; the window icon is `server\assets\icon128.rgba`.

**Phone (Android, Kotlin, Jetpack Compose):** JDK 17+ and the Android SDK, then
```powershell
cd android
gradle testDebugUnitTest assembleDebug     # needs Gradle 8.10+ (no wrapper included); APK in app\build\outputs\apk\debug
```
Min SDK 24 (Android 7.0), target SDK 35.

**Icon:** `branding\` holds the artwork (PNG sizes and `icon.ico`); the Android adaptive icon is vector drawables in `android\app\src\main\res\drawable`.

Hidden developer switches on the PC app: `--tab devices|tester|pair|trusted|settings`, `--demo` (fake pad for the tester), `--shot file.ppm` (save one frame and quit), `--size 900x600`. `GLP_DATA_DIR` points the app at a separate data folder for testing.

---

## 12. Project layout and documents

```
Gamepad/
├─ README.md            this file
├─ PROTOCOL.md          the GLP v1 wire protocol (packets, crypto, safety rules)
├─ LAYOUT_SCHEMA.md     the layout JSON format, including wheel, pedals, outline buttons
├─ branding/            icon artwork
├─ Ctrlio-Release/      ready-to-use ctrlio.apk, ctrlio-gui.exe, ctrlio-server.exe
├─ server/              Rust: protocol, crypto, input output, egui app, tests
│   ├─ src/             server.rs (core), win.rs (SendInput, ViGEm, highlight), audio.rs (PC audio capture and the PC mute for "Phones only"), procs.rs (who holds the port), gui/ (app + tester)
│   └─ tests/           simulation tests (packet loss, replay, panic, 4 players, highlight) and a UDP end-to-end test
└─ android/             Kotlin app
    └─ app/src/main/java/com/gamepadlink/
        ├─ engine/      touch to inputs (pure Kotlin, unit-tested), tilt, gyro
        ├─ layout/      layout model, presets, sharing, macros
        ├─ net/         connection, discovery (Wi-Fi and USB), audio player, Wi-Fi low-latency
        ├─ protocol/    crypto and wire format
        └─ ui/          screens, painter for every control, editor, menu
```
(The internal Android package keeps the old working name `gamepadlink` so existing installs survive; an older PC data folder `GamepadLink` is still used if it exists.)

---

## 13. Limits and honest status

**Limits**
- Windows exposes only **4 gamepads**; phones 5-16 are keyboard and mouse.
- A layout has at most 128 controls; a macro 32 steps / 4.8 seconds; a text send 4000 characters.
- Windows only for the PC app. Android only for the phone app.
- Game **vibration is not sent to the phone** (the server can, but it is not wired up; the phone's own tap feedback works).
- The app is not code-signed, so Windows SmartScreen warns on first run.
- **PC sound** is uncompressed only (no Opus fallback yet). The delay is shown in the app but has not been measured against real games.

**Verified** by automated tests: the protocol and encryption, pairing, replay and loss handling (including 30 % packet loss), the stuck-key protection, the touch engine, layout parsing and sharing (including hostile links), macros, gyro and tilt maths, the racing and slides layouts, and the highlight toggle. The PC screens were checked on screenshots and the phone screens on a real phone.

**Verified on a real phone and PC:** the cable (USB tethering) connection and quick connect.

**Not yet verified on real hardware or in real games:** PC sound quality and delay over a long session, steering direction in an actual racing game, gyro aiming feel, scanning the QR with the camera, tapping a `ctrlio://` link, and running real games through the ViGEm driver.

---

## Credits

Made by **Suraj Bagul** ([GitHub: SURAJ16S](https://github.com/SURAJ16S)). Built with Rust, egui, ViGEm (vigem-client), Kotlin, Jetpack Compose, Bouncy Castle and ZXing. This is an independent project and is not affiliated with any other controller app or with Microsoft, Xbox or Google. "Xbox" is used only to describe the standard controller layout.

Released under the [MIT Licence](LICENSE).
