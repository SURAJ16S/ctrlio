//! Key agreement, packet sealing, replay window.
use crate::proto::{Header, HEADER_LEN, TAG_LEN, VERSION};
use chacha20poly1305::aead::AeadInPlace;
use chacha20poly1305::{ChaCha20Poly1305, KeyInit};
use hkdf::Hkdf;
use hmac::{Hmac, Mac};
use sha2::Sha256;

pub type Key = [u8; 32];

pub struct SessionKeys {
    pub c2s: Key,
    pub s2c: Key,
}

/// session keys = HKDF(ss1 || ss2, salt = client_nonce || session_id)
pub fn derive_session_keys(ss1: &[u8; 32], ss2: &[u8; 32], nonce: &[u8; 16], session_id: u32) -> SessionKeys {
    let mut ikm = [0u8; 64];
    ikm[..32].copy_from_slice(ss1);
    ikm[32..].copy_from_slice(ss2);
    let mut salt = [0u8; 20];
    salt[..16].copy_from_slice(nonce);
    salt[16..].copy_from_slice(&session_id.to_le_bytes());
    let hk = Hkdf::<Sha256>::new(Some(&salt), &ikm);
    let mut okm = [0u8; 64];
    hk.expand(b"glp1 session keys", &mut okm).expect("64 bytes is a valid HKDF length");
    let mut c2s = [0u8; 32];
    let mut s2c = [0u8; 32];
    c2s.copy_from_slice(&okm[..32]);
    s2c.copy_from_slice(&okm[32..]);
    SessionKeys { c2s, s2c }
}

fn proof_mac(ss2: &[u8; 32], code: Option<&str>, nonce: &[u8; 16], transcript: &[u8]) -> Hmac<Sha256> {
    // The pairing code only ever enters a key that also needs the DH secret ss2, so a passive
    // sniffer cannot brute-force the 6 digits offline.
    let mut ikm = ss2.to_vec();
    if let Some(c) = code {
        ikm.extend_from_slice(c.as_bytes());
    }
    let hk = Hkdf::<Sha256>::new(Some(nonce), &ikm);
    let mut k = [0u8; 32];
    hk.expand(b"glp1 hello proof", &mut k).expect("32 bytes is a valid HKDF length");
    let mut m = <Hmac<Sha256> as Mac>::new_from_slice(&k).expect("hmac accepts any key length");
    m.update(transcript);
    m
}

pub fn hello_proof(ss2: &[u8; 32], code: Option<&str>, nonce: &[u8; 16], transcript: &[u8]) -> [u8; 32] {
    proof_mac(ss2, code, nonce, transcript).finalize().into_bytes().into()
}

/// Constant-time check.
pub fn verify_hello_proof(ss2: &[u8; 32], code: Option<&str>, nonce: &[u8; 16], transcript: &[u8], proof: &[u8]) -> bool {
    proof_mac(ss2, code, nonce, transcript).verify_slice(proof).is_ok()
}

fn nonce_for(seq: u64) -> [u8; 12] {
    let mut n = [0u8; 12];
    n[4..].copy_from_slice(&seq.to_le_bytes());
    n
}

/// header || ciphertext || tag. The header is authenticated as associated data.
pub fn seal(typ: u8, session_id: u32, seq: u64, key: &Key, payload: &[u8]) -> Vec<u8> {
    let hdr = Header { version: VERSION, typ, session_id, seq }.to_bytes();
    let cipher = ChaCha20Poly1305::new(key.into());
    let mut buf = payload.to_vec();
    let tag = cipher
        .encrypt_in_place_detached(&nonce_for(seq).into(), &hdr, &mut buf)
        .expect("payload is far below the AEAD limit");
    let mut out = Vec::with_capacity(HEADER_LEN + buf.len() + TAG_LEN);
    out.extend_from_slice(&hdr);
    out.extend_from_slice(&buf);
    out.extend_from_slice(&tag);
    out
}

