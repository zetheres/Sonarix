package com.sonarix.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max

private const val FRAME_MS = 10f

/** Peak of 16-bit little-endian PCM, 0..1 (sampled for speed). */
fun peak16(b: ByteArray, step: Int = 8): Float {
    var pk = 0
    var i = 0
    while (i + 1 < b.size) {
        val v = (b[i].toInt() and 0xFF) or (b[i + 1].toInt() shl 8)
        val a = abs(v)
        if (a > pk) pk = a
        i += step
    }
    return pk / 32768f
}

class NeedPassword(val pc: String) : Exception("Password needed")
class AuthFailed(val wasPassword: Boolean, val pc: String) : Exception("Password rejected")

/** One connection to the PC (auto-reconnects). Runs until [shutdown]. */
class Session(ctx: Context, private val onEnd: () -> Unit) : Thread("sonarix-session") {
    companion object {
        @Volatile var current: Session? = null
    }

    private val appCtx: Context = ctx.applicationContext
    private val prefs = Prefs(appCtx)
    @Volatile private var running = true
    @Volatile private var sock: Socket? = null
    @Volatile private var sender: ((Int, ByteArray) -> Unit)? = null

    fun shutdown() {
        running = false
        try { sock?.close() } catch (_: Exception) {}
        interrupt()
    }

    /** Mute / unmute the PC speakers. The PC keeps the master state and echoes it back to every screen. */
    fun setMutePc(v: Boolean) {
        val s = sender ?: return
        Thread {
            try { s(Proto.CTRL, JSONObject().put("mute_pc", v).toString().toByteArray()) } catch (_: Exception) {}
        }.start()
    }

    override fun run() {
        current = this
        var stop = false
        while (running && !stop) {
            Stats.state = Stats.CONNECTING
            try {
                connectOnce()
            } catch (e: NeedPassword) {
                Stats.pcName = e.pc
                Stats.passwordError = ""
                Stats.state = Stats.NEED_PASSWORD
                stop = true
            } catch (e: AuthFailed) {
                Stats.pcName = e.pc
                Stats.passwordError = if (e.wasPassword) "Wrong password. Try again." else "The password on the PC changed. Enter the new one."
                Stats.state = Stats.NEED_PASSWORD
                stop = true
            } catch (e: Exception) {
                if (running) {
                    Stats.message = friendly(e)
                    if (e is ConnectException || e is SocketTimeoutException || e is NoRouteToHostException) tryRediscover()
                }
            }
            if (!running || stop) break
            if (!prefs.autoReconnect) {
                Stats.state = Stats.ERROR
                break
            }
            Stats.state = Stats.RETRY
            try { sleep(1500) } catch (_: InterruptedException) {}
        }
        if (!running) Stats.state = Stats.IDLE
        if (current === this) current = null
        onEnd()
    }

    /** The PC got a new IP from the router? Find it again by its id and carry on. */
    private fun tryRediscover() {
        if (prefs.transport != "wifi" || prefs.lastSid.isEmpty()) return
        try {
            val f = Discovery.find(appCtx, 1500).firstOrNull { it.sid == prefs.lastSid } ?: return
            if (f.ip != prefs.host) {
                prefs.host = f.ip
                Stats.message = "PC moved to ${f.ip}"
            }
            prefs.port = f.port
        } catch (_: Exception) {}
    }

