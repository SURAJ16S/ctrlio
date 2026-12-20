//! System-wide "panic" hotkey (Ctrl+Alt+<key>) that releases every input even when a game has focus.
use glp::server::Server;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::Duration;

pub const CHOICES: [(&str, u32); 6] = [("Ctrl+Alt+F12", 0x7B), ("Ctrl+Alt+F11", 0x7A), ("Ctrl+Alt+F10", 0x79), ("Ctrl+Alt+F9", 0x78), ("Ctrl+Alt+End", 0x23), ("Ctrl+Alt+Backspace", 0x08)];

pub fn label(vk: u32) -> &'static str {
    CHOICES.iter().find(|c| c.1 == vk).map_or("Ctrl+Alt+F12", |c| c.0)
}

pub struct Hotkey {
    stop: Arc<AtomicBool>,
    handle: Option<JoinHandle<()>>,
    /// Some(message) if Windows refused the registration (another app owns the combo).
    pub error: Arc<Mutex<Option<String>>>,
    /// Counts how many times the hotkey fired (the GUI logs the change).
    pub fired: Arc<AtomicU32>,
    /// The key that actually got registered (0 until known). May differ from the one asked for.
    pub active: Arc<AtomicU32>,
}

impl Hotkey {
    #[cfg(windows)]
    pub fn register(server: Arc<Mutex<Server>>, vk: u32) -> Hotkey {
        use windows::Win32::UI::Input::KeyboardAndMouse::*;
        use windows::Win32::UI::WindowsAndMessaging::*;
        let stop = Arc::new(AtomicBool::new(false));
        let error = Arc::new(Mutex::new(None));
        let fired = Arc::new(AtomicU32::new(0));
        let active = Arc::new(AtomicU32::new(0));
        let (s2, e2, f2, a2) = (stop.clone(), error.clone(), fired.clone(), active.clone());
        let handle = std::thread::spawn(move || unsafe {
            // Another program (or a window that is still closing) may own the chosen combo. Try it first, then the
            // others, and keep retrying every 3 s, so a panic shortcut ends up registered and the warning goes away.
            let mut tried = vec![vk];
            tried.extend(CHOICES.iter().map(|c| c.1).filter(|k| *k != vk));
            let mut msg = MSG::default();
            let mut registered = false;
            let mut next_try = std::time::Instant::now();
            while !s2.load(Ordering::Relaxed) {
                if !registered && std::time::Instant::now() >= next_try {
                    let ok = tried.iter().copied().find(|k| RegisterHotKey(None, 1, MOD_CONTROL | MOD_ALT | MOD_NOREPEAT, *k).is_ok());
                    match ok {
                        Some(k) => {
                            a2.store(k, Ordering::Relaxed);
                            *e2.lock().unwrap() = None;
                            registered = true;
                        }
                        None => {
                            *e2.lock().unwrap() = Some("No panic shortcut could be registered: every Ctrl+Alt choice is used by other programs.".into());
                            next_try = std::time::Instant::now() + Duration::from_secs(3);
                        }
                    }
                }
                while registered && PeekMessageW(&mut msg, None, WM_HOTKEY, WM_HOTKEY, PM_REMOVE).as_bool() {
                    server.lock().unwrap().release_all();
                    f2.fetch_add(1, Ordering::Relaxed);
                }
                std::thread::sleep(Duration::from_millis(25));
            }
            if registered {
                let _ = UnregisterHotKey(None, 1);
            }
        });
        Hotkey { stop, handle: Some(handle), error, fired, active }
    }

    #[cfg(not(windows))]
    pub fn register(_server: Arc<Mutex<Server>>, _vk: u32) -> Hotkey {
        Hotkey { stop: Arc::new(AtomicBool::new(true)), handle: None, error: Arc::new(Mutex::new(Some("Hotkeys are Windows-only".into()))), fired: Arc::new(AtomicU32::new(0)), active: Arc::new(AtomicU32::new(0)) }
    }
}

impl Drop for Hotkey {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}
