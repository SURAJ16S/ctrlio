//! Real UDP loop around `Server`.
use crate::server::Server;
use std::net::UdpSocket;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// Runs until `stop` is set. The server is behind a mutex so a GUI thread can use it too.
/// On exit every input is released.
pub fn run(server: Arc<Mutex<Server>>, stop: Arc<AtomicBool>) -> std::io::Result<()> {
    let port = server.lock().unwrap().cfg.port;
    let sock = UdpSocket::bind(("0.0.0.0", port))?;
    sock.set_read_timeout(Some(Duration::from_millis(10)))?;
    #[cfg(windows)]
    if let Ok(tx) = sock.try_clone() {
        crate::audio::spawn(server.clone(), tx, stop.clone());
    }
    let mut buf = [0u8; 2048]; // larger than MAX_DATAGRAM so oversize packets are detected, not truncated
    while !stop.load(Ordering::Relaxed) {
        match sock.recv_from(&mut buf) {
            Ok((n, from)) => {
                let mut s = server.lock().unwrap();
                let now = s.elapsed_ms();
                let out = s.handle_datagram(from, &buf[..n], now);
                drop(s);
                for o in out {
                    let _ = sock.send_to(&o.data, o.to);
                }
            }
            Err(e) if matches!(e.kind(), std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut) => {}
            // Windows reports ICMP "port unreachable" from earlier sends as ConnectionReset; ignore.
            Err(e) if e.kind() == std::io::ErrorKind::ConnectionReset => {}
            Err(e) => return Err(e),
        }
        {
            let mut s = server.lock().unwrap();
            let now = s.elapsed_ms();
            s.tick(now);
        }
    }
    server.lock().unwrap().release_all();
    Ok(())
}
