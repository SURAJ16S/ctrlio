//! Reference client protocol logic. Used by the integration tests and as the spec the
//! Android app must match (same framing, same key derivation).
use crate::crypto::{self, Key, ReplayWindow};
use crate::proto::*;
use rand::{rngs::OsRng, RngCore};
use x25519_dalek::{PublicKey, StaticSecret};

#[derive(Debug, PartialEq, Eq)]
pub enum ClientEvent {
    Accepted { slot: u8, allow_text: bool },
    Rejected(u8),
    StateAck { state_seq: u32, text_ack: u16 },
    Pong { ts: u32, max_players: u8, players: u16 },
    Rumble { large: u8, small: u8, ms: u16 },
    Audio { aseq: u32, ts_ms: u32, frames: u16, pcm: Vec<u8> },
}

pub struct Client {
    secret: StaticSecret,
    server_pub: PublicKey,
    name: String,
    nonce: [u8; 16],
    eph: Option<StaticSecret>,
    keys: Option<(Key, Key)>, // (tx = c2s, rx = s2c)
    session_id: u32,
    tx_seq: u64,
    replay: ReplayWindow,
    next_state_seq: u32,
}

impl Client {
    pub fn new(secret: StaticSecret, server_pub: [u8; 32], name: &str) -> Client {
        Client {
            secret,
            server_pub: PublicKey::from(server_pub),
            name: name.to_string(),
            nonce: [0; 16],
            eph: None,
            keys: None,
            session_id: 0,
            tx_seq: 1,
            replay: ReplayWindow::default(),
            next_state_seq: 1,
        }
    }

    pub fn public_key(&self) -> [u8; 32] {
        *PublicKey::from(&self.secret).as_bytes()
    }

    pub fn discover() -> Vec<u8> {
        crypto::plain(MsgType::Discover as u8, 0, 0, &[0u8; DISCOVER_MIN_PAYLOAD])
    }

    /// Build a HELLO. `pairing_code = Some(..)` pairs a new device; `None` resumes a trusted one.
    pub fn hello(&mut self, pairing_code: Option<&str>) -> Vec<u8> {
        OsRng.fill_bytes(&mut self.nonce);
        let eph = StaticSecret::random_from_rng(OsRng);
        let cs = self.public_key();
        let ce = *PublicKey::from(&eph).as_bytes();
        let flags = pairing_code.is_some() as u8;
        let mut t = b"glp1-hello".to_vec();
        t.extend_from_slice(&cs);
        t.extend_from_slice(&ce);
        t.extend_from_slice(&self.nonce);
        t.push(flags);
        let ss2 = self.secret.diffie_hellman(&self.server_pub);
        let proof = crypto::hello_proof(ss2.as_bytes(), pairing_code, &self.nonce, &t);
        let mut p = Vec::new();
        p.extend_from_slice(&cs);
        p.extend_from_slice(&ce);
        p.extend_from_slice(&self.nonce);
        p.push(flags);
        p.extend_from_slice(&proof);
        p.push(self.name.len().min(MAX_NAME) as u8);
        p.extend_from_slice(&self.name.as_bytes()[..self.name.len().min(MAX_NAME)]);
        self.eph = Some(eph);
        self.keys = None;
        self.tx_seq = 1; // new session => new keys => counters restart
        self.replay = ReplayWindow::default();
        crypto::plain(MsgType::Hello as u8, 0, 1, &p)
    }

    pub fn is_connected(&self) -> bool {
        self.keys.is_some()
    }

    pub fn handle(&mut self, data: &[u8]) -> Option<ClientEvent> {
        let h = Header::parse(data)?;
        match MsgType::from_u8(h.typ)? {
            MsgType::Reject => data.get(HEADER_LEN).map(|r| ClientEvent::Rejected(*r)),
            MsgType::Accept => {
                let eph = self.eph.as_ref()?;
                let ss1 = eph.diffie_hellman(&self.server_pub);
                let ss2 = self.secret.diffie_hellman(&self.server_pub);
                let k = crypto::derive_session_keys(ss1.as_bytes(), ss2.as_bytes(), &self.nonce, h.session_id);
                let (_, pl) = crypto::open(data, &k.s2c)?;
                if !self.replay.check(h.seq) {
                    return None;
                }
                self.replay.mark(h.seq);
                self.keys = Some((k.c2s, k.s2c));
                self.session_id = h.session_id;
                Some(ClientEvent::Accepted { slot: *pl.first()?, allow_text: pl.get(1).map_or(false, |f| f & 1 == 1) })
            }
            t => {
                let (_, rx) = self.keys.as_ref().map(|k| (k.0, k.1))?;
                if h.session_id != self.session_id || !self.replay.check(h.seq) {
                    return None;
                }
                let (_, pl) = crypto::open(data, &rx)?;
                self.replay.mark(h.seq);
                let mut r = Reader::new(&pl);
                match t {
                    MsgType::StateAck => Some(ClientEvent::StateAck { state_seq: r.u32()?, text_ack: r.u16()? }),
                    MsgType::Pong => {
                        let ts = r.u32()?;
                        Some(ClientEvent::Pong { ts, max_players: r.u8().unwrap_or(0), players: r.u16().unwrap_or(0) })
                    }
                    MsgType::Rumble => Some(ClientEvent::Rumble { large: r.u8()?, small: r.u8()?, ms: r.u16()? }),
                    MsgType::AudioData => {
                        let (aseq, ts_ms, frames) = (r.u32()?, r.u32()?, r.u16()?);
                        Some(ClientEvent::Audio { aseq, ts_ms, frames, pcm: r.rest().to_vec() })
                    }
                    _ => None,
                }
            }
        }
    }

    fn send(&mut self, typ: MsgType, payload: &[u8]) -> Option<Vec<u8>> {
        let (tx, _) = self.keys?;
        let seq = self.tx_seq;
        self.tx_seq += 1;
        Some(crypto::seal(typ as u8, self.session_id, seq, &tx, payload))
    }

    /// Give a snapshot its sequence number. Send the *same* snapshot several times by calling
    /// `state_packet` repeatedly; each copy gets a fresh packet seq but the same `state_seq`.
    pub fn stamp(&mut self, mut st: State) -> State {
        st.state_seq = self.next_state_seq;
        self.next_state_seq = self.next_state_seq.wrapping_add(1);
        st
    }
    pub fn state_packet(&mut self, st: &State) -> Option<Vec<u8>> {
        self.send(MsgType::State, &st.encode())
    }
    pub fn ping_packet(&mut self, ts: u32) -> Option<Vec<u8>> {
        self.send(MsgType::Ping, &ts.to_le_bytes())
    }
    pub fn text_packet(&mut self, id: u16, text: &str) -> Option<Vec<u8>> {
        let mut p = id.to_le_bytes().to_vec();
        p.extend_from_slice(text.as_bytes());
        self.send(MsgType::Text, &p)
    }
    /// Ask the PC to start (`on`) or stop sending its audio to this phone.
    pub fn audio_ctl_packet(&mut self, on: bool) -> Option<Vec<u8>> {
        self.send(MsgType::AudioCtl, &[on as u8, AUDIO_FMT_PCM16_48K_STEREO])
    }
    pub fn bye_packet(&mut self) -> Option<Vec<u8>> {
        self.send(MsgType::Bye, &[])
    }
}
