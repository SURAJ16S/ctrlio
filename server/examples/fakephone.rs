//! Test tool: acts like a phone. Usage:
//!   fakephone <server_ip:port> <server_pubkey_hex> <secret_hex|new> [pair_code] [seconds] [--vanish]
//! `new` makes a fresh identity and prints its secret + public key (add the public key to trusted.json
//! to skip pairing). With --vanish it stops sending abruptly while holding inputs.
use glp::client::{Client, ClientEvent};
use glp::proto::*;
use rand::rngs::OsRng;
use std::net::UdpSocket;
use std::time::{Duration, Instant};
use x25519_dalek::{PublicKey, StaticSecret};

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let dst = a[1].clone();
    let spk: [u8; 32] = if let Some(path) = a[2].strip_prefix('@') {
        // @path/to/identity.key : derive the server public key from its stored secret (test convenience)
        let b: [u8; 32] = std::fs::read(path).unwrap().try_into().unwrap();
        *PublicKey::from(&StaticSecret::from(b)).as_bytes()
    } else {
        hex::decode(&a[2]).unwrap().try_into().unwrap()
    };
    let secret = if a[3] == "new" { StaticSecret::random_from_rng(OsRng) } else { StaticSecret::from(<[u8; 32]>::try_from(hex::decode(&a[3]).unwrap()).unwrap()) };
    println!("secret {}\npublic {}", hex::encode(secret.to_bytes()), hex::encode(PublicKey::from(&secret).as_bytes()));
    let code = a.get(4).filter(|c| c.len() == 6).cloned();
    let secs: u64 = a.iter().skip(5).find_map(|x| x.parse().ok()).unwrap_or(5);
    let vanish = a.iter().any(|x| x == "--vanish");
    let pad_only = a.iter().any(|x| x == "--padonly");

    let sock = UdpSocket::bind("0.0.0.0:0").unwrap();
    sock.set_read_timeout(Some(Duration::from_millis(5))).unwrap();
    let mut c = Client::new(secret, spk, "Fake Phone");
    sock.send_to(&c.hello(code.as_deref()), &dst).unwrap();
    let mut buf = [0u8; 2048];
    let t = Instant::now();
    while !c.is_connected() && t.elapsed() < Duration::from_secs(3) {
        if let Ok((n, _)) = sock.recv_from(&mut buf) {
            match c.handle(&buf[..n]) {
                Some(ClientEvent::Accepted { slot, .. }) => println!("connected, pad slot {slot}"),
                Some(ClientEvent::Rejected(r)) => return println!("rejected: reason {r}"),
                _ => {}
            }
        }
    }
    if !c.is_connected() {
        return println!("no answer from server");
    }
    let t = Instant::now();
    while t.elapsed() < Duration::from_secs(secs) {
        let ph = t.elapsed().as_secs_f32() * 3.0;
        let s = c.stamp(State {
            mode: if pad_only { MODE_PAD } else { MODE_BOTH },
            pad_buttons: 0x1000 | if (ph as i32) % 2 == 0 { 0x2000 } else { 0 }, // A held, B blinking
            rt: ((ph.sin() * 0.5 + 0.5) * 255.0) as u8,
            lx: (ph.cos() * 30000.0) as i16,
            ly: (ph.sin() * 30000.0) as i16,
            keys: vec![0x1A, 0xE1], // W + Shift
            mouse_buttons: 1,
            ..Default::default()
        });
        sock.send_to(&c.state_packet(&s).unwrap(), &dst).unwrap();
        while let Ok((n, _)) = sock.recv_from(&mut buf) {
            c.handle(&buf[..n]);
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    if vanish {
        println!("vanishing while holding A, W, Shift, left mouse (no BYE)");
    } else if let Some(p) = c.bye_packet() {
        sock.send_to(&p, &dst).unwrap();
        println!("sent BYE");
    }
}
