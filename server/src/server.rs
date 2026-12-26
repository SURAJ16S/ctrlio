//! Server state machine. No sockets and no clocks inside: callers pass datagrams and `now_ms`,
//! and get back datagrams to send. This keeps the stuck-input guarantees unit-testable.
use crate::backend::{InputBackend, PadState};
use crate::crypto::{self, ReplayWindow};
use crate::proto::*;
use rand::{rngs::OsRng, Rng, RngCore};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::net::{IpAddr, SocketAddr};
use std::path::PathBuf;
use x25519_dalek::{PublicKey, StaticSecret};

#[derive(Clone, Debug)]
pub struct Config {
    pub name: String,
    pub port: u16,
    pub max_devices: usize,
    /// No valid packet for this long => release every input of the session.
    pub watchdog_ms: u64,
    /// No valid packet for this long => close the session.
    pub dead_ms: u64,
    pub pairing_ttl_ms: u64,
    /// Master switch: send PC audio to phones that ask for it (each phone also needs its own permission).
    pub audio_to_phones: bool,
    /// "Phones only": silence the PC's own output while at least one phone is receiving its audio.
    pub audio_mute_pc: bool,
}
impl Default for Config {
    fn default() -> Self {
        Config { name: "PC".into(), port: 47615, max_devices: 4, watchdog_ms: 400, dead_ms: 5000, pairing_ttl_ms: 120_000, audio_to_phones: true, audio_mute_pc: false }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq, Eq)]
pub struct TrustedDevice {
    pub name: String,
    /// hex of the client's long-term X25519 public key
    pub pubkey: String,
    /// Allow this device to type text (TEXT messages). Off by default.
    #[serde(default)]
    pub allow_text: bool,
    /// Allow this device to receive the PC's audio. On by default; the owner can switch it off per phone.
    #[serde(default = "yes")]
    pub allow_audio: bool,
}

fn yes() -> bool {
    true
}

/// Persistent identity + trusted device list. `dir = None` keeps everything in memory.
pub struct Store {
    dir: Option<PathBuf>,
    pub secret: StaticSecret,
    pub devices: Vec<TrustedDevice>,
}

impl Store {
    pub fn in_memory() -> Store {
        Store { dir: None, secret: StaticSecret::random_from_rng(OsRng), devices: vec![] }
    }
    pub fn open(dir: PathBuf) -> std::io::Result<Store> {
        std::fs::create_dir_all(&dir)?;
        let kp = dir.join("identity.key");
        let secret = match std::fs::read(&kp) {
            Ok(b) if b.len() == 32 => StaticSecret::from(<[u8; 32]>::try_from(&b[..]).unwrap()),
            _ => {
                let s = StaticSecret::random_from_rng(OsRng);
                std::fs::write(&kp, s.to_bytes())?;
                s
            }
        };
        let devices = std::fs::read_to_string(dir.join("trusted.json"))
            .ok()
            .and_then(|t| serde_json::from_str(&t).ok())
            .unwrap_or_default();
        Ok(Store { dir: Some(dir), secret, devices })
    }
    fn save(&self) {
        if let Some(d) = &self.dir {
            if let Ok(t) = serde_json::to_string_pretty(&self.devices) {
                let _ = std::fs::write(d.join("trusted.json"), t);
            }
        }
    }
    pub fn find(&self, pk: &[u8; 32]) -> Option<&TrustedDevice> {
        let h = hex::encode(pk);
        self.devices.iter().find(|d| d.pubkey == h)
    }
    pub fn add(&mut self, name: &str, pk: &[u8; 32]) {
        let h = hex::encode(pk);
        if let Some(d) = self.devices.iter_mut().find(|d| d.pubkey == h) {
            d.name = name.to_string();
        } else {
            self.devices.push(TrustedDevice { name: name.to_string(), pubkey: h, allow_text: false, allow_audio: true });
        }
        self.save();
    }
    pub fn revoke(&mut self, pubkey_hex: &str) {
        self.devices.retain(|d| d.pubkey != pubkey_hex);
        self.save();
    }
    pub fn set_allow_audio(&mut self, pubkey_hex: &str, allow: bool) {
        if let Some(d) = self.devices.iter_mut().find(|d| d.pubkey == pubkey_hex) {
            d.allow_audio = allow;
        }
        self.save();
    }
    pub fn set_allow_text(&mut self, pubkey_hex: &str, allow: bool) {
        if let Some(d) = self.devices.iter_mut().find(|d| d.pubkey == pubkey_hex) {
            d.allow_text = allow;
        }
        self.save();
    }
}

