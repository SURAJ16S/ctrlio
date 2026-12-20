package com.gamepadlink.net

import java.net.URI
import java.net.URLDecoder

/** The QR payload shown by the server GUI: glp://IP:PORT?pk=HEX&code=123456&name=PC_Name */
data class PairLink(val host: String, val port: Int, val pubkeyHex: String, val code: String, val name: String) {
    companion object {
        fun parse(text: String): PairLink? = try {
            val u = URI(text.trim())
            if (u.scheme != "glp" || u.host.isNullOrBlank()) null else {
                val q = (u.rawQuery ?: "").split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to URLDecoder.decode(it[1], "UTF-8") } }.toMap()
                val pk = q["pk"] ?: return null
                val code = q["code"] ?: ""
                if (pk.length != 64 || !pk.all { it in "0123456789abcdefABCDEF" } || !code.all { it.isDigit() } || code.length !in 0..6) null
                else PairLink(u.host, if (u.port in 1..65535) u.port else Discovery.DEFAULT_PORT, pk.lowercase(), code, (q["name"] ?: u.host).replace('_', ' ').take(32))
            }
        } catch (e: Exception) {
            null
        }
    }
}