    private fun friendly(e: Exception): String = when (e) {
        is ConnectException, is SocketTimeoutException ->
            "Can't reach the PC. Is Sonarix PC running? Same Wi-Fi? Check IP / USB."
        is java.io.EOFException, is java.net.SocketException ->
            "Connection lost. Retrying..."
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun readFrame(inp: DataInputStream): Pair<Int, ByteArray> {
        val type = inp.readUnsignedByte()
        val len = inp.readInt()
        if (len < 0 || len > 4_000_000) throw IOException("Bad frame")
        val b = ByteArray(len)
        inp.readFully(b)
        return Pair(type, b)
    }

    private fun connectOnce() {
        val usb = prefs.transport == "usb"
        val host = if (usb) "127.0.0.1" else prefs.host.trim()
        if (host.isEmpty()) throw IOException("Enter the PC IP address first")
        val mode = prefs.mode
        val quality = prefs.quality
        val micRate = when (quality) { "studio" -> 48000; "balanced" -> 22050; else -> 16000 }

        val s = Socket()
        sock = s
        val alive = AtomicBoolean(true)
        val bytesIn = AtomicLong()
        val bytesOut = AtomicLong()
        var player: Player? = null
        var mic: Mic? = null
        try {
            s.tcpNoDelay = true
            s.keepAlive = true
            if (!usb) {
                // keep LAN traffic on Wi-Fi even if Android prefers mobile data
                try { Net.pick(appCtx, host)?.bindSocket(s) } catch (_: Exception) {}
            }
            s.connect(InetSocketAddress(host, prefs.port), 4000)
            s.soTimeout = 8000
            val inp = DataInputStream(BufferedInputStream(s.getInputStream(), 32768))
            val out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 32768))
            val wlock = Any()
            val send: (Int, ByteArray) -> Unit = { t, p ->
                synchronized(wlock) {
                    out.writeByte(t)
                    out.writeInt(p.size)
                    out.write(p)
                    out.flush()
                }
                bytesOut.addAndGet(p.size + 5L)
            }

            val hello = JSONObject()
                .put("app", "sonarix").put("proto", Proto.VERSION).put("mode", mode).put("quality", quality)
                .put("mic_rate", micRate).put("name", Build.MODEL)
            send(Proto.HELLO, hello.toString().toByteArray())

            // ---- password login (one-time password entry, then the saved key is used)
            val (firstType, firstPayload) = readFrame(inp)
            if (firstType == Proto.BYE) throw IOException(byeText(String(firstPayload)))
            if (firstType != Proto.AUTH_REQ) throw IOException("The PC app is outdated. Update Sonarix on the PC.")
            val req = JSONObject(String(firstPayload))
            val sid = req.optString("sid")
            val pcName = req.optString("name", host)
            val nonce = req.getString("nonce")
            val salt = req.getString("salt")
            val saved = prefs.keyFor(sid)
            val usedPassword = saved == null
            val keyHex: String = saved ?: run {
                val pw = Stats.pendingPassword ?: throw NeedPassword(pcName)
                Stats.pendingPassword = null
                Auth.deriveKey(pw, salt)
            }
            val cn = Auth.randomHex(16)
            send(
                Proto.AUTH,
                JSONObject().put("cnonce", cn).put("proof", Auth.proof(keyHex, "C", nonce, cn)).toString().toByteArray()
            )

            var cfgObj: JSONObject? = null
            while (cfgObj == null) {
                val (type, payload) = readFrame(inp)
                if (type == Proto.CONFIG) {
                    cfgObj = JSONObject(String(payload))
                } else if (type == Proto.BYE) {
                    val m = String(payload)
                    if (m.startsWith("AUTH_FAILED")) {
                        prefs.removeKey(sid)
                        throw AuthFailed(usedPassword, pcName)
                    }
                    throw IOException(byeText(m))
                }
            }
            val cfg: JSONObject = cfgObj
            if (cfg.optString("proof") != Auth.proof(keyHex, "S", nonce, cn)) {
                throw IOException("Could not verify the PC. Wrong server?")
            }
            if (usedPassword) prefs.saveKey(sid, keyHex)
            prefs.lastSid = sid

            val rate = cfg.optInt("rate", 48000)
            val ch = cfg.optInt("channels", 2)

            Stats.resetLive()
            Stats.rate = rate
            Stats.channels = ch
            Stats.serverName = cfg.optString("server", host)
            Stats.mode = mode
            Stats.mutePc = cfg.optBoolean("mute_pc", true)
            Stats.connectedAt = System.currentTimeMillis()
            Stats.message = ""
            Stats.state = Stats.CONNECTED
            sender = send

            if (mode == "play" || mode == "both") {
                player = Player(rate, ch, prefs).also { it.start() }
            }
            if (mode == "mic" || mode == "both") {
                mic = Mic(micRate, send, alive).also { it.start() }
            }

            val pl = player
            thread(name = "sonarix-stats", isDaemon = true) {
                var lastT = System.nanoTime()
                var lastIn = 0L
                var lastOut = 0L
                try {
                    while (alive.get()) {
                        send(Proto.PING, ByteBuffer.allocate(8).putLong(System.nanoTime()).array())
                        Thread.sleep(500)
                        val now = System.nanoTime()
                        val dt = (now - lastT) / 1e9f
                        val bi = bytesIn.get()
                        val bo = bytesOut.get()
                        Stats.kbpsIn = (bi - lastIn) * 8f / 1000f / dt
                        Stats.kbpsOut = (bo - lastOut) * 8f / 1000f / dt
                        lastT = now; lastIn = bi; lastOut = bo
                        val buf = pl?.queuedMs() ?: 0f
                        Stats.bufferMs = buf
                        val lat = (if (pl != null) buf + Stats.outputMs else 0f) + Stats.rttMs / 2f + FRAME_MS
                        Stats.latencyMs = lat
                        Stats.pushLat(lat)
                        val j = JSONObject()
                            .put("rtt", Stats.rttMs.toDouble()).put("buf", buf.toDouble())
                            .put("out", Stats.outputMs.toDouble()).put("lat", lat.toDouble())
                            .put("under", Stats.underruns).put("drop", Stats.dropped)
                            .put("kbps", Stats.kbpsIn.toDouble())
                        send(Proto.STATS, j.toString().toByteArray())
                    }
                } catch (_: Exception) {
                }
            }

            s.soTimeout = 6000
            while (running) {
                val (type, p) = readFrame(inp)
                when (type) {
                    Proto.AUDIO -> {
                        bytesIn.addAndGet(p.size + 5L)
                        pl?.offer(p)
                    }
                    Proto.PONG -> if (p.size >= 8) {
                        val rtt = (System.nanoTime() - ByteBuffer.wrap(p).long) / 1e6f
                        Stats.rttMs = if (Stats.rttMs == 0f) rtt else Stats.rttMs * 0.7f + rtt * 0.3f
                        Stats.pushRtt(rtt)
                    }
                    Proto.CTRL -> {
                        val j = JSONObject(String(p))
                        if (j.has("mute_pc")) Stats.mutePc = j.getBoolean("mute_pc")
                    }
                    Proto.BYE -> {
                        Stats.message = "PC closed the connection"
                        return
                    }
                }
            }
        } finally {
            alive.set(false)
            sender = null
            player?.shutdown()
            mic?.shutdown()
            try { s.close() } catch (_: Exception) {}
            sock = null
        }
    }

    private fun byeText(m: String): String = when {
        m.startsWith("AUTH_LOCKED") -> "Too many wrong passwords. Wait a minute and try again."
        m.isEmpty() -> "PC closed the connection"
        else -> m
    }
}

