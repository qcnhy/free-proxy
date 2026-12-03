// Modified by qcnhy for the independent FreeProxy fork.
package tech.xvanturing.freeproxy.vpn.proxy

import android.os.SystemClock
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.ProxyType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import java.io.IOException
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.random.Random

sealed interface ProxyTestResult {
    data class Completed(val endpointMillis: Long, val sites: List<SiteProbe>, val udp: UdpProbe? = null) : ProxyTestResult
    data class Failure(val reason: String) : ProxyTestResult
}

sealed interface SiteProbe {
    val host: String
    data class Response(override val host: String, val status: Int, val elapsedMillis: Long) : SiteProbe
    data class Failed(override val host: String, val phase: Phase, val detail: String, val elapsedMillis: Long) : SiteProbe
    enum class Phase { TUNNEL, HTTP }
}

sealed interface UdpProbe {
    data object Passed : UdpProbe
    data object NoResponse : UdpProbe
    data class AssociationFailed(val reason: String) : UdpProbe
    data class RelayFailed(val reason: String) : UdpProbe
}

/** Establish a domain tunnel and verify that real HTTP data traverses it. */
object ProxyTester {
    private data class Target(val label: String, val host: String, val path: String)
    private val probeTargets = listOf(
        Target("Xiaomi", "connect.rom.miui.com", "/generate_204"),
        Target("Google", "connectivitycheck.gstatic.com", "/generate_204"),
    )
    private const val ENDPOINT_TIMEOUT_MS = 5000
    private const val HTTP_TIMEOUT_MS = 6500
    private const val PROBE_PORT = 80
    private const val UDP_TIMEOUT_MS = 3500
    private val passthroughProtector = object : SocketProtector {
        override fun protect(socket: Socket): Boolean = true
        override fun protect(socket: DatagramSocket): Boolean = true
    }

    suspend fun test(profile: ProxyProfile): ProxyTestResult = withContext(Dispatchers.IO) {
        if (profile.host.isBlank()) return@withContext ProxyTestResult.Failure("请先填写服务器地址")
        if (profile.port !in 1..65535) return@withContext ProxyTestResult.Failure("端口不合法")
        try {
            val address = InetSocketAddress(InetAddress.getByName(profile.host), profile.port)
            // Only a TCP handshake with the configured proxy. No proxy request or destination.
            val startedAt = SystemClock.elapsedRealtime()
            Socket().use { it.connect(address, ENDPOINT_TIMEOUT_MS) }
            val endpointMillis = SystemClock.elapsedRealtime() - startedAt
            val client = ProxyClient(profile, address, passthroughProtector)
            val sites = probeTargets.map { target -> async { probeHttp(client, target) } }
            val udp = if (profile.type == ProxyType.SOCKS5) async { probeUdp(client) } else null
            ProxyTestResult.Completed(endpointMillis, sites.map { it.await() }, udp?.await())
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            ProxyTestResult.Failure("无法解析服务器地址：${profile.host}")
        } catch (e: Exception) {
            ProxyTestResult.Failure(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun probeHttp(client: ProxyClient, target: Target): SiteProbe {
        val host = target.host
        val label = "${target.label} ($host)"
        val startedAt = SystemClock.elapsedRealtime()
        var phase = SiteProbe.Phase.TUNNEL
        return try {
            client.connectTcp(null, PROBE_PORT, host).use { tunnel ->
                phase = SiteProbe.Phase.HTTP
                tunnel.soTimeout = HTTP_TIMEOUT_MS
                tunnel.getOutputStream().apply {
                    write(("GET ${target.path} HTTP/1.1\r\nHost: $host\r\nUser-Agent: FreeProxy/ConnectionTest\r\n" +
                        "Accept-Encoding: identity\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val status = readHttpStatus(tunnel.getInputStream())
                SiteProbe.Response(label, status, SystemClock.elapsedRealtime() - startedAt)
            }
        } catch (_: SocketTimeoutException) {
            SiteProbe.Failed(label, phase, "Timeout", SystemClock.elapsedRealtime() - startedAt)
        } catch (e: Exception) {
            SiteProbe.Failed(label, phase, e.message ?: e.javaClass.simpleName, SystemClock.elapsedRealtime() - startedAt)
        }
    }

    internal fun readHttpStatus(input: InputStream): Int {
        val line = ByteArrayOutputStream()
        repeat(4096) {
            val b = input.read()
            if (b < 0) throw IOException("No complete HTTP response")
            if (b == 10) {
                val value = line.toString(Charsets.US_ASCII.name()).trimEnd('\r')
                val match = Regex("HTTP/1\\.[01] ([1-5][0-9]{2})(?: .*)?").matchEntire(value)
                    ?: throw IOException("Invalid HTTP status line")
                return match.groupValues[1].toInt()
            }
            line.write(b)
        }
        throw IOException("HTTP status line too long")
    }

    private fun probeUdp(client: ProxyClient): UdpProbe {
        val association = try { client.openUdpAssociate() } catch (e: Exception) {
            return UdpProbe.AssociationFailed(e.message ?: e.javaClass.simpleName)
        }
        return association.use { assoc ->
            try {
                DatagramSocket().use { socket ->
                    socket.connect(assoc.relayAddress)
                    val id = Random.nextInt(65536)
                    val probe = buildUdpProbe(id)
                    socket.send(DatagramPacket(probe, probe.size, assoc.relayAddress))
                    val deadline = SystemClock.elapsedRealtime() + UDP_TIMEOUT_MS
                    val buffer = ByteArray(1500)
                    while (true) {
                        val remaining = deadline - SystemClock.elapsedRealtime()
                        if (remaining <= 0) break
                        socket.soTimeout = remaining.toInt()
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        if (isUdpProbeReply(buffer, packet.length, id)) return UdpProbe.Passed
                    }
                    UdpProbe.NoResponse
                }
            } catch (_: SocketTimeoutException) {
                UdpProbe.NoResponse
            } catch (e: Exception) {
                UdpProbe.RelayFailed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    // UDP-only test against AliDNS: a small A query, independent of the VPN's Fake DNS.
    internal fun buildUdpProbe(id: Int): ByteArray = byteArrayOf(
        0, 0, 0, 1, 223.toByte(), 5, 5, 5, 0, 53,
        (id ushr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0,
    ) + byteArrayOf(7) + "example".encodeToByteArray() + byteArrayOf(3) +
        "com".encodeToByteArray() + byteArrayOf(0, 0, 1, 0, 1)

    internal fun isUdpProbeReply(packet: ByteArray, length: Int, id: Int): Boolean {
        if (length !in 22..packet.size || packet[0] != 0.toByte() || packet[1] != 0.toByte() ||
            packet[2] != 0.toByte() || packet[3] != 1.toByte()) return false
        if (!packet.copyOfRange(4, 10).contentEquals(byteArrayOf(223.toByte(), 5, 5, 5, 0, 53))) return false
        return packet[10] == (id ushr 8).toByte() && packet[11] == id.toByte() &&
            (packet[12].toInt() and 0x80) != 0
    }
}
