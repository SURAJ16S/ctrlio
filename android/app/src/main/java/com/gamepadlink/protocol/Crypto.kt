package com.gamepadlink.protocol

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.MessageDigest
import java.security.SecureRandom

/** Byte-for-byte mirror of server/src/crypto.rs. */
object Crypto {
    private val rng = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    fun newSecret(): ByteArray = ByteArray(32).also { X25519.generatePrivateKey(rng, it) }

    fun publicOf(secret: ByteArray): ByteArray = ByteArray(32).also { X25519.generatePublicKey(secret, 0, it, 0) }

    /** X25519; null for a low-order peer key (all-zero result). */
    fun dh(secret: ByteArray, pub: ByteArray): ByteArray? {
        val r = ByteArray(32)
        return if (X25519.calculateAgreement(secret, 0, pub, 0, r, 0)) r else null
    }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
        val g = HKDFBytesGenerator(SHA256Digest())
        g.init(HKDFParameters(ikm, salt, info))
        return ByteArray(len).also { g.generateBytes(it, 0, len) }
    }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = HMac(SHA256Digest())
        m.init(KeyParameter(key))
        m.update(data, 0, data.size)
        return ByteArray(m.macSize).also { m.doFinal(it, 0) }
    }

    /** Code is mixed only together with the DH secret ss2, so a sniffer cannot brute-force it offline. */
    fun helloProof(ss2: ByteArray, code: String?, nonce: ByteArray, transcript: ByteArray): ByteArray {
        val ikm = if (code != null) ss2 + code.toByteArray(Charsets.US_ASCII) else ss2
        val k = hkdf(ikm, nonce, "glp1 hello proof".toByteArray(), 32)
        return hmac(k, transcript)
    }

    class SessionKeys(val c2s: ByteArray, val s2c: ByteArray)

    fun sessionKeys(ss1: ByteArray, ss2: ByteArray, nonce: ByteArray, sessionId: Int): SessionKeys {
        val salt = leBuffer(20).also { it.put(nonce); it.putInt(sessionId) }.array()
        val okm = hkdf(ss1 + ss2, salt, "glp1 session keys".toByteArray(), 64)
        return SessionKeys(okm.copyOfRange(0, 32), okm.copyOfRange(32, 64))
    }

    private fun nonceFor(seq: Long): ByteArray = leBuffer(12).also { it.putInt(0); it.putLong(seq) }.array()

    /** header || ciphertext || tag; the header is authenticated as associated data. */
    fun seal(type: Int, sessionId: Int, seq: Long, key: ByteArray, payload: ByteArray): ByteArray {
        val hdr = Header(W.VERSION, type, sessionId, seq).toBytes()
        val c = ChaCha20Poly1305()
        c.init(true, AEADParameters(KeyParameter(key), 128, nonceFor(seq), hdr))
        val out = ByteArray(c.getOutputSize(payload.size))
        var n = c.processBytes(payload, 0, payload.size, out, 0)
        n += c.doFinal(out, n)
        return hdr + out.copyOf(n)
    }

    fun plain(type: Int, sessionId: Int, seq: Long, payload: ByteArray): ByteArray =
        Header(W.VERSION, type, sessionId, seq).toBytes() + payload

    /** Verify and decrypt a whole datagram; null on any failure. */
    fun open(datagram: ByteArray, key: ByteArray): Pair<Header, ByteArray>? {
        val h = Header.parse(datagram) ?: return null
        if (datagram.size < W.HEADER_LEN + W.TAG_LEN) return null
        return try {
            val c = ChaCha20Poly1305()
            c.init(false, AEADParameters(KeyParameter(key), 128, nonceFor(h.seq), datagram.copyOfRange(0, W.HEADER_LEN)))
            val body = datagram.copyOfRange(W.HEADER_LEN, datagram.size)
            val out = ByteArray(c.getOutputSize(body.size))
            var n = c.processBytes(body, 0, body.size, out, 0)
            n += c.doFinal(out, n)
            h to out.copyOf(n)
        } catch (e: InvalidCipherTextException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }

    /** 8-byte fingerprint shown on both screens during manual pairing: XXXX-XXXX-XXXX-XXXX. */
    fun fingerprint(pub: ByteArray): String {
        val h = MessageDigest.getInstance("SHA-256").digest(pub)
        return (0 until 4).joinToString("-") { i -> "%02X%02X".format(h[2 * i], h[2 * i + 1]) }
    }
}

/** 64-packet sliding replay window; call check() before decrypting, mark() after authenticating. */
class ReplayWindow {
    private var max = 0L
    private var bits = 0L

    fun check(seq: Long): Boolean {
        if (seq <= 0) return false
        if (seq > max) return true
        val d = max - seq
        return d < 64 && (bits ushr d.toInt()) and 1L == 0L
    }

    fun mark(seq: Long) {
        if (seq > max) {
            val shift = seq - max
            bits = if (shift >= 64) 0 else bits shl shift.toInt()
            bits = bits or 1L
            max = seq
        } else {
            bits = bits or (1L shl (max - seq).toInt())
        }
    }
}
