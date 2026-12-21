package com.sonarix.app

import android.content.Context
import android.net.wifi.WifiManager
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/** Finds Sonarix PC on the local Wi-Fi with a UDP broadcast. */
object Discovery {
    data class Found(val ip: String, val name: String, val port: Int, val viaUsb: Boolean = false, val sid: String = "")

    /** USB: the PC forwards its port to the phone (adb reverse), so ask 127.0.0.1 who is there. */
    fun findUsb(port: Int): Found? {
        try {
            val s = Socket()
            try {
                s.connect(InetSocketAddress("127.0.0.1", port), 1500)
                s.soTimeout = 2500
                val out = DataOutputStream(s.getOutputStream())
                val hello = JSONObject().put("app", "sonarix").put("probe", true).toString().toByteArray()
                out.writeByte(Proto.HELLO)
                out.writeInt(hello.size)
                out.write(hello)
                out.flush()
                val inp = DataInputStream(s.getInputStream())
                val type = inp.readUnsignedByte()
                val len = inp.readInt()
                if (type != Proto.CONFIG || len < 0 || len > 65536) return null
                val b = ByteArray(len)
                inp.readFully(b)
                val j = JSONObject(String(b))
                if (!j.has("server") && j.optString("app") != "sonarix") return null
                return Found("USB", j.optString("server", "PC"), j.optInt("port", port), true, j.optString("sid"))
            } finally {
                try { s.close() } catch (_: Exception) {}
            }
        } catch (_: Exception) {
            return null
        }
    }

    @Suppress("DEPRECATION")
    fun find(ctx: Context, timeoutMs: Long = 1600): List<Found> {
        val result = LinkedHashMap<String, Found>()
        val ds = DatagramSocket()
        try { Net.pick(ctx, null)?.bindSocket(ds) } catch (_: Exception) {}
        try {
            ds.broadcast = true
            ds.soTimeout = 300
            val msg = "SONARIX?".toByteArray()
            val targets = linkedSetOf("255.255.255.255")
            try {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val d = wm.dhcpInfo
                if (d != null && d.ipAddress != 0) {
                    val b = (d.ipAddress and d.netmask) or d.netmask.inv()
                    targets.add(
                        listOf(b and 0xFF, (b shr 8) and 0xFF, (b shr 16) and 0xFF, (b shr 24) and 0xFF).joinToString(".")
                    )
                }
            } catch (_: Exception) {}
            val end = System.currentTimeMillis() + timeoutMs
            var lastSend = 0L
            val buf = ByteArray(512)
            while (System.currentTimeMillis() < end) {
                if (System.currentTimeMillis() - lastSend > 500) {
                    for (t in targets) {
                        try {
                            ds.send(DatagramPacket(msg, msg.size, InetAddress.getByName(t), Proto.DISCOVERY_PORT))
                        } catch (_: Exception) {}
                    }
                    lastSend = System.currentTimeMillis()
                }
                try {
                    val pk = DatagramPacket(buf, buf.size)
                    ds.receive(pk)
                    val j = JSONObject(String(pk.data, 0, pk.length))
                    if (j.optString("app") == "sonarix") {
                        val ip = pk.address.hostAddress ?: continue
                        result[ip] = Found(ip, j.optString("name", "PC"), j.optInt("port", Proto.PORT), false, j.optString("sid"))
                    }
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {
                }
            }
        } finally {
            ds.close()
        }
        return result.values.toList()
    }
}
