package com.orcamobile.core.printer

import com.orcamobile.core.model.PrinterReach
import com.orcamobile.core.printer.elegoo.SdcpConnection
import com.orcamobile.core.printer.http.IpPrefix
import com.orcamobile.core.printer.http.LanSocketFactory
import com.orcamobile.core.printer.http.LocalNet
import com.orcamobile.core.printer.http.NetworkSnapshot
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class NetworkReachTest {
    private fun ip(text: String): InetAddress = InetAddress.getByName(text)

    private fun range(text: String): IpPrefix = text.split("/").let { (address, length) -> IpPrefix(ip(address), length.toInt()) }

    @Test
    fun `address ranges hold the addresses they cover`() {
        assertTrue(range("192.168.1.0/24").contains(ip("192.168.1.42")))
        assertFalse(range("192.168.1.0/24").contains(ip("192.168.2.42")))
        assertTrue(range("10.0.0.0/8").contains(ip("10.200.3.4")))
        assertTrue(range("100.64.0.0/10").contains(ip("100.101.102.103")))
        assertFalse(range("100.64.0.0/10").contains(ip("100.128.0.1")))
        assertTrue(range("0.0.0.0/0").contains(ip("8.8.8.8")))
        assertTrue(range("fd7a:115c:a1e0::/48").contains(ip("fd7a:115c:a1e0::1")))
        assertFalse(range("192.168.1.0/24").contains(ip("fd7a:115c:a1e0::1")))
        // A phone's own address and its length name its network.
        assertEquals("192.168.1.0/24", range("192.168.1.23/24").toString())
        assertEquals("10.10.0.0/16", range("10.10.7.9/16").toString())
    }

    private val home = range("192.168.1.23/24")
    private val printer = ip("192.168.1.50")

    @Test
    fun `at home the printer is reached over Wi-Fi, a VPN or not`() {
        val atHome = NetworkSnapshot(local = listOf(LocalNet("home wifi", listOf(home))), vpnRoutes = listOf(range("192.168.1.0/24")))
        assertEquals(PrinterReach.HOME, atHome.reachOf(printer))
        assertEquals("home wifi", atHome.localFor(printer))
        assertEquals("192.168.1.0/24", atHome.localRange)
    }

    @Test
    fun `away from home a VPN carrying the home range reaches it, from any Wi-Fi or mobile data`() {
        val tailscale = listOf(range("100.64.0.0/10"), range("192.168.1.0/24"))
        val cafe = NetworkSnapshot(local = listOf(LocalNet("cafe wifi", listOf(range("10.20.30.40/24")))), vpnRoutes = tailscale)
        assertEquals(PrinterReach.REMOTE, cafe.reachOf(printer))
        // Not the café's Wi-Fi: the VPN's route carries it.
        assertNull(cafe.localFor(printer))
        val mobileData = NetworkSnapshot<String>(vpnRoutes = tailscale)
        assertEquals(PrinterReach.REMOTE, mobileData.reachOf(printer))
        // A printer added by its Tailscale address.
        assertEquals(PrinterReach.REMOTE, mobileData.reachOf(ip("100.101.102.103")))
    }

    @Test
    fun `away from home without a VPN for it the printer can't be reached`() {
        val cafe = NetworkSnapshot(local = listOf(LocalNet("cafe wifi", listOf(range("10.20.30.40/24")))))
        assertEquals(PrinterReach.AWAY, cafe.reachOf(printer))
        val otherVpn = NetworkSnapshot<String>(vpnRoutes = listOf(range("10.8.0.0/24")))
        assertEquals(PrinterReach.AWAY, otherVpn.reachOf(printer))
        assertEquals(PrinterReach.UNKNOWN, cafe.reachOf(ip("203.0.113.9")))
    }

    @Test
    fun `sockets are bound only to the Wi-Fi the address is on`() {
        val snapshot = NetworkSnapshot(local = listOf(LocalNet("cafe wifi", listOf(range("10.20.30.40/24")))))
        val bound = mutableListOf<Socket>()
        val factory = LanSocketFactory<String>(localNetworkFor = { snapshot.localFor(it) }) { _, socket -> bound += socket }
        // The home printer seen from the café: the default route, which a VPN carries.
        runCatching { factory.createSocket().connect(InetSocketAddress("192.168.1.50", 9), 1) }
        assertTrue(bound.isEmpty())
        // Something on the café's own network: its Wi-Fi.
        val local = factory.createSocket()
        runCatching { local.connect(InetSocketAddress("10.20.30.99", 9), 1) }
        assertEquals(listOf(local), bound)
    }

    @Test
    fun `the camera stream is reached on the printer's saved host`() {
        assertEquals("http://192.168.1.50:3031/video", SdcpConnection.streamUrl("192.168.1.50:3031/video", "192.168.1.50"))
        assertEquals("http://printer.tailnet.ts.net:3031/video", SdcpConnection.streamUrl("192.168.1.50:3031/video", "printer.tailnet.ts.net"))
        assertEquals("http://100.70.1.2:3031/video?x=1", SdcpConnection.streamUrl("http://192.168.1.50:3031/video?x=1", "100.70.1.2"))
    }
}
