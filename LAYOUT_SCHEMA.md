# Layout JSON Schema v1 – Draft

A layout is one JSON file describing a full-screen set of on-screen controls. It lives on the phone only. The server never sees it, only the resulting inputs (see PROTOCOL.md section 6). This is what makes full customisation possible: the app has no hard-coded layouts, it renders and edits these files. The built-in presets (Xbox, GTA, RDR, mouse, presentation…) are just layout files shipped with the app.

## 1. File basics
- UTF-8 JSON, extension `.glayout.json`. Import/export is a single file. A bundle may be a `.zip` with the layout plus its custom icons.
- All positions and sizes are **fractions of the screen**, not pixels, so a layout adapts to any phone. `x`, `y` are the control's centre, `0.0`–`1.0` from the top-left. `w`, `h` are fractions of screen width and height.
- Orientation is fixed per layout (`landscape` or `portrait`).

## 2. Top-level object

```json
{
  "schema": 1,
  "id": "b7c1f2d0-6a52-4f0e-9a6c-0d3d1d2b4e11",
  "name": "My Xbox Layout",
  "author": "me",
  "orientation": "landscape",
  "mode": "gamepad",
  "background": { "color": "#000000", "opacity": 0.0 },
  "haptics": { "enabled": true, "intensity": 0.5 },
  "defaults": { "opacity": 0.8, "deadzone": 0.1 },
  "controls": [ ]
}
```

| Field | Type | Required | Notes |
|---|---|---|---|
| schema | int | yes | Must be `1`. Newer versions are refused with an "update the app" message |
| id | string (UUID) | yes | Stable identity, used for sharing and updates |
| name | string, 1–60 chars | yes | |
| author | string | no | |
| orientation | `"landscape"` or `"portrait"` | yes | |
| mode | `"gamepad"`, `"kbm"`, `"both"` | yes | Maps to the `mode` field in STATE |
| background | object | no | Colour and opacity behind the controls. The phone screen is not mirrored from the PC |
| haptics | object | no | Master switch and strength (0–1) |
| defaults | object | no | Fallbacks used when a control omits `opacity` or `deadzone` |
| controls | array | yes | At most **64** controls |

## 3. Control object (common fields)

| Field | Type | Required | Notes |
|---|---|---|---|
| id | string | yes | Unique inside the layout, `[a-z0-9_-]{1,32}` |
| type | enum | yes | `button`, `dpad`, `stick`, `trigger`, `touchpad`, `scroll`, `keyboard_toggle`, `macro`, `label`, `page_switch` |
| x, y | number 0–1 | yes | Centre position |
| w, h | number 0.02–1 | yes | Size. For `stick` and round buttons `w` is used and `h` is derived to keep it square |
| shape | `"circle"`, `"rect"`, `"rounded"` | no | Default depends on type |
| label | string ≤ 8 chars | no | Text shown on the control |
| icon | string | no | Built-in icon name (e.g. `"jump"`) or a file in the bundle (`"icons/x.png"`) |
| color | `"#RRGGBB"` | no | |
| opacity | number 0–1 | no | |
| visible | bool | no | Default `true`. Hidden controls still exist in the editor |
| layer | int | no | Draw and hit-test order, higher on top. Default `0` |
| page | string | no | Page id (section 8). Absent means the control is on every page |

Unknown fields are ignored on load and kept on save so newer layouts survive older editors.

## 4. Bindings
A binding says what a control does. Targets are always one of these strings:

| Kind | Format | Examples |
|---|---|---|
| Pad button | `pad:<name>` | `pad:a`, `pad:b`, `pad:x`, `pad:y`, `pad:lb`, `pad:rb`, `pad:start`, `pad:back`, `pad:guide`, `pad:ls`, `pad:rs`, `pad:up`, `pad:down`, `pad:left`, `pad:right` |
| Pad axis | `axis:<name>` | `axis:lx`, `axis:ly`, `axis:rx`, `axis:ry`, `axis:lt`, `axis:rt` |
| Key | `key:<name>` | `key:w`, `key:space`, `key:lshift`, `key:f5`. Names map to USB HID usage codes |
| Mouse button | `mouse:<name>` | `mouse:left`, `mouse:right`, `mouse:middle`, `mouse:x1`, `mouse:x2` |
| Mouse motion | `mouse:move`, `mouse:wheel` | used by `touchpad` and `scroll` |

