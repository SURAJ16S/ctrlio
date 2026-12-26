//! Deterministic network simulation of PROTOCOL.md section 11 (test plan).
use glp::backend::{PadState, SharedRecorder};
use glp::client::{Client, ClientEvent};
use glp::proto::*;
use glp::server::{Config, Server, ServerEvent, Store};
use rand::rngs::OsRng;
use std::net::SocketAddr;
use x25519_dalek::StaticSecret;

const A: u32 = 0x1000;
const KEY_W: u16 = 0x1A;

struct Rng(u64);
impl Rng {
    fn f(&mut self) -> f64 {
        self.0 = self.0.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
        ((self.0 >> 33) as f64) / ((1u64 << 31) as f64)
    }
}

struct Sim {
    server: Server,
    rec: SharedRecorder,
    now: u64,
    rng: Rng,
    loss: f64,
}

fn addr(n: u16) -> SocketAddr {
    format!("10.0.0.{}:{}", n % 200 + 1, 40000 + n).parse().unwrap()
}

impl Sim {
    fn new(seed: u64, loss: f64) -> Sim {
        let rec = SharedRecorder::default();
        let cfg = Config { max_devices: 2, ..Config::default() };
        let server = Server::new(cfg, Store::in_memory(), Box::new(rec.clone()));
        Sim { server, rec, now: 1000, rng: Rng(seed ^ 0x9E3779B97F4A7C15), loss }
    }
    fn new_client(&self, name: &str) -> Client {
        Client::new(StaticSecret::random_from_rng(OsRng), self.server.public_key(), name)
    }
    fn lossy(&mut self) -> bool {
        self.rng.f() < self.loss
    }
    /// client -> server over the lossy link; returns replies that survive the way back.
    fn up(&mut self, c: &mut Client, from: SocketAddr, pkt: &[u8]) -> Vec<ClientEvent> {
        if self.lossy() {
            return vec![];
        }
        let out = self.server.handle_datagram(from, pkt, self.now);
        let mut ev = vec![];
        for o in out {
            if !self.lossy() {
                if let Some(e) = c.handle(&o.data) {
                    ev.push(e);
                }
            }
        }
        ev
    }
    /// Reliable (loss-free) handshake helper.
    fn connect(&mut self, c: &mut Client, from: SocketAddr, code: Option<&str>) -> Option<ClientEvent> {
        let h = c.hello(code);
        let out = self.server.handle_datagram(from, &h, self.now);
        out.into_iter().filter_map(|o| c.handle(&o.data)).next()
    }
    fn pair(&mut self, c: &mut Client, from: SocketAddr) {
        let code = self.server.start_pairing(self.now);
        assert!(matches!(self.connect(c, from, Some(&code)), Some(ClientEvent::Accepted { .. })));
    }
    fn advance(&mut self, ms: u64) {
        self.now += ms;
        self.server.tick(self.now);
    }
    fn a_held(&self) -> bool {
        self.rec.with(|r| r.pads.get(&0).map_or(false, |p| p.buttons & A as u16 != 0))
    }
}

fn st(c: &mut Client, buttons: u32) -> State {
    c.stamp(State { mode: MODE_BOTH, pad_buttons: buttons, ..Default::default() })
}

#[test]
fn pairing_then_trusted_reconnect() {
    let mut sim = Sim::new(1, 0.0);
    let mut c = sim.new_client("Phone");
    let a = addr(1);
    // unknown device cannot connect without pairing
    assert_eq!(sim.connect(&mut c, a, None), Some(ClientEvent::Rejected(REJECT_REVOKED)));
    sim.pair(&mut c, a);
    assert!(sim.server.drain_events().iter().any(|e| matches!(e, ServerEvent::Paired { .. })));
    // later, same device reconnects with no code
    assert!(matches!(sim.connect(&mut c, a, None), Some(ClientEvent::Accepted { .. })));
    // exactly one session even after re-hello
    assert_eq!(sim.server.sessions().len(), 1);
}