pub struct Outgoing {
    pub to: SocketAddr,
    pub data: Vec<u8>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum ServerEvent {
    Paired { name: String },
    Connected { name: String, slot: u8 },
    /// Watchdog fired: all inputs of the session were released.
    Released { name: String },
    Disconnected { name: String, reason: &'static str },
    Rejected { reason: u8 },
}

#[derive(Clone, Debug)]
pub struct SessionInfo {
    pub id: u32,
    pub name: String,
    pub pubkey: String,
    pub slot: u8,
    pub addr: SocketAddr,
    pub last_rx_ms: u64,
    pub released: bool,
    /// Panic-released: the device's input is ignored until it lets go of everything.
    pub muted: bool,
    /// What this device is holding right now (for the GUI "held inputs" view).
    pub pad: PadState,
    pub keys: Vec<u16>,
    pub mouse_buttons: u8,
    /// Estimated packet loss since the session started, from gaps in the packet counter.
    pub loss_pct: f32,
    pub states_applied: u64,
    /// This phone may receive PC audio (owner permission).
    pub allow_audio: bool,
    /// PC audio is being sent to this phone right now.
    pub audio_streaming: bool,
}

#[derive(Default)]
struct Applied {
    pad: PadState,
    keys: Vec<u16>,
    buttons: u8,
    /// The reserved "highlight" key is currently held (so one press toggles once).
    hl_down: bool,
}

struct Session {
    id: u32,
    addr: SocketAddr,
    pubkey: [u8; 32],
    name: String,
    slot: u8,
    allow_text: bool,
    allow_audio: bool,
    key_rx: crypto::Key,
    key_tx: crypto::Key,
    replay: ReplayWindow,
    tx_seq: u64,
    last_rx_ms: u64,
    last_state_seq: Option<u32>,
    applied: Applied,
    /// true while inputs are force-released by the watchdog
    released: bool,
    /// Set by the panic button (`release_all`). Snapshots are ignored until one arrives with
    /// nothing held, otherwise a phone still holding a button would re-press it 20 ms later.
    muted: bool,
    last_text_id: Option<u16>,
    rx_count: u64,
    max_seq: u64,
    states_applied: u64,
    /// PC audio is streamed to this phone; value = time of its last AUDIO_CTL (ms). Lapses after 4 s without a repeat.
    audio_ctl_ms: Option<u64>,
}

impl Session {
    fn send(&mut self, typ: MsgType, payload: &[u8]) -> Outgoing {
        let seq = self.tx_seq;
        self.tx_seq += 1;
        Outgoing { to: self.addr, data: crypto::seal(typ as u8, self.id, seq, &self.key_tx, payload) }
    }
}

/// Reference counts so two devices holding the same key/button don't release each other.
#[derive(Default)]
struct Hub {
    keys: HashMap<u16, u32>,
    buttons: [u32; 5],
    /// The pointer highlight circle is showing.
    highlight: bool,
}
impl Hub {
    fn key(&mut self, b: &mut dyn InputBackend, code: u16, down: bool) {
        let c = self.keys.entry(code).or_insert(0);
        if down {
            *c += 1;
            if *c == 1 {
                b.key(code, true);
            }
        } else if *c > 0 {
            *c -= 1;
            if *c == 0 {
                self.keys.remove(&code);
                b.key(code, false);
            }
        }
    }
    fn button(&mut self, b: &mut dyn InputBackend, idx: u8, down: bool) {
        let c = &mut self.buttons[idx as usize];
        if down {
            *c += 1;
            if *c == 1 {
                b.mouse_button(idx, true);
            }
        } else if *c > 0 {
            *c -= 1;
            if *c == 0 {
                b.mouse_button(idx, false);
            }
        }
    }
}

struct Pairing {
    code: String,
    expires_ms: u64,
    failures: u8,
}

pub struct Server {
    pub cfg: Config,
    pub store: Store,
    backend: Box<dyn InputBackend>,
    public: PublicKey,
    sessions: HashMap<u32, Session>,
    pairing: Option<Pairing>,
    limiter: HashMap<IpAddr, (u64, u32)>,
    hub: Hub,
    events: Vec<ServerEvent>,
    started: std::time::Instant,
}

const UNAUTH_PER_SEC: u32 = 5;
const MAX_TEXT: usize = 400;

impl Server {
    pub fn new(cfg: Config, store: Store, backend: Box<dyn InputBackend>) -> Server {
        let public = PublicKey::from(&store.secret);
        Server { cfg, store, backend, public, sessions: HashMap::new(), pairing: None, limiter: HashMap::new(), hub: Hub::default(), events: vec![], started: std::time::Instant::now() }
    }

    /// Milliseconds since this server object was created: the clock the UDP loop and GUI share.
    pub fn elapsed_ms(&self) -> u64 {
        self.started.elapsed().as_millis() as u64
    }

    /// (code, milliseconds left) while a pairing window is open.
    pub fn pairing_info(&self, now_ms: u64) -> Option<(String, u64)> {
        self.pairing.as_ref().filter(|p| now_ms < p.expires_ms).map(|p| (p.code.clone(), p.expires_ms - now_ms))
    }

    /// Remove a trusted device and disconnect it now.
    pub fn revoke_device(&mut self, pubkey_hex: &str) {
        self.store.revoke(pubkey_hex);
        let ids: Vec<u32> = self.sessions.values().filter(|s| hex::encode(s.pubkey) == pubkey_hex).map(|s| s.id).collect();
        for id in ids {
            self.kick(id, "revoked");
        }
    }

    /// Toggle TEXT typing for a device; applies to a live session immediately.
    pub fn set_device_text(&mut self, pubkey_hex: &str, allow: bool) {
        self.store.set_allow_text(pubkey_hex, allow);
        for s in self.sessions.values_mut().filter(|s| hex::encode(s.pubkey) == pubkey_hex) {
            s.allow_text = allow;
        }
    }

    /// Let a device receive (or not) the PC's audio; applies to a live session immediately.
    pub fn set_device_audio(&mut self, pubkey_hex: &str, allow: bool) {
        self.store.set_allow_audio(pubkey_hex, allow);
        for s in self.sessions.values_mut().filter(|s| hex::encode(s.pubkey) == pubkey_hex) {
            s.allow_audio = allow;
        }
    }

    pub fn public_key(&self) -> [u8; 32] {
        *self.public.as_bytes()
    }

    /// Start a pairing window and return the 6-digit code to show the user.
    pub fn start_pairing(&mut self, now_ms: u64) -> String {
        let code = format!("{:06}", OsRng.gen_range(0..1_000_000u32));
        self.pairing = Some(Pairing { code: code.clone(), expires_ms: now_ms + self.cfg.pairing_ttl_ms, failures: 0 });
        code
    }
    pub fn stop_pairing(&mut self) {
        self.pairing = None;
    }
    pub fn pairing_active(&self, now_ms: u64) -> bool {
        self.pairing.as_ref().map_or(false, |p| now_ms < p.expires_ms)
    }

    pub fn drain_events(&mut self) -> Vec<ServerEvent> {
        std::mem::take(&mut self.events)
    }

    pub fn sessions(&self) -> Vec<SessionInfo> {
        self.sessions
            .values()
            .map(|s| SessionInfo {
                id: s.id,
                name: s.name.clone(),
                pubkey: hex::encode(s.pubkey),
                slot: s.slot,
                addr: s.addr,
                last_rx_ms: s.last_rx_ms,
                released: s.released,
                muted: s.muted,
                pad: s.applied.pad,
                keys: s.applied.keys.clone(),
                mouse_buttons: s.applied.buttons,
                loss_pct: if s.max_seq == 0 { 0.0 } else { (100.0 * (1.0 - s.rx_count as f64 / s.max_seq as f64)).max(0.0) as f32 },
                states_applied: s.states_applied,
                allow_audio: s.allow_audio,
                audio_streaming: self.cfg.audio_to_phones && s.allow_audio && s.audio_ctl_ms.map_or(false, |t| self.elapsed_ms().saturating_sub(t) < 4000),
            })
            .collect()
    }

    /// Panic button: release every input of every session (sessions stay connected).
    pub fn release_all(&mut self) {
        if self.hub.highlight {
            self.hub.highlight = false;
            self.backend.highlight(false);
        }
        for s in self.sessions.values_mut() {
            release_inputs(&mut self.hub, self.backend.as_mut(), s);
            s.released = true;
            s.muted = true;
        }
    }

    /// Disconnect one session (e.g. revoked in the GUI). Releases its inputs.
    pub fn kick(&mut self, id: u32, reason: &'static str) {
        if let Some(mut s) = self.sessions.remove(&id) {
            self.close(&mut s, reason);
        }
    }

    fn close(&mut self, s: &mut Session, reason: &'static str) {
        release_inputs(&mut self.hub, self.backend.as_mut(), s);
        self.backend.pad_remove(s.slot);
        self.events.push(ServerEvent::Disconnected { name: s.name.clone(), reason });
    }

    // ---------------------------------------------------------------- periodic

    pub fn tick(&mut self, now_ms: u64) {
        if self.pairing.as_ref().map_or(false, |p| now_ms >= p.expires_ms) {
            self.pairing = None;
        }
        self.limiter.retain(|_, (start, _)| now_ms.saturating_sub(*start) < 10_000);

        let mut dead = vec![];
        for s in self.sessions.values_mut() {
            let idle = now_ms.saturating_sub(s.last_rx_ms);
            if idle >= self.cfg.dead_ms {
                dead.push(s.id);
            } else if idle >= self.cfg.watchdog_ms && !s.released {
                release_inputs(&mut self.hub, self.backend.as_mut(), s);
                s.released = true;
                self.events.push(ServerEvent::Released { name: s.name.clone() });
            }
        }
        for id in dead {
            if let Some(mut s) = self.sessions.remove(&id) {
                self.close(&mut s, "timeout");
            }
        }
    }

    // ---------------------------------------------------------------- packets

    pub fn handle_datagram(&mut self, from: SocketAddr, data: &[u8], now_ms: u64) -> Vec<Outgoing> {
        if data.len() > MAX_DATAGRAM {
            return vec![];
        }
        let Some(h) = Header::parse(data) else { return vec![] };
        let Some(typ) = MsgType::from_u8(h.typ) else { return vec![] };
        if typ.is_plain() {
            if h.version > VERSION && typ == MsgType::Hello {
                return vec![self.reject(from, REJECT_VERSION)];
            }
            if h.version != VERSION || !self.rate_ok(from.ip(), now_ms) {
                return vec![];
            }
            let body = &data[HEADER_LEN..];
            return match typ {
                MsgType::Discover => self.on_discover(from, body),
                MsgType::Hello => self.on_hello(from, body, now_ms),
                _ => vec![], // clients never send ANNOUNCE/REJECT
            };
        }
        if h.version != VERSION {
            return vec![];
        }
        self.on_session_packet(from, data, h, typ, now_ms)
    }

    fn rate_ok(&mut self, ip: IpAddr, now_ms: u64) -> bool {
        let e = self.limiter.entry(ip).or_insert((now_ms, 0));
        if now_ms.saturating_sub(e.0) >= 1000 {
            *e = (now_ms, 0);
        }
        e.1 += 1;
        e.1 <= UNAUTH_PER_SEC
    }

    fn reject(&self, to: SocketAddr, reason: u8) -> Outgoing {
        Outgoing { to, data: crypto::plain(MsgType::Reject as u8, 0, 0, &[reason, VERSION]) }
    }

    fn on_discover(&mut self, from: SocketAddr, body: &[u8]) -> Vec<Outgoing> {
        if body.len() < DISCOVER_MIN_PAYLOAD {
            return vec![]; // would make ANNOUNCE an amplifier
        }
        let name = truncate_name(&self.cfg.name);
        let mut p = Vec::with_capacity(36 + name.len());
        p.extend_from_slice(self.public.as_bytes());
        p.push(self.pairing_active_flag());
        p.extend_from_slice(&self.cfg.port.to_le_bytes());
        p.push(name.len() as u8);
        p.extend_from_slice(name.as_bytes());
        vec![Outgoing { to: from, data: crypto::plain(MsgType::Announce as u8, 0, 0, &p) }]
    }

    fn pairing_active_flag(&self) -> u8 {
        self.pairing.is_some() as u8
    }

    fn on_hello(&mut self, from: SocketAddr, b: &[u8], now_ms: u64) -> Vec<Outgoing> {
        let mut r = Reader::new(b);
        let parsed = (|| {
            let cs: [u8; 32] = r.take(32)?.try_into().ok()?;
            let ce: [u8; 32] = r.take(32)?.try_into().ok()?;
            let nonce: [u8; 16] = r.take(16)?.try_into().ok()?;
            let flags = r.u8()?;
            let proof: [u8; 32] = r.take(32)?.try_into().ok()?;
            let nl = r.u8()? as usize;
            if nl > MAX_NAME {
                return None;
            }
            let name = String::from_utf8_lossy(r.take(nl)?).into_owned();
            Some((cs, ce, nonce, flags, proof, name))
        })();
        let Some((cs, ce, nonce, flags, proof, name)) = parsed else { return vec![] };
        let pairing = flags & 1 == 1;

        let mut transcript = Vec::with_capacity(90);
        transcript.extend_from_slice(b"glp1-hello");
        transcript.extend_from_slice(&cs);
        transcript.extend_from_slice(&ce);
        transcript.extend_from_slice(&nonce);
        transcript.push(flags);

        let ss2 = self.store.secret.diffie_hellman(&PublicKey::from(cs));
        if ss2.as_bytes().iter().all(|&x| x == 0) {
            return vec![]; // low-order point
        }
        let ss1 = self.store.secret.diffie_hellman(&PublicKey::from(ce));

        let allow_text;
        let allow_audio;
        if pairing {
            let Some(p) = self.pairing.as_mut() else {
                self.events.push(ServerEvent::Rejected { reason: REJECT_BAD_CODE });
                return vec![self.reject(from, REJECT_BAD_CODE)];
            };
            if now_ms >= p.expires_ms {
                self.pairing = None;
                return vec![self.reject(from, REJECT_BAD_CODE)];
            }
            if !crypto::verify_hello_proof(ss2.as_bytes(), Some(&p.code), &nonce, &transcript, &proof) {
                p.failures += 1;
                if p.failures >= 5 {
                    self.pairing = None; // burn the code
                }
                self.events.push(ServerEvent::Rejected { reason: REJECT_BAD_CODE });
                return vec![self.reject(from, REJECT_BAD_CODE)];
            }
            self.pairing = None; // single use
            self.store.add(&name, &cs);
            self.events.push(ServerEvent::Paired { name: name.clone() });
            allow_text = false;
            allow_audio = true;
        } else {
            let Some(dev) = self.store.find(&cs) else {
                self.events.push(ServerEvent::Rejected { reason: REJECT_REVOKED });
                return vec![self.reject(from, REJECT_REVOKED)];
            };
            allow_text = dev.allow_text;
            allow_audio = dev.allow_audio;
            if !crypto::verify_hello_proof(ss2.as_bytes(), None, &nonce, &transcript, &proof) {
                return vec![]; // not the key holder: stay silent
            }
        }

        // One session per device: a fresh HELLO replaces the old one (releases its inputs first).
        let old: Vec<u32> = self.sessions.values().filter(|s| s.pubkey == cs).map(|s| s.id).collect();
        for id in old {
            if let Some(mut s) = self.sessions.remove(&id) {
                self.close(&mut s, "replaced");
            }
        }
        if self.sessions.len() >= self.cfg.max_devices {
            self.events.push(ServerEvent::Rejected { reason: REJECT_FULL });
            return vec![self.reject(from, REJECT_FULL)];
        }
        let used: HashSet<u8> = self.sessions.values().map(|s| s.slot).collect();
        let slot = (0..=255u8).find(|s| !used.contains(s)).unwrap_or(0);
        let mut id = OsRng.next_u32();
        while id == 0 || self.sessions.contains_key(&id) {
            id = OsRng.next_u32();
        }
        let keys = crypto::derive_session_keys(ss1.as_bytes(), ss2.as_bytes(), &nonce, id);
        let mut s = Session {
            id,
            addr: from,
            pubkey: cs,
            name: truncate_name(&name),
            slot,
            allow_text,
            allow_audio,
            key_rx: keys.c2s,
            key_tx: keys.s2c,
            replay: ReplayWindow::default(),
            tx_seq: 1,
            last_rx_ms: now_ms,
            last_state_seq: None,
            applied: Applied::default(),
            released: false,
            muted: false,
            last_text_id: None,
            rx_count: 0,
            max_seq: 0,
            states_applied: 0,
            audio_ctl_ms: None,
        };
        let mut p = vec![slot, allow_text as u8]; // flags bit 0: this phone may type text
        p.extend_from_slice(&(self.cfg.watchdog_ms as u16).to_le_bytes());
        p.extend_from_slice(&(self.cfg.dead_ms as u16).to_le_bytes());
        let out = s.send(MsgType::Accept, &p);
        self.events.push(ServerEvent::Connected { name: s.name.clone(), slot });
        self.sessions.insert(id, s);
        vec![out]
    }

    fn on_session_packet(&mut self, from: SocketAddr, data: &[u8], h: Header, typ: MsgType, now_ms: u64) -> Vec<Outgoing> {
        // Who is playing, for the phones' player badge: a bit per occupied slot (slots 0..15).
        let roster: u16 = self.sessions.values().fold(0, |m, x| m | 1u16.checked_shl(x.slot as u32).unwrap_or(0));
        let max_players = self.cfg.max_devices.min(16) as u8;
        let Some(s) = self.sessions.get_mut(&h.session_id) else { return vec![] };
        if !s.replay.check(h.seq) {
            return vec![];
        }
        let Some((_, payload)) = crypto::open(data, &s.key_rx) else { return vec![] };
        s.replay.mark(h.seq);
        s.rx_count += 1;
        s.max_seq = s.max_seq.max(h.seq);
        s.last_rx_ms = now_ms;
        s.addr = from; // authenticated, so following the phone across Wi-Fi roaming is safe

        match typ {
            MsgType::State => {
                let Some(st) = State::decode(&payload) else { return vec![] };
                let newer = s.last_state_seq.map_or(true, |l| seq_newer(st.state_seq, l));
                if newer {
                    s.last_state_seq = Some(st.state_seq);
                    if s.muted && is_idle(&st) {
                        s.muted = false; // the phone let go of everything: resume normally
                    }
                    if !s.muted {
                        s.released = false;
                        s.states_applied += 1;
                        apply_state(&mut self.hub, self.backend.as_mut(), s, &st);
                    }
                }
                let last = s.last_state_seq.unwrap_or(0);
                let mut ack = last.to_le_bytes().to_vec();
                ack.extend_from_slice(&s.last_text_id.unwrap_or(0xFFFF).to_le_bytes());
                vec![s.send(MsgType::StateAck, &ack)]
            }
            MsgType::Ping => {
                let ts = payload.get(..4).map(<[u8]>::to_vec).unwrap_or_default();
                if ts.len() == 4 {
                    // PONG = echoed timestamp | max players u8 | occupied-slots bitmask u16 (older phones ignore the extra bytes)
                    let mut p = ts;
                    p.push(max_players);
                    p.extend_from_slice(&roster.to_le_bytes());
                    vec![s.send(MsgType::Pong, &p)]
                } else {
                    vec![]
                }
            }
            MsgType::Pong => vec![],
            MsgType::Text => {
                let mut r = Reader::new(&payload);
                if let (Some(id), true) = (r.u16(), s.allow_text) {
                    if s.last_text_id != Some(id) {
                        let t = r.rest();
                        if t.len() <= MAX_TEXT {
                            if let Ok(t) = std::str::from_utf8(t) {
                                self.backend.type_text(t);
                            }
                        }
                        s.last_text_id = Some(id);
                    }
                }
                let mut ack = s.last_state_seq.unwrap_or(0).to_le_bytes().to_vec();
                ack.extend_from_slice(&s.last_text_id.unwrap_or(0xFFFF).to_le_bytes());
                vec![s.send(MsgType::StateAck, &ack)]
            }
            MsgType::AudioCtl => {
                s.audio_ctl_ms = if payload.first() == Some(&1) && payload.get(1) == Some(&AUDIO_FMT_PCM16_48K_STEREO) { Some(now_ms) } else { None };
                vec![]
            }
            MsgType::Bye => {
                let id = s.id;
                if let Some(mut s) = self.sessions.remove(&id) {
                    self.close(&mut s, "bye");
                }
                vec![]
            }
            _ => vec![],
        }
    }

    /// True while at least one phone wants PC audio (its request is repeated every second).
    pub fn audio_wanted(&self) -> bool {
        let now = self.elapsed_ms();
        self.cfg.audio_to_phones && self.sessions.values().any(|s| s.allow_audio && s.audio_ctl_ms.map_or(false, |t| now.saturating_sub(t) < 4000))
    }

    /// The PC output should be silent right now: the owner chose "phones only" and a phone is listening.
    pub fn audio_mute_pc_now(&self) -> bool {
        self.cfg.audio_mute_pc && self.audio_wanted()
    }

    /// Encrypt one slice of captured audio (stereo PCM16) for every phone that asked for it.
    pub fn audio_packets(&mut self, aseq: u32, pcm: &[u8]) -> Vec<Outgoing> {
        let now = self.elapsed_ms();
        let mut p = Vec::with_capacity(10 + pcm.len());
        p.extend_from_slice(&aseq.to_le_bytes());
        p.extend_from_slice(&(now as u32).to_le_bytes());
        p.extend_from_slice(&((pcm.len() / 4) as u16).to_le_bytes());
        p.extend_from_slice(pcm);
        if !self.cfg.audio_to_phones {
            return vec![];
        }
        self.sessions
            .values_mut()
            .filter(|s| s.allow_audio && s.audio_ctl_ms.map_or(false, |t| now.saturating_sub(t) < 4000))
            .map(|s| s.send(MsgType::AudioData, &p))
            .collect()
    }

    /// Build a RUMBLE packet for a session slot (call from the pad's force-feedback callback).
    pub fn rumble(&mut self, slot: u8, large: u8, small: u8, ms: u16) -> Vec<Outgoing> {
        let mut p = vec![large, small];
        p.extend_from_slice(&ms.to_le_bytes());
        self.sessions.values_mut().filter(|s| s.slot == slot).map(|s| s.send(MsgType::Rumble, &p)).collect()
    }
}

fn truncate_name(n: &str) -> String {
    let mut s = String::new();
    for c in n.chars() {
        if s.len() + c.len_utf8() > MAX_NAME {
            break;
        }
        s.push(c);
    }
    s
}

/// Nothing held (sticks within a loose centre zone count as idle).
fn is_idle(st: &State) -> bool {
    st.pad_buttons == 0
        && st.lt == 0
        && st.rt == 0
        && st.keys.is_empty()
        && st.mouse_buttons == 0
        && [st.lx, st.ly, st.rx, st.ry].iter().all(|v| v.unsigned_abs() < 8000)
}

/// Reserved key code that toggles the pointer highlight (F20 is never sent to Windows).
pub const HID_HIGHLIGHT: u16 = 0x6F;

fn valid_hid(k: u16) -> bool {
    (0x04..=0xE7).contains(&k)
}

/// Make the PC match the snapshot: diff against what this session has applied.
fn apply_state(hub: &mut Hub, b: &mut dyn InputBackend, s: &mut Session, st: &State) {
    let want_pad = st.mode != MODE_KBM;
    let want_kbm = st.mode != MODE_PAD;

    let pad = if want_pad {
        PadState { buttons: st.pad_buttons as u16, lt: st.lt, rt: st.rt, lx: st.lx, ly: st.ly, rx: st.rx, ry: st.ry }
    } else {
        PadState::default()
    };
    if pad != s.applied.pad {
        b.pad_update(s.slot, &pad);
        s.applied.pad = pad;
    }

    let mut want: Vec<u16> = vec![];
    if want_kbm {
        for &k in &st.keys {
            if valid_hid(k) && !want.contains(&k) {
                want.push(k);
            }
        }
    }
    // HID usage 0x6F (F20) is reserved: it never reaches Windows. Each press toggles the pointer highlight circle.
    let hl = want.contains(&HID_HIGHLIGHT);
    want.retain(|&k| k != HID_HIGHLIGHT);
    if hl && !s.applied.hl_down {
        hub.highlight = !hub.highlight;
        b.highlight(hub.highlight);
    }
    s.applied.hl_down = hl;
    // Order matters for shortcuts: modifiers go down before the other keys and come up after them,
    // otherwise Ctrl+A arrives as "A, then Ctrl" and the PC never sees the chord.
    let is_mod = |k: u16| (0xE0..=0xE7).contains(&k);
    let mut ups: Vec<u16> = s.applied.keys.iter().copied().filter(|k| !want.contains(k)).collect();
    ups.sort_by_key(|&k| is_mod(k)); // non-modifiers first
    for k in ups {
        hub.key(b, k, false);
    }
    let mut downs: Vec<u16> = want.iter().copied().filter(|k| !s.applied.keys.contains(k)).collect();
    downs.sort_by_key(|&k| !is_mod(k)); // modifiers first (stable)
    for k in downs {
        hub.key(b, k, true);
    }
    s.applied.keys = want;

    let want_btn = if want_kbm { st.mouse_buttons & 0x1F } else { 0 };
    for i in 0..5u8 {
        let (was, is) = (s.applied.buttons >> i & 1 == 1, want_btn >> i & 1 == 1);
        if was != is {
            hub.button(b, i, is);
        }
    }
    s.applied.buttons = want_btn;

    if want_kbm {
        let c = |v: i16| v.clamp(-MAX_MOUSE_DELTA, MAX_MOUSE_DELTA);
        if st.mouse_dx != 0 || st.mouse_dy != 0 {
            b.mouse_move(c(st.mouse_dx), c(st.mouse_dy));
        }
        if st.wheel_v != 0 || st.wheel_h != 0 {
            b.wheel(st.wheel_v, st.wheel_h);
        }
    }
}

/// Neutral pad, all keys and buttons up (respecting other devices' holds).
fn release_inputs(hub: &mut Hub, b: &mut dyn InputBackend, s: &mut Session) {
    if s.applied.pad != PadState::default() {
        b.pad_update(s.slot, &PadState::default());
        s.applied.pad = PadState::default();
    }
    for k in std::mem::take(&mut s.applied.keys) {
        hub.key(b, k, false);
    }
    for i in 0..5u8 {
        if s.applied.buttons >> i & 1 == 1 {
            hub.button(b, i, false);
        }
    }
    s.applied.buttons = 0;
}
