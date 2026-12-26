# Gamepad Link Protocol (GLP) v1 – Draft

Our own protocol between the Android client and the Windows server. It is not compatible with the original Touch app. It fixes the stuck-button problem by design: input travels as idempotent state snapshots, the server runs a watchdog, and all traffic is authenticated and encrypted.

Status: draft for review. Values marked *(tunable)* are defaults to be settled by testing.

## 1. Design goals
1. A lost, duplicated or reordered packet can never leave an input stuck.
2. Low latency: target under 10 ms added by the protocol on a good LAN.
3. Only a paired device can inject input. Eavesdropping and replay are not possible.
4. Servers never reply with uninitialised memory, and never trust any length field.
5. Layouts live on the client only. The server sees abstract inputs.

## 2. Transport
- UDP, default server port **47615** *(tunable)*. Discovery uses UDP broadcast and multicast on the same port, and the client can also connect by typing an IP or scanning a QR code.
- One datagram holds one message. Maximum datagram size is **512 bytes** to avoid fragmentation.
- All integers are **little-endian**.
- The client and server both run on a single socket each. No TCP.

## 3. Packet layout
Every packet after discovery has this outer frame:

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 2 | magic | `0x474C` ("GL") |
| 2 | 1 | version | `1` |
| 3 | 1 | type | see section 5 |
| 4 | 4 | session_id | random, chosen by server in `ACCEPT`. 0 before a session exists |
| 8 | 8 | seq | per-direction packet counter, starts at 1, never reused in a session |
| 16 | n | payload | encrypted (section 4) except for `DISCOVER`, `ANNOUNCE`, `HELLO` |
| 16+n | 16 | tag | Poly1305 authentication tag |

Header bytes 0–15 are authenticated as associated data. A packet that fails the checks in section 4 is dropped silently, with no reply.

## 4. Security
- **Pairing (once per device).** The server shows a 6-digit code and a QR containing `{server_pubkey, code, ip, port}`. The client sends `HELLO` containing its X25519 public key and a proof computed from the code. The server checks the proof, which limits the attempts to 5 per code, then stores the client key as trusted.
- **Session key.** Each session derives keys with X25519 followed by HKDF-SHA256 over both ephemeral keys and a fresh nonce from each side. This gives one key per direction.
- **Packet encryption.** ChaCha20-Poly1305. Nonce = 4 zero bytes + `seq`. Direction keys are separate so the same `seq` can be used by both sides.
- **Replay protection.** The receiver keeps a 64-packet sliding window over `seq`. Packets below the window, or already seen, are dropped.
- **Rate limiting.** Unauthenticated packets (`DISCOVER`, `HELLO`) are limited per source address: max 5 per second *(tunable)*. `ANNOUNCE` is never larger than `DISCOVER`, so the server cannot be used for amplification.
- **Trusted devices** are listed in the server GUI and can be revoked.

## 5. Message types

| Type | Name | Direction | Encrypted | Purpose |
|---|---|---|---|---|
| 0x01 | DISCOVER | C→S | no | Find servers. Payload: 16 random bytes |
| 0x02 | ANNOUNCE | S→C | no | Name, port, `paired_required` flag, server_pubkey fingerprint |
| 0x03 | HELLO | C→S | partly | Start pairing or resume: client pubkey, nonce, proof, device name |
| 0x04 | ACCEPT | S→C | yes | session_id, server nonce, assigned pad slot, flags |
| 0x05 | REJECT | S→C | no | Reason code (bad code, full, revoked, version) |
| 0x10 | STATE | C→S | yes | Full input snapshot (section 6). Main message |
| 0x11 | STATE_ACK | S→C | yes | Highest `state_seq` applied, used for RTT and loss stats |
| 0x20 | PING | both | yes | Timestamp, for RTT and keepalive |
| 0x21 | PONG | both | yes | Echo of PING timestamp |
| 0x30 | RUMBLE | S→C | yes | Vibration from the game: large and small motor, duration |
| 0x31 | TEXT | C→S | yes | UTF-8 text to type or paste (reliable, section 8) |
| 0x40 | BYE | both | yes | Clean disconnect. The server releases all inputs |

