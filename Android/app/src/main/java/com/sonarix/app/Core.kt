package com.sonarix.app

import android.content.Context

/** Wire protocol: [type:1][length:4 big-endian][payload]. Same over Wi-Fi and USB (adb reverse). */
object Proto {
    const val HELLO = 1
    const val CONFIG = 2
    const val AUDIO = 3
    const val PING = 4
    const val PONG = 5
    const val STATS = 6
    const val BYE = 7
    const val AUTH_REQ = 8
    const val AUTH = 9
    const val CTRL = 10
    const val VERSION = 2          // protocol 2 = password login + control messages
    const val PORT = 48000
    const val DISCOVERY_PORT = 48001
}

/** Buffer sizes (ms) that fit each quality preset: Studio = fast network, Saver = weak Wi-Fi. */
object Presets {
    fun jitter(q: String): Int = when (q) { "studio" -> 30; "balanced" -> 50; else -> 90 }
    fun output(q: String): Int = when (q) { "studio" -> 20; "balanced" -> 30; else -> 50 }
}

/** Live numbers shared between the streaming thread and the UI. */
object Stats {
    const val IDLE = 0
    const val CONNECTING = 1
    const val CONNECTED = 2
    const val RETRY = 3
    const val ERROR = 4
    const val NEED_PASSWORD = 5

    @Volatile var state = IDLE
    @Volatile var message = ""
    @Volatile var serverName = ""
    @Volatile var pcName = ""
    @Volatile var passwordError = ""
    @Volatile var pendingPassword: String? = null
    @Volatile var mutePc = true
    @Volatile var mode = "play"
    @Volatile var rate = 0
    @Volatile var channels = 0
    @Volatile var rttMs = 0f
    @Volatile var bufferMs = 0f
    @Volatile var outputMs = 0f
    @Volatile var latencyMs = 0f
    @Volatile var underruns = 0
    @Volatile var dropped = 0
    @Volatile var kbpsIn = 0f
    @Volatile var kbpsOut = 0f
    @Volatile var level = 0f
    @Volatile var micLevel = 0f
    @Volatile var connectedAt = 0L

    private val lat = ArrayDeque<Float>()
    private val rtt = ArrayDeque<Float>()

    fun pushLat(v: Float) = synchronized(lat) { lat.addLast(v); while (lat.size > 120) lat.removeFirst() }
    fun pushRtt(v: Float) = synchronized(rtt) { rtt.addLast(v); while (rtt.size > 120) rtt.removeFirst() }
    fun latHistory(): FloatArray = synchronized(lat) { lat.toFloatArray() }
    fun rttHistory(): FloatArray = synchronized(rtt) { rtt.toFloatArray() }

    fun resetLive() {
        rttMs = 0f; bufferMs = 0f; outputMs = 0f; latencyMs = 0f
        underruns = 0; dropped = 0; kbpsIn = 0f; kbpsOut = 0f; level = 0f; micLevel = 0f
        synchronized(lat) { lat.clear() }
        synchronized(rtt) { rtt.clear() }
    }
}

/** User settings (saved on the phone). Jitter buffer and volume are read live by the player. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("sonarix", Context.MODE_PRIVATE)
    private val keys = ctx.getSharedPreferences("sonarix_keys", Context.MODE_PRIVATE)

    /** Login keys of the PCs this phone has been paired with (the password itself is never stored). */
    fun keyFor(sid: String): String? = keys.getString(sid, null)
    fun saveKey(sid: String, keyHex: String) = keys.edit().putString(sid, keyHex).apply()
    fun removeKey(sid: String) = keys.edit().remove(sid).apply()
    var lastSid: String
        get() = sp.getString("last_sid", "") ?: ""
        set(v) = sp.edit().putString("last_sid", v).apply()

    var transport: String
        get() = sp.getString("transport", "wifi") ?: "wifi"
        set(v) = sp.edit().putString("transport", v).apply()
    var host: String
        get() = sp.getString("host", "") ?: ""
        set(v) = sp.edit().putString("host", v).apply()
    var port: Int
        get() = sp.getInt("port", Proto.PORT)
        set(v) = sp.edit().putInt("port", v).apply()
    var mode: String
        get() = sp.getString("mode", "play") ?: "play"
        set(v) = sp.edit().putString("mode", v).apply()
    var quality: String
        get() = sp.getString("quality", "studio") ?: "studio"
        set(v) = sp.edit().putString("quality", v).apply()
    var jitterMs: Int
        get() = sp.getInt("jitter", 30)
        set(v) = sp.edit().putInt("jitter", v).apply()
    var outputMs: Int
        get() = sp.getInt("output", 20)
        set(v) = sp.edit().putInt("output", v).apply()
    var volume: Int
        get() = sp.getInt("volume", 100)
        set(v) = sp.edit().putInt("volume", v).apply()
    var autoReconnect: Boolean
        get() = sp.getBoolean("auto", true)
        set(v) = sp.edit().putBoolean("auto", v).apply()
}
