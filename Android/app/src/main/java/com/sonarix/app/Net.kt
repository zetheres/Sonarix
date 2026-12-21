package com.sonarix.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address

/**
 * Makes LAN traffic use the Wi-Fi network even when Android prefers mobile data
 * (typical when the Wi-Fi has no internet). Returns null = use the default route.
 */
object Net {
    private fun ipToInt(a: ByteArray): Int =
        ((a[0].toInt() and 0xFF) shl 24) or ((a[1].toInt() and 0xFF) shl 16) or
            ((a[2].toInt() and 0xFF) shl 8) or (a[3].toInt() and 0xFF)

    private fun parseIp(h: String): Int? {
        val p = h.trim().split(".")
        if (p.size != 4) return null
        var r = 0
        for (x in p) {
            val v = x.toIntOrNull()
            if (v == null || v < 0 || v > 255) return null
            r = (r shl 8) or v
        }
        return r
    }

    /** hostIp given: the network whose subnet contains it. hostIp null: the Wi-Fi network (for broadcast). */
    @Suppress("DEPRECATION")
    fun pick(ctx: Context, hostIp: String?): Network? {
        try {
            val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val target: Int? = if (hostIp != null) parseIp(hostIp) else null
            var wifi: Network? = null
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                val props = cm.getLinkProperties(n) ?: continue
                if (target != null) {
                    for (la in props.linkAddresses) {
                        val a = la.address as? Inet4Address ?: continue
                        val pre = la.prefixLength
                        val mask = if (pre <= 0) 0 else (-1 shl (32 - pre))
                        if ((ipToInt(a.address) and mask) == (target and mask)) return n
                    }
                } else if (wifi == null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    wifi = n
                }
            }
            return wifi
        } catch (_: Exception) {
            return null
        }
    }
}
