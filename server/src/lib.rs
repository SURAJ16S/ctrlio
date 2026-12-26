//! Ctrlio protocol (GLP v1) server core.
//! Pure, time-injected logic (no sockets) so it can be tested deterministically.
#[cfg(windows)]
pub mod audio;
#[cfg(windows)]
pub mod procs;
pub mod backend;
pub mod client;
pub mod crypto;
pub mod proto;
pub mod server;
pub mod udp;
#[cfg(windows)]
pub mod win;

/// Per-user data folder: `%APPDATA%\Ctrlio`. An existing pre-rename `GamepadLink` folder stays in use
/// so phones paired before the rename stay paired.
pub fn default_data_dir() -> std::path::PathBuf {
    match std::env::var("APPDATA") {
        Ok(a) => {
            let base = std::path::PathBuf::from(a);
            let new = base.join("Ctrlio");
            let old = base.join("GamepadLink");
            if !new.exists() && old.exists() { old } else { new }
        }
        Err(_) => "data".into(),
    }
}
