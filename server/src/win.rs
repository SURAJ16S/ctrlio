//! Windows output: keyboard/mouse via SendInput (scancodes, so games see them) and a virtual
//! Xbox 360 pad via ViGEmBus (vigem-client).
use crate::backend::{InputBackend, PadState};
use std::collections::HashMap;
use std::mem::size_of;
use windows::Win32::UI::Input::KeyboardAndMouse::*;

/// A translucent yellow circle that follows the mouse pointer, for slideshows. It is a click-through, never-focused
/// window, so it cannot steal a click or a key. One small thread owns it; it sleeps while the highlight is off.
struct Highlighter {
    on: std::sync::Arc<std::sync::atomic::AtomicBool>,
    stop: std::sync::Arc<std::sync::atomic::AtomicBool>,
}

unsafe extern "system" fn hl_proc(h: windows::Win32::Foundation::HWND, m: u32, w: windows::Win32::Foundation::WPARAM, l: windows::Win32::Foundation::LPARAM) -> windows::Win32::Foundation::LRESULT {
    windows::Win32::UI::WindowsAndMessaging::DefWindowProcW(h, m, w, l)
}

impl Highlighter {
    const D: i32 = 120;

    fn start() -> Highlighter {
        use std::sync::atomic::{AtomicBool, Ordering};
        let on = std::sync::Arc::new(AtomicBool::new(false));
        let stop = std::sync::Arc::new(AtomicBool::new(false));
        let (o, s) = (on.clone(), stop.clone());
        std::thread::spawn(move || unsafe {
            use windows::core::w;
            use windows::Win32::Foundation::{COLORREF, HWND, POINT};
            use windows::Win32::Graphics::Gdi::{CreateEllipticRgn, CreateSolidBrush, SetWindowRgn};
            use windows::Win32::System::LibraryLoader::GetModuleHandleW;
            use windows::Win32::UI::WindowsAndMessaging::*;
            let Ok(module) = GetModuleHandleW(None) else { return };
            let class = w!("CtrlioHighlight");
            let wc = WNDCLASSW {
                lpfnWndProc: Some(hl_proc),
                hInstance: module.into(),
                lpszClassName: class,
                hbrBackground: CreateSolidBrush(COLORREF(0x0000_E6FF)), // yellow (BGR)
                ..Default::default()
            };
            RegisterClassW(&wc);
            let Ok(hwnd) = CreateWindowExW(
                WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE,
                class,
                w!("Ctrlio highlight"),
                WS_POPUP,
                0,
                0,
                Self::D,
                Self::D,
                HWND::default(),
                None,
                module,
                None,
            ) else {
                return;
            };
            let _ = SetLayeredWindowAttributes(hwnd, COLORREF(0), 105, LWA_ALPHA);
            SetWindowRgn(hwnd, CreateEllipticRgn(0, 0, Self::D, Self::D), true);
            let mut shown = false;
            while !s.load(Ordering::Relaxed) {
                let mut msg = MSG::default();
                while PeekMessageW(&mut msg, HWND::default(), 0, 0, PM_REMOVE).as_bool() {
                    let _ = TranslateMessage(&msg);
                    DispatchMessageW(&msg);
                }
                if o.load(Ordering::Relaxed) {
                    let mut p = POINT::default();
                    if GetCursorPos(&mut p).is_ok() {
                        let _ = SetWindowPos(hwnd, HWND_TOPMOST, p.x - Self::D / 2, p.y - Self::D / 2, Self::D, Self::D, SWP_NOACTIVATE | SWP_SHOWWINDOW);
                        shown = true;
                    }
                    std::thread::sleep(std::time::Duration::from_millis(8));
                } else {
                    if shown {
                        let _ = ShowWindow(hwnd, SW_HIDE);
                        shown = false;
                    }
                    std::thread::sleep(std::time::Duration::from_millis(60));
                }
            }
            let _ = DestroyWindow(hwnd);
        });
        Highlighter { on, stop }
    }
}

impl Drop for Highlighter {
    fn drop(&mut self) {
        self.stop.store(true, std::sync::atomic::Ordering::Relaxed);
    }
}

