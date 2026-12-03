package tech.xvanturing.freeproxy.vpn.proxy

import org.junit.Assert.*
import org.junit.Test

class ProxyUdpProbeTest {
    @Test fun requiresSocksUdpSourceAndMatchingDnsReply() {
        val id = 0xfe12
        val packet = ProxyTester.buildUdpProbe(id)
        assertFalse(ProxyTester.isUdpProbeReply(packet, packet.size, id)) // outgoing query
        packet[12] = 0x81.toByte()
        assertTrue(ProxyTester.isUdpProbeReply(packet, packet.size, id))
        assertFalse(ProxyTester.isUdpProbeReply(packet, packet.size, id + 1))
        assertFalse(ProxyTester.isUdpProbeReply(packet, 20, id))
        packet[2] = 1 // unsupported fragment
        assertFalse(ProxyTester.isUdpProbeReply(packet, packet.size, id))
        packet[2] = 0
        packet[9] = 54 // wrong source port
        assertFalse(ProxyTester.isUdpProbeReply(packet, packet.size, id))
    }
}
