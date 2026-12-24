package com.abrah.nightmare.api

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * ⭐⭐ local-api-2: which network a connection ARRIVED on. [MiniHttp.isLocalPeer] judges the peer's address alone, and
 * on mobile data the carrier's private 10.x and 100.64/10 addresses passed it, so another subscriber could reach the
 * API, and Settings showed the carrier's address as one to use. Now a connection that arrives over mobile data is
 * refused, and those addresses are not shown. ⚠ Every VPN keeps working (Tailscale, ZeroTier, WireGuard): a VPN's
 * network says cellular too when it runs over mobile data, but its peer came through the tunnel.
 *
 * ⚠ The decision is pure ([allows], [allowsArrival], [shown]); [networks] is the thin Android lookup around it. If the
 * lookup fails, or no network holds the address, today's rule (the address alone) decides.
 */
object ApiNetwork {

    /** One network as ConnectivityManager sees it: its own addresses and two of its transports. */
    class Net(val addresses: List<InetAddress>, val cellular: Boolean, val vpn: Boolean)

    /** ⭐ Pure: mobile data is refused, unless the network is a VPN (its peer came through the tunnel). */
    fun allows(cellular: Boolean, vpn: Boolean): Boolean = vpn || !cellular

    /**
     * ⭐ Pure: whether a connection whose local end is [local] may be served, by the network that holds that address.
     * Null: [nets] is unknown (null) or no network holds [local] (loopback, a hotspot's own address), so the address
     * rule alone decides, as before.
     */
    fun allowsArrival(local: InetAddress, nets: List<Net>?): Boolean? {
        val key = plain(local).address
        val holders = nets.orEmpty().filter { n -> n.addresses.any { plain(it).address.contentEquals(key) } }
        if (holders.isEmpty()) return null
        return holders.any { allows(it.cellular, it.vpn) }
    }

    /**
     * ⭐ Pure: the addresses Settings and the notification show, from the phone's own [candidates]: IPv4 addresses the
     * address rule accepts, less those on mobile data.
     */
    fun shown(candidates: List<InetAddress>, nets: List<Net>?): List<String> =
        candidates.filterIsInstance<Inet4Address>()
            .filter { MiniHttp.isLocalPeer(it) && allowsArrival(it, nets) != false }
            .map { it.hostAddress.orEmpty() }
            .distinct()

    /** ⚠ An IPv4-mapped IPv6 address (`::ffff:a.b.c.d`, what a dual-stack socket may report) as its IPv4 address. */
    private fun plain(a: InetAddress): InetAddress {
        val b = a.address
        val mapped = b.size == 16 && (0 until 10).all { b[it].toInt() == 0 } && b[10].toInt() == -1 && b[11].toInt() == -1
        return if (mapped) InetAddress.getByAddress(b.copyOfRange(12, 16)) else a
    }

    /**
     * ⚠ The Android side, kept thin: every network with its addresses and transports (needs ACCESS_NETWORK_STATE).
     * Null when the lookup fails, so the address rule decides alone.
     */
    @Suppress("DEPRECATION") // allNetworks: the one call that lists every network at once, VPNs included.
    fun networks(ctx: Context): List<Net>? = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return@runCatching null
        cm.allNetworks.mapNotNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
            val link = cm.getLinkProperties(n) ?: return@mapNotNull null
            Net(
                link.linkAddresses.map { it.address },
                cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            )
        }
    }.getOrNull()

    /** ⭐ For [MiniHttp]: may a connection that arrived at [local] be served. Unknown = yes (the address rule stands). */
    fun mayArriveAt(ctx: Context, local: InetAddress): Boolean = allowsArrival(local, networks(ctx)) != false

    /** ⭐ The phone's addresses a client on the Wi-Fi or a VPN would use: what Settings and the notification show. */
    fun addresses(ctx: Context): List<String> = runCatching {
        val own = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
        shown(own, networks(ctx))
    }.getOrDefault(emptyList())
}