A control can have several bindings that fire together (for example one button pressing `key:lshift` and `key:w`).

## 5. Control types

### 5.1 `button`
```json
{ "id": "btn_a", "type": "button", "x": 0.88, "y": 0.70, "w": 0.09, "h": 0.09,
  "shape": "circle", "label": "A", "color": "#43A047",
  "bind": ["pad:a"], "behavior": "hold" }
```
| Field | Notes |
|---|---|
| bind | Array of 1–4 targets from section 4 |
| behavior | `"hold"` (default: down while touched), `"toggle"` (tap on, tap off), `"tap"` (brief press when touched, fixed 50 ms), `"turbo"` (repeats while held) |
| turboHz | For turbo, 1–30, default 10 |
| slideRelease | If `true`, sliding the finger off the control releases it. Default `true` |

Safety: a `toggle` control is shown clearly as "on" and all toggles reset when the app pauses or the connection drops. This stops the held-input problem in the old app.

### 5.2 `dpad`
`{ "type": "dpad", "bind": { "up": "pad:up", "down": "pad:down", "left": "pad:left", "right": "pad:right" }, "diagonals": true }`
Each direction can bind to any target, so a D-pad can act as WASD.

### 5.3 `stick`
```json
{ "id": "ls", "type": "stick", "x": 0.15, "y": 0.65, "w": 0.22,
  "bind": { "x": "axis:lx", "y": "axis:ly" },
  "deadzone": 0.1, "curve": "linear", "mode": "fixed",
  "click": "pad:ls" }
```
| Field | Notes |
|---|---|
| bind.x, bind.y | Axis targets, or key targets (`"left"`, `"right"`, `"up"`, `"down"` keys instead of x/y) to make a WASD stick |
| deadzone | 0–0.5, default from `defaults` |
| curve | `"linear"`, `"quad"` (finer near centre), `"cubic"`, or `{"expo": 0.0–1.0}` |
| mode | `"fixed"` (centre stays put), `"floating"` (centre jumps to where the finger lands inside the control area), `"dynamic"` (follows the finger) |
| invertY | bool |
| click | Optional binding fired by double tap on the stick |

### 5.4 `trigger`
A slider or pressure-style control for analogue triggers: `bind: "axis:lt"`, `"mode": "digital"` (full on or off) or `"analog"` (value from vertical position).

### 5.5 `touchpad`
Relative mouse or right-stick look area:
`{ "type": "touchpad", "bind": { "move": "mouse:move" }, "sensitivity": 1.0, "tapToClick": true, "doubleTapDrag": true }`
`bind.move` may instead be `{ "x": "axis:rx", "y": "axis:ry" }` for camera look with a stick. `sensitivity` is 0.1–5.

### 5.6 `scroll`
Strip that sends `mouse:wheel`: `"orientation": "vertical"`, `"sensitivity": 1.0`, `"natural": false`.

### 5.7 `keyboard_toggle`
Opens the phone's keyboard. Typed text is sent as `TEXT`. `"sendMode": "keys"` sends real key events, `"text"` sends strings.

### 5.8 `macro`
Plays a short sequence on tap.
```json
{ "type": "macro", "steps": [
  { "down": ["key:lctrl", "key:c"] }, { "wait": 50 }, { "up": ["key:lctrl", "key:c"] }
], "maxMs": 2000 }
```
Limits: at most 32 steps, total length ≤ `maxMs` (max 5000). A macro is always finished with an automatic release of everything it pressed, even if the app is paused mid-way.

### 5.9 `label`
Decorative text or an image; no binding, never captures touches.

### 5.10 `page_switch`
`{ "type": "page_switch", "to": "page2" }` switches to another page. Pages are defined in section 8.

## 6. Layering and multi-touch
- Every finger is tracked on its own and belongs to the control where it first landed (or is released if the control is `slideRelease`).
- Hit-testing follows `layer` order, then the order in the `controls` array (later is on top).
- Each control reports its state to the shared input state, which becomes the STATE packet. Two controls bound to the same target are OR-ed.