/** Jitter buffer + low-latency AudioTrack output. */
class Player(private val rate: Int, private val channels: Int, private val prefs: Prefs) : Thread("sonarix-player") {
    @Volatile private var running = true
    private val queue = LinkedBlockingDeque<ByteArray>()
    private val queuedBytes = AtomicInteger(0)
    private val bytesPerMs = rate * channels * 2 / 1000f

    fun offer(b: ByteArray) {
        queue.offerLast(b)
        queuedBytes.addAndGet(b.size)
    }

    fun queuedMs(): Float = queuedBytes.get() / bytesPerMs
    fun shutdown() { running = false; interrupt() }

    override fun run() {
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val frameBytes = channels * 2
        var want = max((prefs.outputMs * bytesPerMs).toInt(), minBuf)
        want -= want % frameBytes
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(mask)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(want)
            .build()
        Stats.outputMs = track.bufferSizeInFrames * 1000f / rate
        var primed = false
        var lastVol = -1
        try {
            while (running) {
                val jitter = prefs.jitterMs
                val vol = prefs.volume
                if (vol != lastVol) { track.setVolume(vol / 100f); lastVol = vol }
                if (!primed) {
                    if (queuedMs() >= jitter) { track.play(); primed = true }
                    else { sleep(4); continue }
                }
                val chunk = queue.poll(60, TimeUnit.MILLISECONDS)
                if (chunk == null) {            // PC went silent / network gap
                    if (primed) {
                        Stats.underruns++
                        track.pause(); track.flush()
                        primed = false
                        Stats.level = 0f
                    }
                    continue
                }
                queuedBytes.addAndGet(-chunk.size)
                // stay close to the target: drop the oldest audio if we fell behind
                while (queuedMs() > jitter + max(120, jitter)) {
                    val d = queue.pollFirst() ?: break
                    queuedBytes.addAndGet(-d.size)
                    Stats.dropped++
                }
                Stats.level = max(peak16(chunk), Stats.level * 0.9f)
                track.write(chunk, 0, chunk.size)
            }
        } catch (_: InterruptedException) {
        } catch (_: Exception) {
        } finally {
            try { track.stop() } catch (_: Exception) {}
            track.release()
        }
    }
}

/** Phone microphone -> PC. */
class Mic(
    private val rate: Int,
    private val send: (Int, ByteArray) -> Unit,
    private val alive: AtomicBoolean
) : Thread("sonarix-mic") {
    @Volatile private var running = true
    fun shutdown() { running = false }

    @SuppressLint("MissingPermission")
    override fun run() {
        val frame = rate / 100 * 2
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, max(minBuf, frame * 4)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Stats.message = "Microphone unavailable (permission?)"
            rec.release()
            return
        }
        try {
            rec.startRecording()
            val buf = ByteArray(frame)
            while (running && alive.get()) {
                var got = 0
                while (got < frame && running) {
                    val n = rec.read(buf, got, frame - got)
                    if (n <= 0) { running = false; break }
                    got += n
                }
                if (got < frame) break
                Stats.micLevel = max(peak16(buf, 4), Stats.micLevel * 0.9f)
                send(Proto.AUDIO, buf.copyOf())
            }
        } catch (_: Exception) {
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
        }
    }
}
