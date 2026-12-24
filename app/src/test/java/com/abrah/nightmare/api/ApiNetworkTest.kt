package com.abrah.nightmare.api

import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ local-api-2: "own network only" was judged by the peer's address alone, so on mobile data the carrier's 10.x and
 * 100.64/10 addresses were answered and shown in Settings. A connection that ARRIVES over mobile data is refused now,
 * and its addresses are not shown; every VPN still works, also one that runs over mobile data.
 */
class ApiNetworkTest {
    private fun ip(s: String) = InetAddress.getByName(s)

    private val wifi = ApiNetwork.Net(listOf(ip("192.168.7.4"), ip("fe80::1")), cellular = false, vpn = false)
    private val mobile = ApiNetwork.Net(listOf(ip("10.12.0.7")), cellular = true, vpn = false)
    // ⚠ A VPN over mobile data lists the cellular transport too: its peer still came through the tunnel.
    private val tailnet = ApiNetwork.Net(listOf(ip("100.101.102.103")), cellular = true, vpn = true)
    private val wireguardHome = ApiNetwork.Net(listOf(ip("10.8.0.2")), cellular = false, vpn = true)
    private val nets = listOf(wifi, mobile, tailnet, wireguardHome)

    @Test
    fun onlyMobileDataIsRefusedAndEveryVpnWorks() {
        assertTrue("Wi-Fi", ApiNetwork.allows(cellular = false, vpn = false))
        assertFalse("mobile data", ApiNetwork.allows(cellular = true, vpn = false))
        assertTrue("a VPN over mobile data", ApiNetwork.allows(cellular = true, vpn = true))
        assertTrue("a VPN over Wi-Fi", ApiNetwork.allows(cellular = false, vpn = true))
    }

    @Test
    fun theNetworkThatHoldsTheLocalAddressDecides() {
        assertEquals(false, ApiNetwork.allowsArrival(ip("10.12.0.7"), nets))
        assertEquals(true, ApiNetwork.allowsArrival(ip("192.168.7.4"), nets))
        assertEquals(true, ApiNetwork.allowsArrival(ip("100.101.102.103"), nets))
        assertEquals(true, ApiNetwork.allowsArrival(ip("10.8.0.2"), nets))
        // ⚠ A dual-stack socket may name an IPv4 arrival as ::ffff:a.b.c.d; it is the same address.
        val mapped = ByteArray(16).also { b -> b[10] = -1; b[11] = -1; ip("10.12.0.7").address.copyInto(b, 12) }
        assertEquals(false, ApiNetwork.allowsArrival(Inet6Address.getByAddress(null, mapped, -1), nets))
    }

    @Test
    fun anUnknownNetworkKeepsTheAddressRule() {
        assertNull("loopback is on no network", ApiNetwork.allowsArrival(ip("127.0.0.1"), nets))
        assertNull("a hotspot's own address is on no network", ApiNetwork.allowsArrival(ip("192.168.43.1"), nets))
        assertNull("the lookup failed", ApiNetwork.allowsArrival(ip("10.12.0.7"), null))
    }

    @Test
    fun settingsLeavesMobileDataAddressesOut() {
        val own = listOf("192.168.7.4", "fe80::1", "10.12.0.7", "100.101.102.103", "10.8.0.2", "192.168.43.1", "8.8.8.8").map(::ip)
        assertEquals(listOf("192.168.7.4", "100.101.102.103", "10.8.0.2", "192.168.43.1"), ApiNetwork.shown(own, nets))
        // ⚠ With no lookup, the list is what it was: the address rule alone.
        assertEquals(
            listOf("192.168.7.4", "10.12.0.7", "100.101.102.103", "10.8.0.2", "192.168.43.1"),
            ApiNetwork.shown(own, null),
        )
    }

    @Test(timeout = 30_000)
    fun aConnectionThatArrivedOnARefusedNetworkIsClosedUnanswered() {
        val asked = CopyOnWriteArrayList<InetAddress>()
        val dropped = CopyOnWriteArrayList<String>()
        val s = MiniHttp(0, { _, r -> r.json(200, "{}") }, arrived = { asked += it; false }, onDrop = { dropped += it })
        s.start()
        try {
            Socket("127.0.0.1", s.boundPort).use { c ->
                c.soTimeout = 5_000
                c.getOutputStream().apply { write("GET /info HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); flush() }
                val first = try { c.getInputStream().read() } catch (e: SocketException) { -1 }
                assertEquals("closed with no answer", -1, first)
            }
            assertTrue("asked with the connection's own end", asked.single().isLoopbackAddress)
            assertTrue(dropped.toString(), dropped.single().contains("mobile data"))
        } finally {
            s.stop()
        }
    }

    @Test(timeout = 30_000)
    fun aLookupThatThrowsServesAsBefore() {
        val s = MiniHttp(0, { _, r -> r.json(200, "{}") }, arrived = { throw SecurityException("no ACCESS_NETWORK_STATE") })
        s.start()
        try {
            Socket("127.0.0.1", s.boundPort).use { c ->
                c.soTimeout = 5_000
                c.getOutputStream().apply { write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); flush() }
                val answer = c.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(answer, answer.startsWith("HTTP/1.1 200"))
            }
        } finally {
            s.stop()
        }
    }
}
