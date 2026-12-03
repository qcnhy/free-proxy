// Modified by qcnhy for the independent FreeProxy fork.
package tech.xvanturing.freeproxy.vpn

import android.os.SystemClock
import android.system.OsConstants
import android.util.Log
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.ProxyType
import tech.xvanturing.freeproxy.vpn.dns.DnsBlocker
import tech.xvanturing.freeproxy.vpn.log.TunnelLog
import tech.xvanturing.freeproxy.vpn.net.DnsMessage
import tech.xvanturing.freeproxy.vpn.net.DnsQuestion
import tech.xvanturing.freeproxy.vpn.net.DnsResponse
import tech.xvanturing.freeproxy.vpn.net.FakeDns
import tech.xvanturing.freeproxy.vpn.net.HostRegistry
import tech.xvanturing.freeproxy.vpn.net.PacketBuilder
import tech.xvanturing.freeproxy.vpn.net.SessionKey
import tech.xvanturing.freeproxy.vpn.net.toIpv4String
import tech.xvanturing.freeproxy.vpn.net.toIpv4Bytes
import tech.xvanturing.freeproxy.vpn.net.u8
import tech.xvanturing.freeproxy.vpn.proxy.ProxyClient
import tech.xvanturing.freeproxy.vpn.proxy.SocketProtector
import tech.xvanturing.freeproxy.vpn.proxy.UdpAssociation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一条 UDP "流"（四元组）的转发通道。
 *
 * 转发方式取决于配置：
 *  - SOCKS5 且开启 UDP：走 UDP ASSOCIATE，全协议支持；
 *  - DNS 使用本地 Fake IP；其余 UDP 仅在开启 SOCKS5 UDP 时转发。
 *
 * 每个四元组独占一条转发通道 —— 共享一个中继 socket 会让回程包无法区分本地源端口。
 */
