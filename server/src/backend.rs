//! Output side: what the server does to the PC. Implemented by the Windows backend
//! and by test/dry-run backends.
use std::sync::{Arc, Mutex};

/// Virtual Xbox 360 pad state (XInput bit layout).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub struct PadState {
    pub buttons: u16,
    pub lt: u8,
    pub rt: u8,
    pub lx: i16,
    pub ly: i16,
    pub rx: i16,
    pub ry: i16,
}

pub trait InputBackend: Send {
    fn pad_update(&mut self, slot: u8, s: &PadState);
    /// Unplug the virtual pad for this slot.
    fn pad_remove(&mut self, slot: u8);
    /// `code` is a USB HID keyboard usage (page 0x07).
    fn key(&mut self, code: u16, down: bool);
    /// bit index: 0 left, 1 right, 2 middle, 3 X1, 4 X2
    fn mouse_button(&mut self, button: u8, down: bool);
    fn mouse_move(&mut self, dx: i16, dy: i16);
    fn wheel(&mut self, v: i8, h: i8);
    fn type_text(&mut self, text: &str);
    /// Show or hide the "highlight" circle that follows the mouse pointer (slideshow helper). Default: nothing.
    fn highlight(&mut self, _on: bool) {}
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Ev {
    Pad(u8, PadState),
    PadRemove(u8),
    Key(u16, bool),
    Button(u8, bool),
    Move(i16, i16),
    Wheel(i8, i8),
    Text(String),
    Highlight(bool),
}

/// Records everything; also tracks what is currently held. Used by tests and `--dry-run`.
#[derive(Default)]
pub struct Recorder {
    pub events: Vec<Ev>,
    pub pads: std::collections::HashMap<u8, PadState>,
    pub keys: std::collections::BTreeSet<u16>,
    pub buttons: std::collections::BTreeSet<u8>,
    pub moved: (i64, i64),
    pub print: bool,
}

impl Recorder {
    pub fn nothing_held(&self) -> bool {
        self.keys.is_empty() && self.buttons.is_empty() && self.pads.values().all(|p| *p == PadState::default())
    }
    fn log(&mut self, e: Ev) {
        if self.print {
            use std::sync::OnceLock;
            static T0: OnceLock<std::time::Instant> = OnceLock::new();
            let ms = T0.get_or_init(std::time::Instant::now).elapsed().as_millis();
            println!("  {ms:>8} ms  input: {e:?}");
        }
        self.events.push(e);
    }
}

impl InputBackend for Recorder {
    fn pad_update(&mut self, slot: u8, s: &PadState) {
        self.pads.insert(slot, *s);
        self.log(Ev::Pad(slot, *s));
    }
    fn pad_remove(&mut self, slot: u8) {
        self.pads.remove(&slot);
        self.log(Ev::PadRemove(slot));
    }
    fn key(&mut self, code: u16, down: bool) {
        if down {
            self.keys.insert(code);
        } else {
            self.keys.remove(&code);
        }
        self.log(Ev::Key(code, down));
    }
    fn mouse_button(&mut self, b: u8, down: bool) {
        if down {
            self.buttons.insert(b);
        } else {
            self.buttons.remove(&b);
        }
        self.log(Ev::Button(b, down));
    }
    fn mouse_move(&mut self, dx: i16, dy: i16) {
        self.moved.0 += dx as i64;
        self.moved.1 += dy as i64;
        self.log(Ev::Move(dx, dy));
    }
    fn wheel(&mut self, v: i8, h: i8) {
        self.log(Ev::Wheel(v, h));
    }
    fn type_text(&mut self, text: &str) {
        self.log(Ev::Text(text.to_string()));
    }
    fn highlight(&mut self, on: bool) {
        self.log(Ev::Highlight(on));
    }
}

/// Shareable handle so tests can inspect a recorder owned by the server.
#[derive(Clone, Default)]
pub struct SharedRecorder(pub Arc<Mutex<Recorder>>);

impl SharedRecorder {
    pub fn with<R>(&self, f: impl FnOnce(&mut Recorder) -> R) -> R {
        f(&mut self.0.lock().unwrap())
    }
}

impl InputBackend for SharedRecorder {
    fn pad_update(&mut self, slot: u8, s: &PadState) {
        self.with(|r| r.pad_update(slot, s))
    }
    fn pad_remove(&mut self, slot: u8) {
        self.with(|r| r.pad_remove(slot))
    }
    fn key(&mut self, code: u16, down: bool) {
        self.with(|r| r.key(code, down))
    }
    fn mouse_button(&mut self, b: u8, down: bool) {
        self.with(|r| r.mouse_button(b, down))
    }
    fn mouse_move(&mut self, dx: i16, dy: i16) {
        self.with(|r| r.mouse_move(dx, dy))
    }
    fn wheel(&mut self, v: i8, h: i8) {
        self.with(|r| r.wheel(v, h))
    }
    fn type_text(&mut self, text: &str) {
        self.with(|r| r.type_text(text))
    }
    fn highlight(&mut self, on: bool) {
        self.with(|r| r.highlight(on))
    }
}
