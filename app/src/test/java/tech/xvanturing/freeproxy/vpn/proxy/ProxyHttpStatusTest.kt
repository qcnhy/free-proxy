package tech.xvanturing.freeproxy.vpn.proxy

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ProxyHttpStatusTest {
    @Test fun readsTargetResponseStatus() {
        assertEquals(200, status("HTTP/1.1 200 OK\r\n"))
        assertEquals(204, status("HTTP/1.1 204 No Content\r\n"))
        assertEquals(503, status("HTTP/1.0 503 Service Unavailable\r\n"))
    }

    @Test fun rejectsIncompleteOrNonHttpResponse() {
        assertThrows(IOException::class.java) { status("HTTP/1.1 200") }
        assertThrows(IOException::class.java) { status("garbage\r\n") }
    }

    private fun status(line: String): Int = ProxyTester.readHttpStatus(line.byteInputStream())
}