Unknown types are ignored.

## 6. STATE message (the core)
The client sends a **complete** snapshot of everything it is currently holding. Because it is the whole state, any later packet fixes any earlier loss.

Payload:

| Field | Size | Meaning |
|---|---|---|
| state_seq | 4 | Increments by 1 per snapshot; older ones are ignored (`seq <= last` is dropped) |
| client_ms | 4 | Client monotonic millisecond clock, for latency stats |
| mode | 1 | 0 = gamepad, 1 = keyboard/mouse, 2 = both |
| pad_buttons | 4 | Bitmask, section 6.1 |
| lt, rt | 1 + 1 | Analogue triggers 0–255 |
| lx, ly, rx, ry | 2 × 4 | Sticks, signed 16-bit, −32768 to 32767, up is positive |
| keys_count | 1 | Number of held keys, max 24 |
| keys[] | 2 each | Held keyboard keys: USB HID usage code (page 0x07) |
| mouse_buttons | 1 | Bit0 left, bit1 right, bit2 middle, bit3 X1, bit4 X2 |
| mouse_dx, mouse_dy | 2 + 2 | Relative movement accumulated since the last STATE (signed 16-bit) |
| wheel_v, wheel_h | 1 + 1 | Scroll ticks since last STATE (signed 8-bit) |

Rules:
- **Edge events** are sent immediately on any press or release. In addition the client sends a snapshot every **20 ms** *(tunable)* while anything is held, and every **250 ms** when idle, which doubles as keepalive.
- Each important change (a press or release) is sent **3 times**, 2 ms apart *(tunable)*, to survive single-packet loss. Duplicates are harmless because `state_seq` is the same and the state is idempotent.
- Relative values (`mouse_dx/dy`, wheel) are **deltas that are consumed**: the server applies a delta only for a `state_seq` it has not applied before. This prevents duplicates from moving the mouse twice.
- The server applies the snapshot as a diff against the last applied state: new keys go down, missing keys go up. It does not track events, only state.

### 6.1 pad_buttons bits (Xbox 360 layout)
0 DPad Up, 1 DPad Down, 2 DPad Left, 3 DPad Right, 4 Start, 5 Back, 6 Left stick click, 7 Right stick click, 8 LB, 9 RB, 10 Guide, 11 reserved, 12 A, 13 B, 14 X, 15 Y. Bits 16–31 reserved, must be 0.

## 7. Server safety rules (the fix for stuck buttons)
1. **Watchdog.** If no valid packet arrives from a session for **400 ms** *(tunable)*, the server immediately releases every key, mouse button, pad button and axis for that session. The session itself stays open until the 5-second dead timeout.
2. **Dead timeout.** After **5 s** *(tunable)* without any valid packet the session is closed and all its inputs released. The pad slot is freed.
3. **On `BYE`, session close, revoke or server stop:** release everything.
4. **Per-device ownership.** Each session owns its own virtual pad and its own set of held keys. A key held by two devices is released only when both release it.
5. **Panic button** in the server GUI and a configurable global hotkey: release all inputs from all sessions.
6. **Sanity limits.** At most 24 keys, sticks are clamped, mouse delta is clamped to ±2000 per snapshot, unknown HID codes are ignored.

## 8. Reliability for non-state messages
`TEXT`, `RUMBLE` settings and `BYE` need delivery. The sender includes a 16-bit `msg_id` and retries every 100 ms up to 5 times until the receiver sends back a small ack carried in `STATE_ACK` (for TEXT) or `PONG` extra field. Receivers dedupe by `msg_id`. Text is limited to 400 bytes per message and typed only while the session is active. Clipboard paste is off by default and must be enabled per device in the server GUI.

