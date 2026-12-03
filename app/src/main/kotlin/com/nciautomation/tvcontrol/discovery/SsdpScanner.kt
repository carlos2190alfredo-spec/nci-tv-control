package com.nciautomation.tvcontrol.discovery

import com.nciautomation.tvcontrol.core.DiscoveredTv
import com.nciautomation.tvcontrol.core.LanGuard
import com.nciautomation.tvcontrol.core.TvBrand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Descubrimiento SSDP/UPnP acotado: solo multicast estándar, solo consultas de los tipos de
 * televisor soportados y solo se confía en LOCATION si su host coincide con quien respondió.
 */
class SsdpScanner(
    private val http: OkHttpClient,
    private val bind: (DatagramSocket) -> Unit = {},
) {
    fun scan(timeoutMs: Long = 3_000): Flow<DiscoveredTv> = callbackFlow {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val seen = ConcurrentHashMap<String, Boolean>()
        val socket = DatagramSocket()
        runCatching { bind(socket) }
        socket.soTimeout = 400
        val group = InetAddress.getByName("239.255.255.250")

        val sender = scope.launch {
            repeat(2) {
                for (st in SsdpParser.SEARCH_TARGETS) {
                    val data = SsdpParser.mSearch(st).toByteArray()
                    runCatching { socket.send(DatagramPacket(data, data.size, group, 1900)) }
                }
                kotlinx.coroutines.delay(500)
            }
        }
        val receiver = scope.launch {
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(2048)
            while (isActive && System.currentTimeMillis() < deadline) {
                val pkt = DatagramPacket(buf, buf.size)
                try { socket.receive(pkt) } catch (_: SocketTimeoutException) { continue } catch (_: Throwable) { break }
                val from = pkt.address?.hostAddress ?: continue
                if (!LanGuard.isLocal(from)) continue
                val resp = SsdpParser.parse(String(pkt.data, 0, pkt.length)) ?: continue
                if (seen.putIfAbsent(from, true) != null) continue
                launch {
                    val tv = identify(from, resp)
                    if (tv != null) trySend(tv)
                }
            }
            kotlinx.coroutines.delay(1200) // deja terminar las identificaciones en curso
            close()
        }
        awaitClose {
            sender.cancel(); receiver.cancel(); scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            socket.close()
        }
    }.flowOn(Dispatchers.IO)

    private fun identify(ip: String, r: SsdpParser.Response): DiscoveredTv? {
        var info: UpnpDescription.Info? = null
        val loc = r.location
        if (loc != null) {
            val host = runCatching { URI(loc).host }.getOrNull()
            if (host == ip) { // el LOCATION debe apuntar al mismo dispositivo que respondió
                info = runCatching {
                    val c = http.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()
                    c.newCall(Request.Builder().url(loc).build()).execute().use { resp ->
                        if (resp.isSuccessful) UpnpDescription.parse(resp.body?.string().orEmpty().take(64_000)) else null
                    }
                }.getOrNull()
            }
        }
        val brand = BrandDetector.detect(info?.manufacturer, r.server, r.st, r.usn, info?.modelName)
        // Descarta dispositivos UPnP que no parecen televisores (impresoras, routers, etc.)
        if (brand == TvBrand.UNKNOWN) return null // impresoras, routers, NAS…
        val id = info?.udn ?: SsdpParser.udn(r.usn) ?: "ip:$ip"
        return DiscoveredTv(
            id = id, ip = ip,
            friendlyName = info?.friendlyName ?: info?.modelName ?: "Televisor $ip",
            manufacturer = info?.manufacturer,
            modelName = info?.modelNumber ?: info?.modelName,
            brand = brand,
            serverHeader = r.server,
            protocol = BrandDetector.protocolFor(brand),
            source = "SSDP",
        )
    }
}
