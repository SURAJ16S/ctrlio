//! Real sockets: pair, press A, go silent, watch the watchdog release it.
use glp::backend::SharedRecorder;
use glp::client::{Client, ClientEvent};
use glp::proto::*;
use glp::server::{Config, Server, Store};
use rand::rngs::OsRng;
use std::net::UdpSocket;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use x25519_dalek::StaticSecret;

fn recv(sock: &UdpSocket, c: &mut Client) -> Option<ClientEvent> {
    let mut b = [0u8; 2048];
    let (n, _) = sock.recv_from(&mut b).ok()?;
    c.handle(&b[..n])
}

#[test]
fn end_to_end_over_udp() {
    let port = 47931;
    let rec = SharedRecorder::default();
    let server = Server::new(Config { port, ..Config::default() }, Store::in_memory(), Box::new(rec.clone()));
    let pubkey = server.public_key();
    let server = Arc::new(Mutex::new(server));
    let code = server.lock().unwrap().start_pairing(0);
    let stop = Arc::new(AtomicBool::new(false));
    let h = {
        let (s, st) = (server.clone(), stop.clone());
        std::thread::spawn(move || glp::udp::run(s, st).unwrap())
    };
    std::thread::sleep(Duration::from_millis(200));

    let sock = UdpSocket::bind("127.0.0.1:0").unwrap();
    sock.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
    let dst = format!("127.0.0.1:{port}");
    let mut c = Client::new(StaticSecret::random_from_rng(OsRng), pubkey, "e2e");

    // discovery
    sock.send_to(&Client::discover(), &dst).unwrap();
    let mut b = [0u8; 2048];
    let (n, _) = sock.recv_from(&mut b).unwrap();
    assert_eq!(Header::parse(&b[..n]).unwrap().typ, MsgType::Announce as u8);

    sock.send_to(&c.hello(Some(&code)), &dst).unwrap();
    assert!(matches!(recv(&sock, &mut c), Some(ClientEvent::Accepted { slot: 0, .. })));

    let s = c.stamp(State { mode: MODE_PAD, pad_buttons: 0x1000, ..Default::default() });
    sock.send_to(&c.state_packet(&s).unwrap(), &dst).unwrap();
    assert!(matches!(recv(&sock, &mut c), Some(ClientEvent::StateAck { .. })));
    assert!(rec.with(|r| r.pads.get(&0).map_or(false, |p| p.buttons == 0x1000)));

    // phone "dies": no more packets. Watchdog must release within ~400 ms (+ slack).
    std::thread::sleep(Duration::from_millis(700));
    assert!(rec.with(|r| r.nothing_held()), "A still held after watchdog window");

    stop.store(true, Ordering::Relaxed);
    h.join().unwrap();
}