pub struct WindowsBackend {
    hl: Option<Highlighter>,
    vigem: Option<std::sync::Arc<vigem_client::Client>>,
    pads: HashMap<u8, vigem_client::Xbox360Wired<std::sync::Arc<vigem_client::Client>>>,
}

impl WindowsBackend {
    /// `Err` text explains a missing ViGEmBus driver; keyboard/mouse still work without it.
    pub fn new() -> (WindowsBackend, Option<String>) {
        match vigem_client::Client::connect() {
            Ok(c) => (WindowsBackend { hl: None, vigem: Some(std::sync::Arc::new(c)), pads: HashMap::new() }, None),
            Err(e) => (WindowsBackend { hl: None, vigem: None, pads: HashMap::new() }, Some(format!("ViGEmBus not available ({e:?}); gamepad output disabled"))),
        }
    }
}

fn send(inputs: &[INPUT]) {
    if !inputs.is_empty() {
        unsafe {
            SendInput(inputs, size_of::<INPUT>() as i32);
        }
    }
}

fn kbd(scan: u16, flags: KEYBD_EVENT_FLAGS) -> INPUT {
    INPUT { r#type: INPUT_KEYBOARD, Anonymous: INPUT_0 { ki: KEYBDINPUT { wVk: VIRTUAL_KEY(0), wScan: scan, dwFlags: flags, time: 0, dwExtraInfo: 0 } } }
}

fn mouse(dx: i32, dy: i32, data: i32, flags: MOUSE_EVENT_FLAGS) -> INPUT {
    INPUT { r#type: INPUT_MOUSE, Anonymous: INPUT_0 { mi: MOUSEINPUT { dx, dy, mouseData: data as u32, dwFlags: flags, time: 0, dwExtraInfo: 0 } } }
}

/// USB HID keyboard usage -> (set-1 scancode, extended)
pub fn hid_to_scancode(k: u16) -> Option<(u16, bool)> {
    const LETTERS: [u16; 26] = [
        0x1E, 0x30, 0x2E, 0x20, 0x12, 0x21, 0x22, 0x23, 0x17, 0x24, 0x25, 0x26, 0x32, 0x31, 0x18, 0x19, 0x10, 0x13, 0x1F, 0x14, 0x16, 0x2F, 0x11, 0x2D, 0x15, 0x2C,
    ];
    const KEYPAD: [u16; 10] = [0x52, 0x4F, 0x50, 0x51, 0x4B, 0x4C, 0x4D, 0x47, 0x48, 0x49]; // 0..9
    Some(match k {
        0x04..=0x1D => (LETTERS[(k - 0x04) as usize], false),
        0x1E..=0x26 => (0x02 + (k - 0x1E), false), // 1..9
        0x27 => (0x0B, false),                     // 0
        0x28 => (0x1C, false),
        0x29 => (0x01, false),
        0x2A => (0x0E, false),
        0x2B => (0x0F, false),
        0x2C => (0x39, false),
        0x2D => (0x0C, false),
        0x2E => (0x0D, false),
        0x2F => (0x1A, false),
        0x30 => (0x1B, false),
        0x31 => (0x2B, false),
        0x33 => (0x27, false),
        0x34 => (0x28, false),
        0x35 => (0x29, false),
        0x36 => (0x33, false),
        0x37 => (0x34, false),
        0x38 => (0x35, false),
        0x39 => (0x3A, false),
        0x3A..=0x43 => (0x3B + (k - 0x3A), false), // F1..F10
        0x44 => (0x57, false),
        0x45 => (0x58, false),
        0x46 => (0x37, true),
        0x47 => (0x46, false),
        0x49 => (0x52, true),
        0x4A => (0x47, true),
        0x4B => (0x49, true),
        0x4C => (0x53, true),
        0x4D => (0x4F, true),
        0x4E => (0x51, true),
        0x4F => (0x4D, true),
        0x50 => (0x4B, true),
        0x51 => (0x50, true),
        0x52 => (0x48, true),
        0x53 => (0x45, false),
        0x54 => (0x35, true),
        0x55 => (0x37, false),
        0x56 => (0x4A, false),
        0x57 => (0x4E, false),
        0x58 => (0x1C, true),
        0x59..=0x61 => (KEYPAD[(k - 0x59 + 1) as usize], false),
        0x62 => (0x52, false),
        0x63 => (0x53, false),
        0x65 => (0x5D, true),
        0xE0 => (0x1D, false),
        0xE1 => (0x2A, false),
        0xE2 => (0x38, false),
        0xE3 => (0x5B, true),
        0xE4 => (0x1D, true),
        0xE5 => (0x36, false),
        0xE6 => (0x38, true),
        0xE7 => (0x5C, true),
        _ => return None,
    })
}

impl InputBackend for WindowsBackend {
    fn highlight(&mut self, on: bool) {
        let h = self.hl.get_or_insert_with(Highlighter::start);
        h.on.store(on, std::sync::atomic::Ordering::Relaxed);
    }

    fn pad_update(&mut self, slot: u8, s: &PadState) {
        let Some(client) = &self.vigem else { return };
        // Windows' XInput only has four controller numbers. A fifth virtual pad would exist but no game could see it,
        // so phones 5-8 are limited to keyboard and mouse.
        if slot >= 4 {
            return;
        }
        if !self.pads.contains_key(&slot) {
            let mut t = vigem_client::Xbox360Wired::new(client.clone(), vigem_client::TargetId::XBOX360_WIRED);
            if t.plugin().is_err() || t.wait_ready().is_err() {
                return;
            }
            self.pads.insert(slot, t);
        }
        let g = vigem_client::XGamepad {
            buttons: vigem_client::XButtons { raw: s.buttons },
            left_trigger: s.lt,
            right_trigger: s.rt,
            thumb_lx: s.lx,
            thumb_ly: s.ly,
            thumb_rx: s.rx,
            thumb_ry: s.ry,
        };
        if let Some(t) = self.pads.get_mut(&slot) {
            let _ = t.update(&g);
        }
    }

    fn pad_remove(&mut self, slot: u8) {
        self.pads.remove(&slot); // Drop unplugs the virtual device
    }

    fn key(&mut self, code: u16, down: bool) {
        if let Some((sc, ext)) = hid_to_scancode(code) {
            let mut f = KEYEVENTF_SCANCODE;
            if ext {
                f |= KEYEVENTF_EXTENDEDKEY;
            }
            if !down {
                f |= KEYEVENTF_KEYUP;
            }
            send(&[kbd(sc, f)]);
        }
    }

    fn mouse_button(&mut self, b: u8, down: bool) {
        let (flag, data) = match (b, down) {
            (0, true) => (MOUSEEVENTF_LEFTDOWN, 0),
            (0, false) => (MOUSEEVENTF_LEFTUP, 0),
            (1, true) => (MOUSEEVENTF_RIGHTDOWN, 0),
            (1, false) => (MOUSEEVENTF_RIGHTUP, 0),
            (2, true) => (MOUSEEVENTF_MIDDLEDOWN, 0),
            (2, false) => (MOUSEEVENTF_MIDDLEUP, 0),
            (3, d) => (if d { MOUSEEVENTF_XDOWN } else { MOUSEEVENTF_XUP }, 1),
            (4, d) => (if d { MOUSEEVENTF_XDOWN } else { MOUSEEVENTF_XUP }, 2),
            _ => return,
        };
        send(&[mouse(0, 0, data, flag)]);
    }

    fn mouse_move(&mut self, dx: i16, dy: i16) {
        send(&[mouse(dx as i32, dy as i32, 0, MOUSEEVENTF_MOVE)]);
    }

    fn wheel(&mut self, v: i8, h: i8) {
        let mut i = vec![];
        if v != 0 {
            i.push(mouse(0, 0, v as i32 * 120, MOUSEEVENTF_WHEEL));
        }
        if h != 0 {
            i.push(mouse(0, 0, h as i32 * 120, MOUSEEVENTF_HWHEEL));
        }
        send(&i);
    }

    fn type_text(&mut self, text: &str) {
        let mut i = vec![];
        for u in text.encode_utf16() {
            i.push(kbd(u, KEYEVENTF_UNICODE));
            i.push(kbd(u, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP));
        }
        send(&i);
    }
}
