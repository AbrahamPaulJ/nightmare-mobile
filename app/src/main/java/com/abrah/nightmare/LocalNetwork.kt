package com.abrah.nightmare

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.net.InetAddress
import java.net.URI

/**
 * ⭐⭐ Android 17's local network permission. An app that targets SDK 37 reaches no device on the Wi-Fi, and no device
 * there reaches it, until the person allows "Nearby devices" (`docs/DEVICES.md` §8). ⚠ A blocked connection is not
 * refused, it times out, so whoever is about to use the network asks here first.
 *
 * ⚠ Three things of ours use it: the API's clients (`api/ApiService`), an agent model on a PC at home ("Other"), and
 * a download address on the LAN. Loopback (the backend) and the internet need nothing, nor does a VPN such as Tailscale.
 */
object LocalNetwork {

    /** ⚠ The literal: `Manifest.permission.ACCESS_LOCAL_NETWORK` exists only from compileSdk 37. */
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    /** ⭐ Whether the app may use the local network now. Before Android 17 INTERNET is enough. */
    fun allowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 37 || ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** ⭐ Whether [url] is on the local network and the app may not go there yet. */
    fun blocked(ctx: Context, url: String): Boolean = isLan(url) && !allowed(ctx)

    /** ⭐ Whether something the person left on needs it: the API, the agent's own server, a download address. */
    fun inUse(ctx: Context): Boolean =
        com.abrah.nightmare.api.ApiSettings.enabled(ctx) || isLan(Prefs.downloadBase) ||
            isLan(com.abrah.nightmare.agent.AgentConfig.load(ctx).baseUrl)

    /**
     * ⚠ Pure, no DNS: whether [url]'s host is a device on the local network, i.e. a private or link-local address, a
     * `.local` name, or a bare name ("my-pc"). Not loopback, and not 100.64/10: on a phone that is a tailnet, a VPN.
     */
    fun isLan(url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (!isLiteral(host)) return host != "localhost" && (host.endsWith(".local") || '.' !in host)
        val a = addressIn(host) ?: return false
        return a.isSiteLocalAddress || a.isLinkLocalAddress || (a.address.size == 16 && (a.address[0].toInt() and 0xFE) == 0xFC)
    }

    /**
     * ⭐ Whether plain http is fine for [url]'s host: this phone itself, the local network ([isLan]), or a tailnet (100.64/10), which encrypts
     * by itself. ⚠ Pure, no DNS. ⚠⚠ Any other address in numbers is on the internet: a key sent there over http can be read on the way.
     */
    fun isNear(url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (host == "localhost" || isLan(url)) return true
        val a = addressIn(host) ?: return false
        return a.isLoopbackAddress ||
            (a.address.size == 4 && a.address[0].toInt() == 100 && (a.address[1].toInt() and 0xC0) == 0x40)
    }

    private fun hostOf(url: String): String? =
        runCatching { URI(url.trim()).host }.getOrNull()?.removeSurrounding("[", "]")?.lowercase()?.takeIf { it.isNotEmpty() }

    private fun isLiteral(host: String) = ':' in host || host.all { it.isDigit() || it == '.' }

    /** ⚠ Only a [host] in numbers: a name would be looked up. */
    private fun addressIn(host: String): InetAddress? =
        host.takeIf(::isLiteral)?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }
}