#[test]
fn wrong_pairing_code_is_rejected_and_code_burns_after_5() {
    let mut sim = Sim::new(2, 0.0);
    let code = sim.server.start_pairing(sim.now);
    let bad = if code == "000000" { "000001" } else { "000000" };
    for i in 0..5 {
        let mut c = sim.new_client("evil");
        assert_eq!(sim.connect(&mut c, addr(10 + i), Some(bad)), Some(ClientEvent::Rejected(REJECT_BAD_CODE)));
        sim.now += 1000; // stay under the unauthenticated rate limit
    }
    // the real code no longer works: it was burned
    let mut good = sim.new_client("phone");
    assert_eq!(sim.connect(&mut good, addr(30), Some(&code)), Some(ClientEvent::Rejected(REJECT_BAD_CODE)));
    assert!(sim.server.store.devices.is_empty());
}

#[test]
fn pairing_code_expires_and_is_single_use() {
    let mut sim = Sim::new(3, 0.0);
    let code = sim.server.start_pairing(sim.now);
    let mut c = sim.new_client("a");
    assert!(matches!(sim.connect(&mut c, addr(1), Some(&code)), Some(ClientEvent::Accepted { .. })));
    let mut d = sim.new_client("b");
    sim.now += 1000;
    assert_eq!(sim.connect(&mut d, addr(2), Some(&code)), Some(ClientEvent::Rejected(REJECT_BAD_CODE)));
    let code = sim.server.start_pairing(sim.now);
    sim.now += 121_000;
    sim.server.tick(sim.now);
    let mut e = sim.new_client("c");
    assert_eq!(sim.connect(&mut e, addr(3), Some(&code)), Some(ClientEvent::Rejected(REJECT_BAD_CODE)));
}

/// PROTOCOL.md 11: "30% random packet loss, hold A for 10 s then release" -> never stuck.
#[test]
fn a_button_never_sticks_under_30_percent_loss() {
    for seed in 0..60u64 {
        let mut sim = Sim::new(seed, 0.30);
        let mut c = sim.new_client("p");
        let a = addr(1);
        sim.pair(&mut c, a);

        // press A: edge sent 3x, 2 ms apart, then snapshots every 20 ms for 10 s
        let mut s = st(&mut c, A);
        for _ in 0..3 {
            let p = c.state_packet(&s).unwrap();
            sim.up(&mut c, a, &p);
            sim.advance(2);
        }
        for i in 0..500 {
            if i % 1 == 0 {
                s = st(&mut c, A);
            }
            let p = c.state_packet(&s).unwrap();
            sim.up(&mut c, a, &p);
            sim.advance(20);
        }
        assert!(sim.a_held() || seed < 1000, "A should be held while pressed"); // loss may delay but 500 snapshots

        // release: edge 3x then keep sending neutral snapshots
        let t_release = sim.now;
        let s = st(&mut c, 0);
        for _ in 0..3 {
            let p = c.state_packet(&s).unwrap();
            sim.up(&mut c, a, &p);
            sim.advance(2);
        }
        let mut released_at = None;
        for _ in 0..30 {
            let s = st(&mut c, 0);
            let p = c.state_packet(&s).unwrap();
            sim.up(&mut c, a, &p);
            sim.advance(20);
            if !sim.a_held() {
                released_at = Some(sim.now - t_release);
                break;
            }
        }
        let t = released_at.unwrap_or_else(|| panic!("seed {seed}: A stuck after release"));
        assert!(t <= 450, "seed {seed}: released after {t} ms"); // bounded even if every packet lost: watchdog
    }
}

