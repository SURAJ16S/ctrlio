package com.gamepadlink.net

import com.gamepadlink.protocol.Announce
import com.gamepadlink.protocol.GlpSession
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

data class FoundServer(val host: String, val info: Announce)

object Discovery {
    const val DEFAULT_PORT = 47615

    /** The phone's end of a USB tethering cable: interface name and its IPv4 address, or null when no cable link is up. */
    fun usbLink(): Pair<String, String>? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && USB_NAMES.any { n -> it.name.startsWith(n) } }
            .firstNotNullOfOrNull { ni -> ni.interfaceAddresses.firstOrNull { it.address is java.net.Inet4Address }?.let { ni.name to it.address.hostAddress!! } }
    } catch (e: Exception) {
        null
    }

    private val USB_NAMES = listOf("rndis", "usb", "ncm", "eth")

    /** True when [host] is on the same /24 as the USB link, so a scan result can be tagged "USB" and tried first. */
    fun onUsb(host: String): Boolean {
        val u = usbLink()?.second ?: return false
        return u.substringBeforeLast('.') == host.substringBeforeLast('.')
    }

    /** Broadcast addresses of every active IPv4 interface (no permission needed). */
    fun broadcastTargets(): List<InetAddress> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { it.broadcast }
            .distinct()
    } catch (e: Exception) {
        emptyList()
    }

    /**
     * Ask the LAN (or one host) who is a Ctrlio server. Blocking: run off the main thread.
     * Replies are small and rate-limited on the server, so we send at most 2 probes per target.
     */
    fun scan(timeoutMs: Int = 1500, host: String? = null, port: Int = DEFAULT_PORT): List<FoundServer> {
        val sock = DatagramSocket().also { it.soTimeout = 100; it.broadcast = true }
        val found = LinkedHashMap<String, FoundServer>()
        try {
            val targets = if (host != null) listOf(InetAddress.getByName(host)) else broadcastTargets() + InetAddress.getByName("255.255.255.255")
            val probe = GlpSession.discoverPacket()
            val end = System.currentTimeMillis() + timeoutMs
            var sent = 0
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < end) {
                if (sent < 2 && System.currentTimeMillis() > end - timeoutMs + sent * 500L) {
                    for (t in targets) try { sock.send(DatagramPacket(probe, probe.size, InetSocketAddress(t, port))) } catch (_: Exception) {}
                    sent++
                }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    sock.receive(p)
                    GlpSession.parseAnnounce(buf.copyOf(p.length))?.let {
                        found[p.address.hostAddress ?: return@let] = FoundServer(p.address.hostAddress ?: "", it)
                    }
                } catch (_: SocketTimeoutException) {
                }
            }
        } finally {
            sock.close()
        }
        return found.values.toList()
    }

    sealed interface LinkResult {
        data object Ok : LinkResult
        data class Rejected(val reason: Int) : LinkResult
        data object NoAnswer : LinkResult
    }

    /**
     * Do a real handshake with a server and hang up again. Used by Quick connect: with a code it
     * pairs a new PC (the code is single-use, so we spend it here and later sessions resume without
     * it); without one it proves a paired PC is reachable. Blocking: run off the main thread.
     */
    fun link(secret: ByteArray, host: String, port: Int, pubkey: ByteArray, deviceName: String, code: String?): LinkResult {
        val sock = DatagramSocket().also { it.soTimeout = 150 }
        try {
            val dest = InetSocketAddress(host, port)
            val s = GlpSession(secret, pubkey, deviceName)
            val buf = ByteArray(2048)
            val end = System.currentTimeMillis() + 4000
            var lastSend = 0L
            while (System.currentTimeMillis() < end) {
                val now = System.currentTimeMillis()
                if (now - lastSend > 500) { val h = s.hello(code); sock.send(DatagramPacket(h, h.size, dest)); lastSend = now }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    sock.receive(p)
                    when (val ev = s.handle(buf.copyOf(p.length))) {
                        is com.gamepadlink.protocol.GlpEvent.Accepted -> {
                            repeat(2) { s.byePacket()?.let { b -> sock.send(DatagramPacket(b, b.size, dest)) } }
                            return LinkResult.Ok
                        }
                        is com.gamepadlink.protocol.GlpEvent.Rejected -> if (ev.reason != 5) return LinkResult.Rejected(ev.reason)
                        else -> {}
                    }
                } catch (_: SocketTimeoutException) {
                }
            }
            return LinkResult.NoAnswer
        } finally {
            sock.close()
        }
    }
}
