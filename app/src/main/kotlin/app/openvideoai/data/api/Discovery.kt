package app.openvideoai.data.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import java.net.*

@Serializable data class DiscoveryReply(val service: String = "", val port: Int = 0, @SerialName("auth_required") val authRequired: Boolean = false, val name: String = "")
data class FoundServer(val host: String, val port: Int, val name: String, val authRequired: Boolean) { val url get() = "http://$host:$port" }

/** LAN discovery: UDP broadcast "OVAI_DISCOVER" on 8766; servers answer with a small JSON. Manual entry always remains available. */
object Discovery {
    const val PORT = 8766
    suspend fun scan(timeoutMs: Int = 1800): List<FoundServer> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, FoundServer>()
        try {
            DatagramSocket().use { s ->
                s.broadcast = true; s.soTimeout = 400
                val msg = "OVAI_DISCOVER".toByteArray()
                s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), PORT))
                val end = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(1024)
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size); s.receive(p)
                        val r = ApiJson.decodeFromString<DiscoveryReply>(String(p.data, 0, p.length))
                        if (r.service == "openvideoai") found[p.address.hostAddress!!] = FoundServer(p.address.hostAddress!!, r.port, r.name, r.authRequired)
                    } catch (_: SocketTimeoutException) {}
                }
            }
        } catch (_: Exception) { /* offline / no broadcast permitted: manual entry still works */ }
        found.values.toList()
    }
}
