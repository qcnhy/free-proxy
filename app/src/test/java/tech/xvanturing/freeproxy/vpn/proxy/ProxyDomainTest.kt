package tech.xvanturing.freeproxy.vpn.proxy

import org.junit.Assert.*
import org.junit.Test
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.ProxyType
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class ProxyDomainTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val protector = object : SocketProtector {
        override fun protect(socket: Socket) = true
        override fun protect(socket: DatagramSocket) = true
    }

    private fun exchange(type: ProxyType, server: (Socket) -> Unit) {
        ServerSocket(0, 1, loopback).use { listener ->
            listener.soTimeout = 3000
            val task = FutureTask<Unit> { listener.accept().use { socket ->
                socket.soTimeout = 3000
                server(socket)
            } }
            Thread(task).apply { isDaemon = true; start() }
            val client = ProxyClient(ProxyProfile("test", "test", type),
                InetSocketAddress(loopback, listener.localPort), protector)
            client.connectTcp(InetAddress.getByName("198.18.0.42"), 443, "example.test").use {}
            task.get(3, TimeUnit.SECONDS)
        }
    }

    @Test fun httpConnectSendsDomain() = exchange(ProxyType.HTTP) { socket ->
        val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
        val request = input.readLine()
        val host = input.readLine()
        while (!input.readLine().isNullOrEmpty()) { /* drain headers */ }
        socket.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
        assertEquals("CONNECT example.test:443 HTTP/1.1", request)
        assertEquals("Host: example.test:443", host)
    }

    @Test fun socksConnectUsesDomainAddressType() = exchange(ProxyType.SOCKS5) { socket ->
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val greeting = input.readNBytes(3)
        output.write(byteArrayOf(5, 0))
        val header = input.readNBytes(5)
        val name = input.readNBytes(header[4].toInt())
        val port = input.readNBytes(2)
        output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        assertArrayEquals(byteArrayOf(5, 1, 0), greeting)
        assertArrayEquals(byteArrayOf(5, 1, 0, 3, 12), header)
        assertEquals("example.test", name.decodeToString())
        assertArrayEquals(byteArrayOf(1, 0xbb.toByte()), port)
    }
}