/// Unencrypted packet (DISCOVER, ANNOUNCE, HELLO, REJECT).
pub fn plain(typ: u8, session_id: u32, seq: u64, payload: &[u8]) -> Vec<u8> {
    let mut out = Header { version: VERSION, typ, session_id, seq }.to_bytes().to_vec();
    out.extend_from_slice(payload);
    out
}

/// Verify and decrypt a whole datagram. None on any failure.
pub fn open(datagram: &[u8], key: &Key) -> Option<(Header, Vec<u8>)> {
    let h = Header::parse(datagram)?;
    if datagram.len() < HEADER_LEN + TAG_LEN {
        return None;
    }
    let body = &datagram[HEADER_LEN..datagram.len() - TAG_LEN];
    let tag = &datagram[datagram.len() - TAG_LEN..];
    let cipher = ChaCha20Poly1305::new(key.into());
    let mut buf = body.to_vec();
    cipher
        .decrypt_in_place_detached(&nonce_for(h.seq).into(), &datagram[..HEADER_LEN], &mut buf, tag.into())
        .ok()?;
    Some((h, buf))
}

/// 64-packet sliding replay window. Call `check` before decrypting, `mark` after authenticating.
#[derive(Default)]
pub struct ReplayWindow {
    max: u64,
    bits: u64,
}
impl ReplayWindow {
    pub fn check(&self, seq: u64) -> bool {
        if seq == 0 {
            return false;
        }
        if seq > self.max {
            return true;
        }
        let d = self.max - seq;
        d < 64 && self.bits & (1 << d) == 0
    }
    pub fn mark(&mut self, seq: u64) {
        if seq > self.max {
            let shift = seq - self.max;
            self.bits = if shift >= 64 { 0 } else { self.bits << shift };
            self.bits |= 1;
            self.max = seq;
        } else {
            self.bits |= 1 << (self.max - seq);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use x25519_dalek::{PublicKey, StaticSecret};

    #[test]
    fn seal_open_roundtrip_and_tamper() {
        let key = [7u8; 32];
        let p = seal(0x10, 5, 9, &key, b"hello");
        let (h, pl) = open(&p, &key).unwrap();
        assert_eq!((h.session_id, h.seq, pl.as_slice()), (5, 9, &b"hello"[..]));
        for i in 0..p.len() {
            let mut t = p.clone();
            t[i] ^= 1;
            assert!(open(&t, &key).is_none(), "byte {i} tamper accepted");
        }
        assert!(open(&p, &[8u8; 32]).is_none());
        assert!(open(&p[..p.len() - 1], &key).is_none());
    }

    #[test]
    fn replay_window() {
        let mut w = ReplayWindow::default();
        assert!(!w.check(0));
        for s in [1u64, 2, 5, 3] {
            assert!(w.check(s));
            w.mark(s);
        }
        for s in [1u64, 2, 3, 5] {
            assert!(!w.check(s), "dup {s}");
        }
        assert!(w.check(4));
        w.mark(100);
        assert!(!w.check(5)); // fell out of the window
        assert!(w.check(99));
        assert!(!w.check(100));
    }

    #[test]
    fn x25519_matches_rfc7748_vector() {
        let a: [u8; 32] = hex::decode("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a").unwrap().try_into().unwrap();
        let b: [u8; 32] = hex::decode("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb").unwrap().try_into().unwrap();
        let shared = StaticSecret::from(a).diffie_hellman(&PublicKey::from(&StaticSecret::from(b)));
        assert_eq!(hex::encode(shared.as_bytes()), "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742");
    }

    #[test]
    fn proof_needs_dh_secret_and_code() {
        let ss = [1u8; 32];
        let n = [2u8; 16];
        let p = hello_proof(&ss, Some("123456"), &n, b"t");
        assert!(verify_hello_proof(&ss, Some("123456"), &n, b"t", &p));
        assert!(!verify_hello_proof(&ss, Some("123457"), &n, b"t", &p));
        assert!(!verify_hello_proof(&[9u8; 32], Some("123456"), &n, b"t", &p));
        assert!(!verify_hello_proof(&ss, Some("123456"), &n, b"u", &p));
    }
}
