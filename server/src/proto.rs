//! Wire format: header, message types, STATE payload. Every decoder is bounds-checked.

pub const MAGIC: u16 = 0x474C;
pub const VERSION: u8 = 1;
pub const HEADER_LEN: usize = 16;
pub const TAG_LEN: usize = 16;
pub const MAX_DATAGRAM: usize = 512;
/// AUDIO_CTL format byte: signed 16-bit little-endian PCM, 2 channels, 48 000 Hz (lossless "CD quality").
pub const AUDIO_FMT_PCM16_48K_STEREO: u8 = 1;
/// PCM frames (per channel) in one AUDIO_DATA packet: 240 = 5 ms.
pub const AUDIO_FRAMES_PER_PACKET: usize = 240;
pub const MAX_KEYS: usize = 24;
pub const MAX_MOUSE_DELTA: i16 = 2000;
pub const MAX_NAME: usize = 32;
/// DISCOVER must be at least this long so ANNOUNCE can never be larger (no amplification).
pub const DISCOVER_MIN_PAYLOAD: usize = 80;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum MsgType {
    Discover = 0x01,
    Announce = 0x02,
    Hello = 0x03,
    Accept = 0x04,
    Reject = 0x05,
    State = 0x10,
    StateAck = 0x11,
    Ping = 0x20,
    Pong = 0x21,
    Rumble = 0x30,
    Text = 0x31,
    /// phone -> PC: start/stop sending PC audio to this phone (repeated every second while wanted)
    AudioCtl = 0x50,
    /// PC -> phone: a slice of PC audio (PCM16 stereo 48 kHz)
    AudioData = 0x51,
    Bye = 0x40,
}

impl MsgType {
    pub fn from_u8(v: u8) -> Option<Self> {
        use MsgType::*;
        Some(match v {
            0x01 => Discover,
            0x02 => Announce,
            0x03 => Hello,
            0x04 => Accept,
            0x05 => Reject,
            0x10 => State,
            0x11 => StateAck,
            0x20 => Ping,
            0x21 => Pong,
            0x30 => Rumble,
            0x31 => Text,
            0x50 => AudioCtl,
            0x51 => AudioData,
            0x40 => Bye,
            _ => return None,
        })
    }
    /// Types carried without encryption/tag.
    pub fn is_plain(self) -> bool {
        matches!(self, MsgType::Discover | MsgType::Announce | MsgType::Hello | MsgType::Reject)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Header {
    pub version: u8,
    pub typ: u8,
    pub session_id: u32,
    pub seq: u64,
}

impl Header {
    pub fn to_bytes(&self) -> [u8; HEADER_LEN] {
        let mut b = [0u8; HEADER_LEN];
        b[0..2].copy_from_slice(&MAGIC.to_le_bytes());
        b[2] = self.version;
        b[3] = self.typ;
        b[4..8].copy_from_slice(&self.session_id.to_le_bytes());
        b[8..16].copy_from_slice(&self.seq.to_le_bytes());
        b
    }
    pub fn parse(d: &[u8]) -> Option<Header> {
        if d.len() < HEADER_LEN || u16::from_le_bytes([d[0], d[1]]) != MAGIC {
            return None;
        }
        Some(Header {
            version: d[2],
            typ: d[3],
            session_id: u32::from_le_bytes(d[4..8].try_into().ok()?),
            seq: u64::from_le_bytes(d[8..16].try_into().ok()?),
        })
    }
}

/// Bounds-checked little-endian reader.
pub struct Reader<'a> {
    d: &'a [u8],
    p: usize,
}
impl<'a> Reader<'a> {
    pub fn new(d: &'a [u8]) -> Self {
        Reader { d, p: 0 }
    }
    pub fn take(&mut self, n: usize) -> Option<&'a [u8]> {
        let end = self.p.checked_add(n)?;
        let s = self.d.get(self.p..end)?;
        self.p = end;
        Some(s)
    }
    pub fn u8(&mut self) -> Option<u8> {
        Some(self.take(1)?[0])
    }
    pub fn i8(&mut self) -> Option<i8> {
        Some(self.u8()? as i8)
    }
    pub fn u16(&mut self) -> Option<u16> {
        Some(u16::from_le_bytes(self.take(2)?.try_into().ok()?))
    }
    pub fn i16(&mut self) -> Option<i16> {
        Some(self.u16()? as i16)
    }
    pub fn u32(&mut self) -> Option<u32> {
        Some(u32::from_le_bytes(self.take(4)?.try_into().ok()?))
    }
    pub fn rest(&self) -> &'a [u8] {
        &self.d[self.p..]
    }
}