## 9. Client behaviour requirements
- Track each finger separately. A finger leaving a control, `ACTION_CANCEL`, `ACTION_POINTER_UP`, the activity pausing, losing focus, or rotation all release the controls it was holding.
- On app pause or screen off, send one last empty `STATE` three times, then `BYE`.
- Reconnect automatically with the stored session if the server answers a `PING` again within 5 s, otherwise do a new `HELLO`.
- Show RTT, loss % and a "connection weak" warning, using `STATE_ACK` and `PONG`.

## 10. Versioning and errors
- A server that sees `version` greater than it supports replies `REJECT` (reason `version`) with its own max version, and the client shows an update message.
- Reject reasons: 1 bad code, 2 server full, 3 revoked, 4 version, 5 rate limited.
- New fields are only added at the end of payloads. Receivers ignore extra trailing bytes, so minor additions don't break v1.

## 11. Test plan (must pass before release)
| Test | Pass condition |
|---|---|
| 30% random packet loss, hold A for 10 s then release | A is released within 100 ms of the real release; never stuck |
| Drop all packets for 1 s while holding A | Watchdog releases A at about 400 ms |
| Kill the phone's Wi-Fi while holding keys | All released within 400 ms |
| Reorder and duplicate packets | Final state equals last `state_seq`; mouse moved exactly once per delta |
| Replay a captured packet | Dropped by the replay window |
| Fuzz the server with random and truncated datagrams | No crash, no reply containing uninitialised data |
| 6 devices at 50 snapshots/s | Server CPU stays low; no cross-talk between pads |

## 12. Open questions
1. Is X25519 + ChaCha20-Poly1305 acceptable on all target Android versions (minSdk 21 needs a bundled library, such as libsodium or Bouncy Castle)?
2. Do we want a second transport (USB, via adb reverse or tethering) with the same message format?
3. Final port number and the QR payload format.
4. Do we expose gyro and extra analogue inputs in v1 or v2? Reserved bits and the "append fields at the end" rule leave room for v2.

## 13. As built (server core v0.1) – deviations and exact formats
The server core in `server/` is the reference implementation; where it differs from the text above, this section wins.

- **DISCOVER** payload must be at least **80 bytes** (client pads). ANNOUNCE is then never larger, so there is no amplification (tested). Unauthenticated DISCOVER/HELLO are limited to 5 per second per source IP.
- **ANNOUNCE** payload: `server_pubkey[32] | flags u8 (bit0 = pairing open) | port u16 | name_len u8 | name`. It carries the **full** public key, not a fingerprint. For manual (non-QR) pairing the user must compare the key fingerprint on both screens, because only the QR is tamper-proof.
- **HELLO** payload: `client_static_pub[32] | client_eph_pub[32] | nonce[16] | flags u8 (bit0 = pairing) | proof[32] | name_len u8 | name(≤32)`.
  - `ss1 = DH(eph_c, static_s)`, `ss2 = DH(static_c, static_s)`.
  - `proof = HMAC-SHA256(HKDF(ikm = ss2 [|| code], salt = nonce, "glp1 hello proof"), "glp1-hello" || client_static || client_eph || nonce || flags)`.
  - The code is only ever mixed with `ss2`, so someone sniffing the network cannot brute-force the 6 digits offline. An active guesser gets 5 tries, then the code is burned. A code is single-use and expires after 120 s.
  - A known device (flags = 0) with a bad proof gets **no reply** at all.
