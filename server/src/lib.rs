//! Gamepad Link Protocol (GLP) v1 server core.
//! Pure, time-injected logic (no sockets) so it can be tested deterministically.
pub mod backend;
pub mod client;
pub mod crypto;
pub mod proto;
pub mod server;
pub mod udp;
#[cfg(windows)]
pub mod win;