pub const MODE_PAD: u8 = 0;
pub const MODE_KBM: u8 = 1;
pub const MODE_BOTH: u8 = 2;

/// Full input snapshot (PROTOCOL.md section 6). pad_buttons bits equal the XInput mask.
#[derive(Clone, Debug, PartialEq, Eq, Default)]
pub struct State {
    pub state_seq: u32,
    pub client_ms: u32,
    pub mode: u8,
    pub pad_buttons: u32,
    pub lt: u8,
    pub rt: u8,
    pub lx: i16,
    pub ly: i16,
    pub rx: i16,
    pub ry: i16,
    pub keys: Vec<u16>,
    pub mouse_buttons: u8,
    pub mouse_dx: i16,
    pub mouse_dy: i16,
    pub wheel_v: i8,
    pub wheel_h: i8,
}

impl State {
    pub fn encode(&self) -> Vec<u8> {
        let mut o = Vec::with_capacity(96);
        o.extend_from_slice(&self.state_seq.to_le_bytes());
        o.extend_from_slice(&self.client_ms.to_le_bytes());
        o.push(self.mode);
        o.extend_from_slice(&self.pad_buttons.to_le_bytes());
        o.push(self.lt);
        o.push(self.rt);
        for v in [self.lx, self.ly, self.rx, self.ry] {
            o.extend_from_slice(&v.to_le_bytes());
        }
        let n = self.keys.len().min(MAX_KEYS);
        o.push(n as u8);
        for k in &self.keys[..n] {
            o.extend_from_slice(&k.to_le_bytes());
        }
        o.push(self.mouse_buttons);
        o.extend_from_slice(&self.mouse_dx.to_le_bytes());
        o.extend_from_slice(&self.mouse_dy.to_le_bytes());
        o.push(self.wheel_v as u8);
        o.push(self.wheel_h as u8);
        o
    }

    /// Returns None for anything malformed. Trailing bytes are ignored (forward compatibility).
    pub fn decode(d: &[u8]) -> Option<State> {
        let mut r = Reader::new(d);
        let state_seq = r.u32()?;
        let client_ms = r.u32()?;
        let mode = r.u8()?;
        if mode > MODE_BOTH {
            return None;
        }
        let pad_buttons = r.u32()?;
        let lt = r.u8()?;
        let rt = r.u8()?;
        let (lx, ly, rx, ry) = (r.i16()?, r.i16()?, r.i16()?, r.i16()?);
        let n = r.u8()? as usize;
        if n > MAX_KEYS {
            return None;
        }
        let mut keys = Vec::with_capacity(n);
        for _ in 0..n {
            keys.push(r.u16()?);
        }
        let mouse_buttons = r.u8()?;
        let mouse_dx = r.i16()?;
        let mouse_dy = r.i16()?;
        let wheel_v = r.i8()?;
        let wheel_h = r.i8()?;
        Some(State {
            state_seq,
            client_ms,
            mode,
            pad_buttons: pad_buttons & 0xFFFF, // bits 16-31 reserved, must be 0
            lt,
            rt,
            lx,
            ly,
            rx,
            ry,
            keys,
            mouse_buttons: mouse_buttons & 0x1F,
            mouse_dx,
            mouse_dy,
            wheel_v,
            wheel_h,
        })
    }
}

