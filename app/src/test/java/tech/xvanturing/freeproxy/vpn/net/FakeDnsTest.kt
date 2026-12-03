package tech.xvanturing.freeproxy.vpn.net

import org.junit.Assert.*
import org.junit.Test

class FakeDnsTest {
    private fun query(name: String, type: Int = 1): ByteArray = byteArrayOf(
        0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0,
    ) + name.split('.').flatMap { listOf(it.length.toByte()) + it.encodeToByteArray().toList() }.toByteArray() +
        byteArrayOf(0, 0, type.toByte(), 0, 1)

    @Test fun stableMappingRestoresOriginalDomain() {
        fun address(name: String): Int {
            val response = FakeDns.answer(query(name))!!
            assertEquals(0x1234, response.u16(0))
            return DnsMessage.readAnswers(response, 0, response.size).single().second
        }
        val first = address("Example.COM")
        assertTrue(FakeDns.isFake(first))
        assertEquals("example.com", FakeDns.lookup(first))
        assertEquals(first, address("example.com"))
        assertNotEquals(first, address("example.net"))
        assertNull(FakeDns.lookup(0xc6120001.toInt())) // reserved DNS address, never a target
    }

    @Test fun noIpv6AnswerAndInvalidNamesNeverBecomeProxyTargets() {
        val response = FakeDns.answer(query("example.com", DnsQuestion.TYPE_AAAA))!!
        assertEquals(0, response.u16(6))
        assertEquals(0, response.u16(2) and 15)
        assertNull(FakeDns.answer(query("bad\r\nHost.example")))
        assertNull(FakeDns.answer(byteArrayOf(1, 2)))
    }
}