- **Session keys**: `HKDF-SHA256(ikm = ss1 || ss2, salt = nonce || session_id, info "glp1 session keys")` -> 64 bytes: first 32 = client→server key, last 32 = server→client key.
- **ACCEPT** payload: `slot u8 | flags u8 | watchdog_ms u16 | dead_ms u16`. `flags` bit 0 = the PC allows this phone to type text (so the app can say so instead of failing silently); `slot + 1` is the player number shown on the phone. **REJECT** payload: `reason u8 | max_version u8`.
- **STATE_ACK** payload: `highest state_seq u32 | last text msg_id u16 (0xFFFF = none)`.
- **PING** payload: `ts u32`.
- **PONG** payload: `ts u32` (echoed) `| max_players u8 | players u16`. `players` is a bit mask of occupied slots (bit n = slot n, player n+1), so every phone can draw who is playing. Older phones read only `ts` and ignore the rest; a PONG without the extra bytes means an older server, so the phone shows no roster.
- **ACCEPT** payload: `slot u8 | flags u8 (bit0 = typing allowed) | watchdog u16 | dead u16`.
- **RUMBLE** payload: `large u8 | small u8 | duration_ms u16`.
- **TEXT** payload: `msg_id u16 | utf8 (≤400 bytes)`; duplicates with the same id are not typed twice; typing is off until the device is given `allow_text` in the trusted list.
- **Sessions are not resumed**: after a drop the client does a new HELLO (cheap, trusted devices need no code). A new HELLO from the same device replaces its old session and releases that session's inputs first. Packets from a new IP/port that authenticate are accepted, so roaming Wi-Fi works.
- **Client counters**: a new HELLO resets the client's packet `seq` to 1 and its replay window (new keys).
- **STATE copies**: repeating a snapshot (the 3x edge send) means re-sealing the same `State` as a new packet with a fresh packet `seq`; the `state_seq` stays the same and the server ignores copies after the first.
- **Held-key bookkeeping**: keys and mouse buttons are reference-counted across devices. A device that disappears only releases what it was holding.
- **Windows output**: keyboard via `SendInput` with scancodes (HID→set 1 table in `win.rs`), mouse via `SendInput`, pad via ViGEmBus (`vigem-client`). Closing the console with Ctrl-C releases everything first.
- **Not yet implemented**: forwarding the game's force-feedback to RUMBLE (the packet builder exists), mDNS/multicast discovery, a GUI, and a persistent revoke UI (the store supports `revoke`).
- **Panic mute** (added with the GUI): `release_all` (the panic button / Ctrl+Alt+F12) releases everything and then *mutes* each session: STATE snapshots are acknowledged but ignored until one arrives with nothing held (no buttons, triggers at 0, sticks near centre, no keys, no mouse buttons). Without this a phone that is still holding a button would re-press it 20 ms later. The watchdog release does not mute, so a phone that reconnects while holding something resumes immediately.
- **PC audio** (added later, types `0x50`/`0x51`):
  - **AUDIO_CTL** (phone → PC) payload: `on u8 (1 = send me audio, 0 = stop) | format u8 (1 = PCM16, 48 000 Hz, 2 channels, little-endian)`. The phone repeats it every second while it wants audio; the PC stops after 4 s without a repeat, so a crashed phone never leaves a stream running.
  - **AUDIO_DATA** (PC → phone) payload: `aseq u32 | pc_ms u32 | frames u16 | pcm`. One packet carries 240 frames (5 ms, 960 bytes of PCM), sealed like every other message with a fresh packet `seq`. There is no retransmission: a lost slice is a 5 ms gap.
  - The PC sends only to phones that asked, that the owner allows (`allow_audio` in the trusted list, on by default) and while the master switch is on. Datagrams are larger than 512 bytes in this direction; the PC's 512-byte limit applies to packets it receives.
  - Capture is Windows loopback of the default output, opened only while someone listens. The phone queues the audio with an adaptive target (30 ms at start, +15 ms each time it runs dry up to 120 ms, -5 ms after 8 quiet seconds down to 15 ms), drops audio more than 40 ms above that target, and plays silence while it refills.
- **Port in use**: the server looks up which process holds its UDP port and the apps offer to close another Ctrlio (`--replace` on the console server).