/// True if `a` is newer than `b` with u32 wrap-around.
pub fn seq_newer(a: u32, b: u32) -> bool {
    (a.wrapping_sub(b) as i32) > 0
}

pub const REJECT_BAD_CODE: u8 = 1;
pub const REJECT_FULL: u8 = 2;
pub const REJECT_REVOKED: u8 = 3;
pub const REJECT_VERSION: u8 = 4;
pub const REJECT_RATE: u8 = 5;

#[cfg(test)]
mod tests {
    use super::*;

    fn sample() -> State {
        State {
            state_seq: 7,
            client_ms: 1234,
            mode: MODE_BOTH,
            pad_buttons: 0x1001,
            lt: 3,
            rt: 250,
            lx: -32768,
            ly: 32767,
            rx: 5,
            ry: -5,
            keys: vec![0x04, 0xE1],
            mouse_buttons: 3,
            mouse_dx: -10,
            mouse_dy: 20,
            wheel_v: -1,
            wheel_h: 2,
        }
    }

    #[test]
    fn state_roundtrip() {
        let s = sample();
        assert_eq!(State::decode(&s.encode()).unwrap(), s);
    }

    #[test]
    fn every_truncation_is_rejected() {
        let e = sample().encode();
        for n in 0..e.len() {
            assert!(State::decode(&e[..n]).is_none(), "len {n}");
        }
    }

    #[test]
    fn rejects_too_many_keys_and_bad_mode() {
        let mut e = sample().encode();
        e[9 + 4 + 2 + 8] = 25; // keys_count
        assert!(State::decode(&e).is_none());
        let mut s = sample();
        s.mode = 9;
        assert!(State::decode(&s.encode()).is_none());
    }

    #[test]
    fn reserved_bits_are_masked_and_trailing_ignored() {
        let mut e = sample().encode();
        e[9..13].copy_from_slice(&0xFFFF_1001u32.to_le_bytes());
        e.extend_from_slice(&[1, 2, 3]);
        assert_eq!(State::decode(&e).unwrap().pad_buttons, 0x1001);
    }

    #[test]
    fn header_roundtrip_and_garbage() {
        let h = Header { version: 1, typ: 0x10, session_id: 9, seq: 1 << 40 };
        assert_eq!(Header::parse(&h.to_bytes()), Some(h));
        assert!(Header::parse(&[0u8; 16]).is_none());
        assert!(Header::parse(&[1, 2, 3]).is_none());
    }

    #[test]
    fn seq_wraps() {
        assert!(seq_newer(1, 0));
        assert!(seq_newer(0, u32::MAX));
        assert!(!seq_newer(5, 5));
        assert!(!seq_newer(0, 5));
    }
}

/// Human-readable name for a USB HID keyboard usage (for the GUI).
pub fn hid_name(k: u16) -> String {
    match k {
        0x04..=0x1D => ((b'A' + (k - 4) as u8) as char).to_string(),
        0x1E..=0x26 => ((b'1' + (k - 0x1E) as u8) as char).to_string(),
        0x27 => "0".into(),
        0x28 => "Enter".into(),
        0x29 => "Esc".into(),
        0x2A => "Backspace".into(),
        0x2B => "Tab".into(),
        0x2C => "Space".into(),
        0x3A..=0x45 => format!("F{}", k - 0x39),
        0x4F => "Right".into(),
        0x50 => "Left".into(),
        0x51 => "Down".into(),
        0x52 => "Up".into(),
        0xE0 | 0xE4 => "Ctrl".into(),
        0xE1 | 0xE5 => "Shift".into(),
        0xE2 | 0xE6 => "Alt".into(),
        0xE3 | 0xE7 => "Win".into(),
        _ => format!("0x{k:02X}"),
    }
}