/// "Drop all packets for 1 s while holding A" -> watchdog releases at ~400 ms.
#[test]
fn watchdog_releases_at_400ms_and_recovers() {
    let mut sim = Sim::new(5, 0.0);
    let mut c = sim.new_client("p");
    let a = addr(1);
    sim.pair(&mut c, a);
    let s = st(&mut c, A);
    let p = c.state_packet(&s).unwrap();
    sim.up(&mut c, a, &p);
    assert!(sim.a_held());
    sim.advance(390);
    assert!(sim.a_held(), "must not release before the watchdog");
    sim.advance(20); // 410 ms of silence
    assert!(!sim.a_held(), "watchdog must release");
    assert!(sim.server.drain_events().iter().any(|e| matches!(e, ServerEvent::Released { .. })));
    // link comes back with A still physically held -> pressed again by the next snapshot
    let s = st(&mut c, A);
    let p = c.state_packet(&s).unwrap();
    sim.up(&mut c, a, &p);
    assert!(sim.a_held());
}

#[test]
fn dead_timeout_closes_session_and_unplugs_pad() {
    let mut sim = Sim::new(6, 0.0);
    let mut c = sim.new_client("p");
    sim.pair(&mut c, addr(1));
    let s = st(&mut c, A);
    { let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    sim.advance(5100);
    assert!(sim.server.sessions().is_empty());
    sim.rec.with(|r| {
        assert!(r.nothing_held());
        assert!(r.pads.is_empty(), "pad must be unplugged");
    });
}

#[test]
fn bye_releases_everything_immediately() {
    let mut sim = Sim::new(7, 0.0);
    let mut c = sim.new_client("p");
    sim.pair(&mut c, addr(1));
    let mut s = st(&mut c, A);
    s.keys = vec![KEY_W];
    s.mouse_buttons = 1;
    { let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    sim.rec.with(|r| assert!(!r.nothing_held()));
    { let p = c.bye_packet().unwrap(); sim.up(&mut c, addr(1), &p); }
    sim.rec.with(|r| assert!(r.nothing_held()));
    assert!(sim.server.sessions().is_empty());
}

#[test]
fn reordering_duplicates_and_stale_state() {
    let mut sim = Sim::new(8, 0.0);
    let mut c = sim.new_client("p");
    let a = addr(1);
    sim.pair(&mut c, a);

    let mut s1 = c.stamp(State { mode: MODE_BOTH, pad_buttons: A, mouse_dx: 10, ..Default::default() });
    s1.keys = vec![KEY_W];
    let s2 = c.stamp(State { mode: MODE_BOTH, mouse_dx: 5, ..Default::default() }); // released A and W
    let p1 = c.state_packet(&s1).unwrap();
    let p1b = c.state_packet(&s1).unwrap(); // duplicate with same state_seq, fresh packet seq
    let p2 = c.state_packet(&s2).unwrap();

    sim.up(&mut c, a, &p2); // newer arrives first
    sim.up(&mut c, a, &p1); // stale, must be ignored
    sim.up(&mut c, a, &p1b);
    assert!(!sim.a_held());
    sim.rec.with(|r| {
        assert!(r.keys.is_empty());
        assert_eq!(r.moved, (5, 0), "stale/duplicate deltas must not be applied");
    });

    // exact duplicate packet (same packet seq) is dropped by the replay window
    sim.up(&mut c, a, &p2);
    sim.rec.with(|r| assert_eq!(r.moved, (5, 0)));
}

#[test]
fn replayed_capture_has_no_effect() {
    let mut sim = Sim::new(9, 0.0);
    let mut c = sim.new_client("p");
    let a = addr(1);
    sim.pair(&mut c, a);
    let press = { let s = st(&mut c, A); c.state_packet(&s).unwrap() };
    sim.up(&mut c, a, &press);
    { let s = st(&mut c, 0); let p = c.state_packet(&s).unwrap(); sim.up(&mut c, a, &p); }
    assert!(!sim.a_held());
    // attacker replays the captured "A pressed" packet, even from another address
    sim.up(&mut c, addr(99), &press);
    assert!(!sim.a_held());
}

#[test]
fn two_devices_share_a_key_without_releasing_each_other() {
    let mut sim = Sim::new(10, 0.0);
    let (mut c1, mut c2) = (sim.new_client("one"), sim.new_client("two"));
    sim.pair(&mut c1, addr(1));
    sim.pair(&mut c2, addr(2));
    let mut s = st(&mut c1, 0);
    s.keys = vec![KEY_W];
    { let p = c1.state_packet(&s).unwrap(); sim.up(&mut c1, addr(1), &p); }
    let mut s = st(&mut c2, 0);
    s.keys = vec![KEY_W];
    { let p = c2.state_packet(&s).unwrap(); sim.up(&mut c2, addr(2), &p); }
    sim.rec.with(|r| assert!(r.keys.contains(&KEY_W)));
    let s = st(&mut c1, 0);
    { let p = c1.state_packet(&s).unwrap(); sim.up(&mut c1, addr(1), &p); }
    sim.rec.with(|r| assert!(r.keys.contains(&KEY_W), "still held by device two"));
    let s = st(&mut c2, 0);
    { let p = c2.state_packet(&s).unwrap(); sim.up(&mut c2, addr(2), &p); }
    sim.rec.with(|r| assert!(r.keys.is_empty()));
    // each device got its own pad slot
    let slots: std::collections::BTreeSet<u8> = sim.server.sessions().iter().map(|s| s.slot).collect();
    assert_eq!(slots.len(), 2);
}

#[test]
fn server_full_and_panic_release() {
    let mut sim = Sim::new(11, 0.0);
    let (mut c1, mut c2, mut c3) = (sim.new_client("1"), sim.new_client("2"), sim.new_client("3"));
    sim.pair(&mut c1, addr(1));
    sim.pair(&mut c2, addr(2));
    let code = sim.server.start_pairing(sim.now);
    assert_eq!(sim.connect(&mut c3, addr(3), Some(&code)), Some(ClientEvent::Rejected(REJECT_FULL)));
    { let s = st(&mut c1, A); let p = c1.state_packet(&s).unwrap(); sim.up(&mut c1, addr(1), &p); }
    assert!(sim.a_held());
    sim.server.release_all();
    assert!(!sim.a_held());
}

#[test]
fn mode_gates_outputs_and_values_are_clamped() {
    let mut sim = Sim::new(12, 0.0);
    let mut c = sim.new_client("p");
    sim.pair(&mut c, addr(1));
    // pad-only mode must ignore keys and mouse
    let s = c.stamp(State { mode: MODE_PAD, pad_buttons: A, keys: vec![KEY_W], mouse_buttons: 1, mouse_dx: 9, ..Default::default() });
    { let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    sim.rec.with(|r| assert!(r.keys.is_empty() && r.buttons.is_empty() && r.moved == (0, 0)));
    // kbm mode ignores pad, clamps motion, rejects non-HID codes
    let s = c.stamp(State { mode: MODE_KBM, pad_buttons: A, keys: vec![KEY_W, 0, 0x01, 0xFFFF], mouse_dx: 30000, mouse_dy: -30000, ..Default::default() });
    { let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    sim.rec.with(|r| {
        assert_eq!(r.pads.get(&0).copied().unwrap_or_default(), PadState::default());
        assert_eq!(r.keys.iter().copied().collect::<Vec<_>>(), vec![KEY_W]);
        assert_eq!(r.moved, (2000, -2000));
    });
}

#[test]
fn text_is_off_by_default_and_deduplicated_when_allowed() {
    let mut sim = Sim::new(13, 0.0);
    let mut c = sim.new_client("p");
    sim.pair(&mut c, addr(1));
    let typed = |sim: &Sim| sim.rec.with(|r| r.events.iter().filter(|e| matches!(e, glp::backend::Ev::Text(_))).count());
    { let p = c.text_packet(1, "hi").unwrap(); sim.up(&mut c, addr(1), &p); }
    assert_eq!(typed(&sim), 0);
    let pk = sim.server.store.devices[0].pubkey.clone();
    sim.server.store.set_allow_text(&pk, true);
    // trusted-list change applies to new sessions
    assert!(matches!(sim.connect(&mut c, addr(1), None), Some(ClientEvent::Accepted { allow_text: true, .. })), "the phone is told typing is allowed");
    let t = c.text_packet(7, "hello").unwrap();
    sim.up(&mut c, addr(1), &t);
    { let p = c.text_packet(7, "hello").unwrap(); sim.up(&mut c, addr(1), &p); } // retransmission, same msg id
    assert_eq!(typed(&sim), 1);
    let ev = { let p = c.text_packet(8, "x").unwrap(); sim.up(&mut c, addr(1), &p) };
    assert!(matches!(ev.first(), Some(ClientEvent::StateAck { text_ack: 8, .. })));
}

#[test]
fn discover_cannot_amplify_and_is_rate_limited() {
    let mut sim = Sim::new(14, 0.0);
    let d = Client::discover();
    let out = sim.server.handle_datagram(addr(1), &d, sim.now);
    assert_eq!(out.len(), 1);
    assert!(out[0].data.len() <= d.len(), "ANNOUNCE {} > DISCOVER {}", out[0].data.len(), d.len());
    // short discover gets nothing
    assert!(sim.server.handle_datagram(addr(2), &d[..HEADER_LEN + 16], sim.now).is_empty());
    // flood from one address: only the first few are answered
    let answered = (0..50).filter(|_| !sim.server.handle_datagram(addr(3), &d, sim.now).is_empty()).count();
    assert!(answered <= 5, "answered {answered}");
}

#[test]
fn garbage_and_mutated_packets_never_panic_or_reply_with_data() {
    let mut sim = Sim::new(15, 0.0);
    let mut c = sim.new_client("p");
    sim.pair(&mut c, addr(1));
    let valid = [
        { let s = st(&mut c, A); c.state_packet(&s).unwrap() },
        c.ping_packet(5).unwrap(),
        c.hello(None),
        Client::discover(),
    ];
    let mut rng = Rng(42);
    let mut now = sim.now;
    for round in 0..4000 {
        now += 1000; // keep clear of the rate limiter
        let base = &valid[round % valid.len()];
        let mut p = base.clone();
        match round % 4 {
            0 => p.truncate((rng.f() * p.len() as f64) as usize),
            1 => {
                let i = (rng.f() * p.len() as f64) as usize % p.len();
                p[i] ^= 1 << ((rng.f() * 8.0) as u32 % 8);
            }
            2 => p = (0..(rng.f() * 600.0) as usize).map(|_| (rng.f() * 256.0) as u8).collect(),
            _ => p.extend(std::iter::repeat(0xAB).take(600)),
        }
        let out = sim.server.handle_datagram(addr(5), &p, now);
        for o in out {
            assert!(o.data.len() <= 128, "unexpectedly large reply");
        }
        sim.server.tick(now);
    }
}

#[test]
fn state_ack_and_pong_reach_the_client() {
    let mut sim = Sim::new(16, 0.0);
    let mut c = sim.new_client("p");
    sim.pair(&mut c, addr(1));
    let s = st(&mut c, 0);
    let ev = { let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p) };
    assert!(matches!(ev.first(), Some(ClientEvent::StateAck { state_seq: 1, .. })));
    let ev = { let p = c.ping_packet(777).unwrap(); sim.up(&mut c, addr(1), &p) };
    assert_eq!(ev, vec![ClientEvent::Pong { ts: 777, max_players: 2, players: 0b1 }]);
    // rumble goes back to the owning slot
    let out = sim.server.rumble(0, 200, 100, 50);
    assert_eq!(c.handle(&out[0].data), Some(ClientEvent::Rumble { large: 200, small: 100, ms: 50 }));
}

/// The panic button must stay released while the phone keeps holding, and resume once it lets go.
#[test]
fn panic_stays_released_until_phone_lets_go() {
    let mut sim = Sim::new(17, 0.0);
    let mut c = sim.new_client("p");
    sim.pair(&mut c, addr(1));
    { let s = st(&mut c, A); let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    assert!(sim.a_held());
    sim.server.release_all();
    assert!(!sim.a_held());
    assert!(sim.server.sessions()[0].muted);
    // the phone is still holding A and keeps sending snapshots: nothing may be re-pressed
    for _ in 0..20 {
        let s = st(&mut c, A);
        let p = c.state_packet(&s).unwrap();
        sim.up(&mut c, addr(1), &p);
        sim.advance(20);
        assert!(!sim.a_held(), "panic was undone by a still-held button");
    }
    // finger lifts -> an all-idle snapshot arrives -> back to normal
    { let s = st(&mut c, 0); let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    assert!(!sim.server.sessions()[0].muted);
    { let s = st(&mut c, A); let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    assert!(sim.a_held(), "input must work again after the phone released everything");
}

#[test]
fn shortcut_modifiers_go_down_first_and_up_last() {
    use glp::backend::Ev;
    let mut sim = Sim::new(11, 0.0);
    let mut c = sim.new_client("kb");
    sim.pair(&mut c, addr(1));
    // A listed BEFORE Ctrl in the same packet, as when the phone's A key sits above Ctrl on screen.
    let mut s = st(&mut c, 0);
    s.mode = MODE_KBM;
    s.keys = vec![0x04, 0xE0];
    { let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    let mut s = st(&mut c, 0);
    s.mode = MODE_KBM;
    { let p = c.state_packet(&s).unwrap(); sim.up(&mut c, addr(1), &p); }
    let keys: Vec<(u16, bool)> = sim.rec.with(|r| r.events.iter().filter_map(|e| if let Ev::Key(k, d) = e { Some((*k, *d)) } else { None }).collect());
    assert_eq!(keys, vec![(0xE0, true), (0x04, true), (0x04, false), (0xE0, false)]);
}

#[test]
fn highlight_key_toggles_the_pointer_circle_and_never_reaches_windows() {
    use glp::backend::Ev;
    let mut sim = Sim::new(12, 0.0);
    let mut c = sim.new_client("slides");
    sim.pair(&mut c, addr(1));
    let press = |sim: &mut Sim, c: &mut Client, keys: Vec<u16>| {
        let mut s = st(c, 0);
        s.mode = MODE_KBM;
        s.keys = keys;
        let p = c.state_packet(&s).unwrap();
        sim.up(c, addr(1), &p);
    };
    press(&mut sim, &mut c, vec![0x6F]);          // press: circle on
    press(&mut sim, &mut c, vec![0x6F]);          // still held: no second toggle
    press(&mut sim, &mut c, vec![]);              // release
    press(&mut sim, &mut c, vec![0x6F]);          // press again: circle off
    press(&mut sim, &mut c, vec![]);
    let ev: Vec<Ev> = sim.rec.with(|r| r.events.clone());
    let hl: Vec<bool> = ev.iter().filter_map(|e| if let Ev::Highlight(on) = e { Some(*on) } else { None }).collect();
    assert_eq!(hl, vec![true, false]);
    assert!(!ev.iter().any(|e| matches!(e, Ev::Key(0x6F, _))), "the reserved key is never injected");
    // the panic button also hides it
    press(&mut sim, &mut c, vec![0x6F]);
    press(&mut sim, &mut c, vec![]);
    sim.server.release_all();
    let last = sim.rec.with(|r| r.events.iter().filter_map(|e| if let Ev::Highlight(on) = e { Some(*on) } else { None }).last());
    assert_eq!(last, Some(false));
}

#[test]
fn four_players_get_their_own_pad_and_leaving_frees_the_slot() {
    let rec = SharedRecorder::default();
    let server = Server::new(Config::default(), Store::in_memory(), Box::new(rec.clone()));
    let mut sim = Sim { server, rec, now: 1000, rng: Rng(7), loss: 0.0 };
    let mut cs: Vec<Client> = (0..4).map(|i| sim.new_client(&format!("p{i}"))).collect();
    let mut slots = vec![];
    for (i, c) in cs.iter_mut().enumerate() {
        let code = sim.server.start_pairing(sim.now);
        match sim.connect(c, addr(i as u16 + 1), Some(&code)) {
            Some(ClientEvent::Accepted { slot, allow_text }) => { slots.push(slot); assert!(!allow_text); }
            other => panic!("player {i}: {other:?}"),
        }
    }
    assert_eq!(slots, vec![0, 1, 2, 3], "players are numbered in join order");
    // each phone drives only its own pad
    for (i, c) in cs.iter_mut().enumerate() {
        let s = st(c, (1u32 << 12) << (i % 2)); // A or B
        let p = c.state_packet(&s).unwrap();
        sim.up(c, addr(i as u16 + 1), &p);
    }
    sim.rec.with(|r| {
        for i in 0..4u8 {
            let want = (1u16 << 12) << (i % 2);
            assert_eq!(r.pads.get(&i).map(|p| p.buttons), Some(want), "pad {i}");
        }
    });
    // a fifth phone is turned away, and player 2 leaving releases only pad 1
    let mut extra = sim.new_client("p5");
    let code = sim.server.start_pairing(sim.now);
    assert!(!matches!(sim.connect(&mut extra, addr(9), Some(&code)), Some(ClientEvent::Accepted { .. })));
    let bye = cs[1].bye_packet().unwrap();
    sim.up(&mut cs[1], addr(2), &bye);
    sim.rec.with(|r| {
        assert_eq!(r.pads.get(&1).map(|p| p.buttons).unwrap_or(0), 0);
        assert_eq!(r.pads.get(&0).map(|p| p.buttons), Some(1 << 12));
        assert_eq!(r.pads.get(&2).map(|p| p.buttons), Some(1 << 12));
    });
    // the next phone to join takes the free slot, not a new number
    let code = sim.server.start_pairing(sim.now);
    assert!(matches!(sim.connect(&mut extra, addr(9), Some(&code)), Some(ClientEvent::Accepted { slot: 1, .. })));
}

#[test]
fn pong_tells_every_phone_who_is_playing() {
    let rec = SharedRecorder::default();
    let cfg = Config { max_devices: 8, ..Config::default() };
    let server = Server::new(cfg, Store::in_memory(), Box::new(rec.clone()));
    let mut sim = Sim { server, rec, now: 1000, rng: Rng(3), loss: 0.0 };
    let mut cs: Vec<Client> = (0..3).map(|i| sim.new_client(&format!("p{i}"))).collect();
    for (i, c) in cs.iter_mut().enumerate() {
        sim.pair(c, addr(i as u16 + 1));
    }
    let ping = |sim: &mut Sim, c: &mut Client, n: u16| {
        let p = c.ping_packet(5).unwrap();
        sim.up(c, addr(n), &p)
    };
    for n in 0..3 {
        let ev = ping(&mut sim, &mut cs[n], n as u16 + 1);
        assert_eq!(ev, vec![ClientEvent::Pong { ts: 5, max_players: 8, players: 0b111 }], "phone {n} sees all three players");
    }
    let bye = cs[1].bye_packet().unwrap();
    sim.up(&mut cs[1], addr(2), &bye);
    let ev = ping(&mut sim, &mut cs[2], 3);
    assert_eq!(ev, vec![ClientEvent::Pong { ts: 5, max_players: 8, players: 0b101 }], "slot 1 is free after player 2 leaves");
}

#[test]
fn audio_flows_only_to_phones_that_asked_and_decodes_bit_exact() {
    let mut sim = Sim::new(9, 0.0);
    let (mut a, mut b) = (sim.new_client("A"), sim.new_client("B"));
    sim.pair(&mut a, addr(1));
    sim.pair(&mut b, addr(2));
    let pcm: Vec<u8> = (0..960u32).map(|i| (i * 7 + 3) as u8).collect();
    // nobody asked: nothing is sent
    assert!(!sim.server.audio_wanted());
    assert!(sim.server.audio_packets(1, &pcm).is_empty());
    // only phone A asks
    let ctl = a.audio_ctl_packet(true).unwrap();
    sim.up(&mut a, addr(1), &ctl);
    assert!(sim.server.audio_wanted());
    let out = sim.server.audio_packets(2, &pcm);
    assert_eq!(out.len(), 1);
    assert_eq!(out[0].to, addr(1));
    match a.handle(&out[0].data) {
        Some(ClientEvent::Audio { aseq, frames, pcm: got, .. }) => {
            assert_eq!((aseq, frames as usize), (2, 240));
            assert_eq!(got, pcm, "audio must arrive bit-exact");
        }
        other => panic!("expected audio, got {other:?}"),
    }
    // A stops: silence again
    let stop = a.audio_ctl_packet(false).unwrap();
    sim.up(&mut a, addr(1), &stop);
    assert!(sim.server.audio_packets(3, &pcm).is_empty());
}

#[test]
fn owner_can_block_sound_per_phone_and_with_a_master_switch() {
    let mut sim = Sim::new(11, 0.0);
    let (mut a, mut b) = (sim.new_client("A"), sim.new_client("B"));
    sim.pair(&mut a, addr(1));
    sim.pair(&mut b, addr(2));
    for (c, n) in [(&mut a, 1u16), (&mut b, 2)] {
        let ctl = c.audio_ctl_packet(true).unwrap();
        sim.up(c, addr(n), &ctl);
    }
    let pcm = vec![1u8; 960];
    assert_eq!(sim.server.audio_packets(1, &pcm).len(), 2, "both phones asked and are allowed by default");
    // owner blocks phone A only
    let pk_a = sim.server.sessions().into_iter().find(|s| s.name == "A").unwrap().pubkey;
    sim.server.set_device_audio(&pk_a, false);
    let out = sim.server.audio_packets(2, &pcm);
    assert_eq!(out.len(), 1);
    assert_eq!(out[0].to, addr(2));
    let info = sim.server.sessions();
    assert!(!info.iter().find(|s| s.name == "A").unwrap().audio_streaming);
    assert!(info.iter().find(|s| s.name == "B").unwrap().audio_streaming);
    // master switch off: nobody gets anything and capture is told nobody is listening
    sim.server.cfg.audio_to_phones = false;
    assert!(sim.server.audio_packets(3, &pcm).is_empty());
    assert!(!sim.server.audio_wanted());
    // back on, A re-allowed: both again
    sim.server.cfg.audio_to_phones = true;
    sim.server.set_device_audio(&pk_a, true);
    assert_eq!(sim.server.audio_packets(4, &pcm).len(), 2);
}

#[test]
fn phones_only_mutes_the_pc_only_while_a_phone_listens() {
    let mut sim = Sim::new(12, 0.0);
    let mut a = sim.new_client("A");
    sim.pair(&mut a, addr(1));
    sim.server.cfg.audio_mute_pc = true;
    assert!(!sim.server.audio_mute_pc_now(), "nobody listening: the PC must stay as it is");
    let ctl = a.audio_ctl_packet(true).unwrap();
    sim.up(&mut a, addr(1), &ctl);
    assert!(sim.server.audio_mute_pc_now(), "a phone listens in phones-only mode: mute the PC");
    sim.server.cfg.audio_mute_pc = false;
    assert!(!sim.server.audio_mute_pc_now(), "PC + phones: never mute");
    sim.server.cfg.audio_mute_pc = true;
    let pk = sim.server.sessions()[0].pubkey.clone();
    sim.server.set_device_audio(&pk, false);
    assert!(!sim.server.audio_mute_pc_now(), "a blocked phone must not silence the PC");
}
