package chat.supersimple.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlTest {
    @Test fun usesHttpsForServerNames() {
        assertEquals("https://chat.example.test/", serverUrl(" chat.example.test ").toString())
        assertEquals("https://chat.example.test:8443/", serverUrl("https://chat.example.test:8443").toString())
    }

    @Test fun cleartextIsLimitedToLocalServers() {
        listOf("127.0.0.1:18081", "10.0.2.2", "172.18.0.3", "192.168.10.1", "[fd00::abc]", "chat.local").forEach {
            assertEquals("http", serverUrl("http://$it").scheme)
        }
        listOf("http://chat.example.test", "http://172.32.0.1", "http://localhost.example.test").forEach {
            assertThrows(IllegalArgumentException::class.java) { serverUrl(it) }
        }
    }

    @Test fun serverAddressDefinesAnOrigin() {
        listOf("https://name@chat.example.test", "https://chat.example.test/app", "https://chat.example.test?x=1",
            "https://chat.example.test/#fragment", "ftp://chat.example.test").forEach {
            assertThrows(IllegalArgumentException::class.java) { serverUrl(it) }
        }
        val server = serverUrl("https://chat.example.test")
        assertTrue(server.sameOrigin(serverUrl("https://chat.example.test:443")))
        assertFalse(server.sameOrigin(serverUrl("https://chat.example.test:444")))
    }
}