## 7. Validation rules
A layout is rejected with a clear message if:
- `schema` is not `1`, or required fields are missing or the wrong type;
- two controls share an `id`, or there are more than 64 controls;
- a number is out of range (positions are clamped into 0–1 rather than rejected);
- a binding string is unknown, or a `mode` conflict exists (e.g. `pad:a` in a layout with `mode: "kbm"`), which is a warning rather than an error;
- a `macro` is too long.
The loader never executes anything from a layout. It is data only.

## 8. Pages (optional)
Add `pages` at the top level to give one layout several screens:
```json
"pages": [ { "id": "main", "name": "Main" }, { "id": "page2", "name": "Extras" } ],
"startPage": "main"
```
Controls with no `page` field appear on every page. A `page_switch` or an optional edge swipe changes page.

## 9. Editor behaviour (what the schema must support)
- Drag to move, pinch or handles to resize, long-press to edit properties, an "add control" palette, undo/redo, snap grid (default 2% of screen), and a test mode that shows the live bound output.
- Auto-save on every change to local storage, with explicit **Export** and **Import**.
- Built-in presets are read-only; editing one makes a copy.
- Per-control lock to avoid accidental moves.

## 10. Complete minimal example

```json
{
  "schema": 1,
  "id": "11111111-2222-4333-8444-555555555555",
  "name": "Mini Xbox",
  "orientation": "landscape",
  "mode": "gamepad",
  "controls": [
    { "id": "ls", "type": "stick", "x": 0.16, "y": 0.66, "w": 0.22,
      "bind": { "x": "axis:lx", "y": "axis:ly" }, "mode": "floating" },
    { "id": "a", "type": "button", "x": 0.88, "y": 0.72, "w": 0.09, "h": 0.09,
      "label": "A", "color": "#43A047", "bind": ["pad:a"] },
    { "id": "b", "type": "button", "x": 0.95, "y": 0.60, "w": 0.09, "h": 0.09,
      "label": "B", "color": "#E53935", "bind": ["pad:b"] },
    { "id": "rt", "type": "trigger", "x": 0.90, "y": 0.18, "w": 0.12, "h": 0.12,
      "label": "RT", "bind": "axis:rt", "mode": "digital" },
    { "id": "menu", "type": "button", "x": 0.50, "y": 0.08, "w": 0.06, "h": 0.06,
      "label": "≡", "bind": ["pad:start"] }
  ]
}
```

## 11. How this maps to the protocol
Each frame the client collapses all controls into one snapshot:
- `pad:*` buttons → `pad_buttons` bits; `axis:*` → `lx…ry`, `lt`, `rt`
- `key:*` → `keys[]` (HID codes, max 24 held)
- `mouse:*` buttons → `mouse_buttons`; `mouse:move` and `mouse:wheel` → accumulated `mouse_dx/dy` and `wheel_v/h`
This is why a layout needs no server support, and why any layout, including a shared one, gets the stuck-input protections for free.

## 12. Open questions
1. Do we ship an HID key-name table in the schema (a fixed list) or accept raw codes, like `key:0x04`?
2. Do we want per-layout gyro bindings (`gyro` control type) in v1?
3. Should shared layouts be signed, or is the strict validation enough?


## Racing additions (Ctrlio)

- New control type `wheel`: steering by tilting the phone (accelerometer). `bind` is an axis (default `axis:lx`), `range` is the degrees from centre to full lock (default 90, 20-180), `deadzone` defaults to 0.03. Draws a half-circle arc with a knob and the angle.
- `trigger` with `shape: "pedal"` and `mode: "analog"`: a tall pill that fills from the bottom with a 0-100 read-out. Bound to `axis:lt` / `axis:rt` it is analog; bound to a key or button it presses while held. While any pedal is pressed the screen glows softly in its `color`.
- `style: "outline"` on a `button`: dark disc/pill with a thin ring (used by the Racing preset). `icon` may be `lights`, `horn`, `cam`, `rewind` or `menu` and draws a line icon instead of the label.