class UdpSession(
    val key: SessionKey,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val proxyClient: ProxyClient,
    private val profile: ProxyProfile,
    private val protector: SocketProtector,
    private val tun: TunWriter,
    private val appResolver: AppResolver?,
    private val dnsBlocker: DnsBlocker?,
    private val onFinished: (SessionKey) -> Unit,
) {

    private val closed = AtomicBoolean(false)
    private val useSocksUdp = profile.type == ProxyType.SOCKS5 && profile.udpOverSocks
    private val isDns = key.destPort == DNS_PORT

    private var packageResolved = false
    private var cachedPackage: String? = null

    @Volatile
    private var association: UdpAssociation? = null

    @Volatile
    private var relaySocket: DatagramSocket? = null

    @Volatile
    private var started = false

    @Volatile
    var lastActivity: Long = SystemClock.elapsedRealtime()
        private set

    val idleTimeoutMs: Long get() = if (isDns) DNS_IDLE_MS else UDP_IDLE_MS

    /** 转发一个从 TUN 收到的 UDP 载荷。 */
    fun send(payload: ByteArray) {
        lastActivity = SystemClock.elapsedRealtime()
        if (isDns) {
            if (dnsBlocker != null && tryBlockDns(payload)) return
            val response = FakeDns.answer(payload)
            if (response != null) writeBackToTun(response, 0, response.size)
            logFakeDnsResult(payload, response)
            finish()
            return
        }
        when {
            useSocksUdp -> sendOverSocks(payload)
            else -> {
                // 代理不支持 UDP：静默丢弃。应用侧通常会自行回退到 TCP。
                Log.d(TAG, "丢弃 UDP（代理未启用 UDP 转发）：$key")
                finish()
            }
        }
    }

    // ------------------------------------------------------- SOCKS5 UDP

    private fun sendOverSocks(payload: ByteArray) {
        if (!started) {
            started = true
            scope.launch(ioDispatcher) {
                if (!openAssociation()) {
                    finish()
                    return@launch
                }
                forward(payload)
                receiveLoop()
            }
        } else {
            scope.launch(ioDispatcher) { forward(payload) }
        }
    }

    private fun openAssociation(): Boolean = try {
        val assoc = proxyClient.openUdpAssociate()
        val socket = DatagramSocket()
        if (!protector.protect(socket)) {
            socket.close()
            assoc.close()
            false
        } else {
            association = assoc
            relaySocket = socket
            true
        }
    } catch (e: Exception) {
        Log.d(TAG, "UDP ASSOCIATE 失败 $key：${e.message}")
        false
    }

    private fun forward(payload: ByteArray) {
        val socket = relaySocket ?: return
        val relay = association?.relayAddress ?: return
        val domain = FakeDns.lookup(key.destIp)
        if (domain == null && FakeDns.isFake(key.destIp)) { finish(); return }
        try {
            // SOCKS5 UDP 请求头：RSV(2) FRAG(1) ATYP ADDR PORT
            val framed = ByteArrayOutputStream(payload.size + 10).apply {
                write(0)
                write(0)
                write(0)
                if (domain == null) {
                    write(ProxyClient.ATYP_IPV4)
                    write(key.destIp.toIpv4Bytes())
                } else {
                    val name = domain.toByteArray(Charsets.US_ASCII)
                    write(ProxyClient.ATYP_DOMAIN)
                    write(name.size)
                    write(name)
                }
                write((key.destPort ushr 8) and 0xFF)
                write(key.destPort and 0xFF)
                write(payload)
            }.toByteArray()
            socket.send(DatagramPacket(framed, framed.size, relay))
            VpnStateHolder.uploadCounter.addAndGet(payload.size.toLong())
        } catch (e: Exception) {
            Log.d(TAG, "UDP 发送失败 $key：${e.message}")
            finish()
        }
    }

    private fun receiveLoop() {
        val socket = relaySocket ?: return
        val buffer = ByteArray(MAX_DATAGRAM)
        val packet = DatagramPacket(buffer, buffer.size)
        try {
            while (!closed.get()) {
                packet.setData(buffer, 0, buffer.size)
                socket.receive(packet)
                lastActivity = SystemClock.elapsedRealtime()
                val payloadOffset = socksPayloadOffset(buffer, packet.length) ?: continue
                val payloadLength = packet.length - payloadOffset
                if (payloadLength <= 0) continue
                VpnStateHolder.downloadCounter.addAndGet(payloadLength.toLong())
                writeBackToTun(buffer, payloadOffset, payloadLength)
            }
        } catch (e: Exception) {
            if (!closed.get()) Log.d(TAG, "UDP 接收结束 $key：${e.message}")
        } finally {
            finish()
        }
    }

    /** 跳过 SOCKS5 UDP 应答头，返回真实载荷的起始下标。 */
    private fun socksPayloadOffset(buffer: ByteArray, length: Int): Int? {
        if (length < 10) return null
        var offset = 3 // RSV(2) + FRAG(1)
        val addressType = buffer.u8(offset)
        offset += 1
        offset += when (addressType) {
            ProxyClient.ATYP_IPV4 -> 4
            ProxyClient.ATYP_IPV6 -> 16
            ProxyClient.ATYP_DOMAIN -> {
                if (offset >= length) return null
                1 + buffer.u8(offset)
            }

            else -> return null
        }
        offset += 2 // 端口
        return if (offset < length) offset else null
    }

    // ------------------------------------------------------------ 日志

    /**
     * 命中拦截规则的查询不再转发，直接伪造一个应答回给应用。
     *
     * @return true 表示已拦截并作答，本次会话到此结束。
     */
    private fun tryBlockDns(payload: ByteArray): Boolean {
        val blocker = dnsBlocker ?: return false
        val question = DnsMessage.readQuestion(payload, 0, payload.size) ?: return false
        val packageName = resolvePackage()
        val ip = blocker.resolve(question, packageName) ?: return false
        val response = DnsResponse.buildBlockedResponse(payload, payload.size, ip) ?: return false
        writeBackToTun(response, 0, response.size)
        val rule = if (blocker.isAppBlocked(packageName)) "应用" else "域名"
        val answer = if (question.type == DnsQuestion.TYPE_A) ip else "空应答"
        TunnelLog.dns(
            "DNS ${question.typeName} ${question.name} → $answer（Host 固定：按$rule 匹配）",
            packageName,
            question.name,
        )
        finish()
        return true
    }

    private fun logFakeDnsResult(payload: ByteArray, response: ByteArray?) {
        val question = DnsMessage.readQuestion(payload, 0, payload.size) ?: return
        val result = if (response == null) {
            "未应答"
        } else {
            val address = DnsMessage.readAnswers(response, 0, response.size).firstOrNull()?.second
            address?.let { "本地 Fake IP ${it.toIpv4String()}" } ?: "本地空应答"
        }
        TunnelLog.dns(
            "DNS ${question.typeName} ${question.name} → $result",
            resolvePackage(),
            question.name,
        )
    }

    /** UID 反查要跨进程，一条会话只做一次。 */
    private fun resolvePackage(): String? {
        if (!packageResolved) {
            cachedPackage = appResolver?.resolve(OsConstants.IPPROTO_UDP, key)
            packageResolved = true
        }
        return cachedPackage
    }

    /** 把 DNS 应答里的 A 记录喂给反查表，好让后续的连接日志显示域名。 */
    private fun rememberDnsAnswers(payload: ByteArray, offset: Int, length: Int) {
        if (!isDns) return
        DnsMessage.readAnswers(payload, offset, length).forEach { (name, address) ->
            HostRegistry.remember(address, name)
        }
    }

    // ------------------------------------------------------------ 回写

    private fun writeBackToTun(payload: ByteArray, offset: Int, length: Int) {
        rememberDnsAnswers(payload, offset, length)
        val output = ByteArray(28 + length)
        val size = PacketBuilder.writeUdp(
            output = output,
            sourceIp = key.destIp,
            sourcePort = key.destPort,
            destIp = key.sourceIp,
            destPort = key.sourcePort,
            payload = payload,
            payloadOffset = offset,
            payloadLength = length,
        )
        tun.enqueue(output, size)
    }

    fun finish() {
        if (!closed.compareAndSet(false, true)) return
        // 关闭 socket 即可让阻塞中的 receive() 抛异常退出，无需再取消协程
        runCatching { relaySocket?.close() }
        runCatching { association?.close() }
        onFinished(key)
    }

    private companion object {
        const val TAG = "UdpSession"
        const val DNS_PORT = 53
        const val MAX_DATAGRAM = 65507
        const val DNS_IDLE_MS = 20_000L
        const val UDP_IDLE_MS = 120_000L
    }
}
