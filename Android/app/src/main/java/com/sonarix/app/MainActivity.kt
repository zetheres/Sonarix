package com.sonarix.app

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var statusTv: TextView
    private lateinit var subTv: TextView
    private lateinit var connectBtn: TextView
    private lateinit var manualBox: LinearLayout
    private lateinit var pcList: LinearLayout
    private lateinit var findBtn: FindButton
    private lateinit var jitterRow: SliderRow
    private lateinit var outputRow: SliderRow
    private var selectedIp: String? = null
    private var finding = false
    private lateinit var usbHint: TextView
    private lateinit var hostEt: EditText
    private lateinit var portEt: EditText
    private lateinit var applyHint: TextView
    private lateinit var graph: GraphView
    private lateinit var meterPc: MeterView
    private lateinit var meterMic: MeterView
    private val tiles = LinkedHashMap<String, Tile>()
    private var dirty = false
    private lateinit var muteCard: LinearLayout
    private lateinit var muteSwitch: Switch
    private var muteProgrammatic = false
    private lateinit var updStatus: TextView
    private lateinit var updBtn: TextView
    private var updateInfo: Updater.Info? = null
    private var updating = false
    private var pwDialog: Dialog? = null

    companion object {
        private var checkedOnce = false          // silent update check: once per app start
    }

    private val installReceiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(confirm)
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> {}
                else -> {
                    toast("Update failed: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"))
                    updBtn.text = "Retry update"
                }
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 250)
        }
    }

    private fun active() =
        Stats.state == Stats.CONNECTING || Stats.state == Stats.CONNECTED || Stats.state == Stats.RETRY

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(build())
        updateTransportUi()
        val f = IntentFilter(Updater.ACTION_RESULT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installReceiver, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(installReceiver, f)
        if (!checkedOnce) {                       // silent check in the background; only a popup if there is news
            checkedOnce = true
            checkUpdates(false)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try { unregisterReceiver(installReceiver) } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        if (::hostEt.isInitialized && !hostEt.hasFocus() && hostEt.text.toString() != prefs.host) hostEt.setText(prefs.host)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        saveFields()
    }

    // ------------------------------------------------------------------ UI
    private fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }

    private fun field(hint: String, text: String, number: Boolean): EditText = EditText(this).apply {
        setText(text)
        this.hint = hint
        setSingleLine()
        setTextColor(C.TXT)
        setHintTextColor(C.MUTED)
        textSize = 15f
        inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        background = rounded(C.BG2, dp(10).toFloat(), C.STROKE, dp(1))
        setPadding(dp(12), dp(11), dp(12), dp(11))
    }

    private fun build(): View {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(C.BG)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(20), dp(16), dp(28))
        scroll.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // header
        val header = LinearLayout(this)
        header.gravity = Gravity.CENTER_VERTICAL
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.ic_bars)
        logo.background = accentGradient(dp(14).toFloat())
        logo.setPadding(dp(10), dp(10), dp(10), dp(10))
        header.addView(logo, LinearLayout.LayoutParams(dp(50), dp(50)))
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        titles.setPadding(dp(14), 0, 0, 0)
        titles.addView(label("Sonarix", 26f, C.TXT, true))
        titles.addView(label("Wireless audio bridge", 12f, C.MUTED))
        header.addView(titles)
        root.addView(header, lp())

        // connection card
        val conn = card("Connection")
        statusTv = label("Not connected", 20f, C.MUTED, true)
        subTv = label("Tap Connect to start", 12f, C.MUTED)
        conn.addView(statusTv)
        conn.addView(subTv, lp(top = 2))
        conn.addView(Segmented(this, listOf("wifi" to "Wi-Fi", "usb" to "USB"), prefs.transport) {
            prefs.transport = it
            clearFound()
            updateTransportUi()
            markDirty()
        }, lp(top = 14))

        findBtn = FindButton(this) { findPc() }
        conn.addView(findBtn, lp(top = 14))
        pcList = LinearLayout(this)
        pcList.orientation = LinearLayout.VERTICAL
        pcList.visibility = View.GONE
        conn.addView(pcList, lp(top = 2))
        usbHint = label("USB: plug in the cable, turn on USB debugging and switch on USB mode in Sonarix PC, then tap Find PC.", 12f, C.MUTED)
        conn.addView(usbHint, lp(top = 12))

        manualBox = LinearLayout(this)
        manualBox.orientation = LinearLayout.VERTICAL
        manualBox.addView(label("Or enter the PC IP manually", 12f, C.MUTED))
        val manualRow = LinearLayout(this)
        hostEt = field("PC IP  (e.g. 192.168.1.5)", prefs.host, false)
        portEt = field("Port", prefs.port.toString(), true)
        manualRow.addView(hostEt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        manualRow.addView(portEt, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
        manualBox.addView(manualRow, lp(top = 6))
        conn.addView(manualBox, lp(top = 14))

        connectBtn = label("Connect", 16f, C.DARK_ON_ACC, true)
        connectBtn.gravity = Gravity.CENTER
        connectBtn.setPadding(0, dp(14), 0, dp(14))
        connectBtn.setOnClickListener { onConnectClick() }
        conn.addView(connectBtn, lp(top = 16))
        root.addView(conn, lp(top = 16))

        // live card
        val live = card("Live")
        val names = listOf(
            "Latency (est.)", "Ping", "Jitter buffer", "Output buffer",
            "Bitrate (down / up)", "Gaps / dropped", "Format", "Uptime"
        )
        var rowLayout: LinearLayout? = null
        for ((i, n) in names.withIndex()) {
            if (i % 2 == 0) {
                rowLayout = LinearLayout(this)
                live.addView(rowLayout, lp(top = if (i == 0) 0 else 8))
            }
            val t = Tile(this, n)
            tiles[n] = t
            rowLayout!!.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i % 2 == 1) leftMargin = dp(8)
            })
        }
        live.addView(label("Latency (cyan)  -  Ping (violet)", 11f, C.MUTED), lp(top = 14))
        graph = GraphView(this)
        live.addView(graph, lp(h = dp(110), top = 4))
        live.addView(label("PC audio level", 11f, C.MUTED), lp(top = 12))
        meterPc = MeterView(this)
        live.addView(meterPc, lp(h = dp(10), top = 4))
        live.addView(label("Phone mic level", 11f, C.MUTED), lp(top = 10))
        meterMic = MeterView(this)
        live.addView(meterMic, lp(h = dp(10), top = 4))
        root.addView(live, lp(top = 14))

        // PC sound card (only while connected): same switch as in Sonarix PC
        muteCard = card("PC sound")
        muteSwitch = Switch(this)
        muteSwitch.text = "Mute PC speakers"
        muteSwitch.setTextColor(C.TXT)
        muteSwitch.thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(C.ACC, C.MUTED))
        muteSwitch.trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(dimmed(C.ACC), C.STROKE))
        muteSwitch.setOnCheckedChangeListener { _, on ->
            if (!muteProgrammatic) {
                Stats.mutePc = on
                Session.current?.setMutePc(on)
            }
        }
        muteCard.addView(muteSwitch)
        muteCard.addView(label("On: the PC stays silent and the sound plays only on the phone. Off: it plays on both. It is the same switch as in Sonarix PC.", 12f, C.MUTED), lp(top = 8))
        muteCard.visibility = View.GONE
        root.addView(muteCard, lp(top = 14))

        // mode card
        val modeCard = card("Mode")
        modeCard.addView(Segmented(this, listOf("play" to "PC to Phone", "mic" to "Mic to PC", "both" to "Both"), prefs.mode) {
            prefs.mode = it
            markDirty()
        })
        modeCard.addView(label("Mic to PC sends your phone microphone to the PC (pick a virtual cable on the PC to use it as a mic).", 12f, C.MUTED), lp(top = 10))
        root.addView(modeCard, lp(top = 14))

        // audio card
        val audio = card("Audio settings")
        audio.addView(label("Quality", 13f, C.TXT))
        audio.addView(Segmented(this, listOf("studio" to "Studio", "balanced" to "Balanced", "saver" to "Saver"), prefs.quality) { q ->
            prefs.quality = q
            prefs.jitterMs = Presets.jitter(q)
            prefs.outputMs = Presets.output(q)
            jitterRow.applyValue(prefs.jitterMs)
            outputRow.applyValue(prefs.outputMs)
            markDirty()
        }, lp(top = 6))
        audio.addView(label("Studio: full quality  -  Balanced: half bandwidth  -  Saver: mono, weak Wi-Fi. Changing quality also sets the buffers below (you can still fine-tune them).", 11f, C.MUTED), lp(top = 6))
        jitterRow = SliderRow(this, "Jitter buffer  (live)", 10, 500, prefs.jitterMs, "ms") { prefs.jitterMs = it }
        audio.addView(jitterRow, lp(top = 16))
        audio.addView(label("Lower = less delay, higher = fewer cracks.", 11f, C.MUTED))
        outputRow = SliderRow(this, "Output buffer", 10, 300, prefs.outputMs, "ms") {
            prefs.outputMs = it
            markDirty()
        }
        audio.addView(outputRow, lp(top = 14))
        audio.addView(SliderRow(this, "Volume  (live)", 0, 100, prefs.volume, "%") { prefs.volume = it }, lp(top = 14))
        val sw = Switch(this)
        sw.text = "Auto reconnect"
        sw.setTextColor(C.TXT)
        sw.isChecked = prefs.autoReconnect
        sw.thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(C.ACC, C.MUTED))
        sw.trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(dimmed(C.ACC), C.STROKE))
        sw.setOnCheckedChangeListener { _, on -> prefs.autoReconnect = on }
        audio.addView(sw, lp(top = 16))
        applyHint = label("Reconnect to apply the changed settings.", 12f, C.WARN, true)
        applyHint.visibility = View.GONE
        audio.addView(applyHint, lp(top = 12))
        root.addView(audio, lp(top = 14))

        // updates
        val upd = card("Updates")
        updStatus = label("Sonarix v${Updater.currentVersion(this)}", 13f, C.TXT)
        upd.addView(updStatus)
        updBtn = label("Check for updates", 14f, C.ACC, true)
        updBtn.gravity = Gravity.CENTER
        updBtn.setPadding(0, dp(12), 0, dp(12))
        updBtn.background = rounded(C.BG2, dp(12).toFloat(), C.ACC, dp(1))
        updBtn.setOnClickListener { onUpdateButton() }
        upd.addView(updBtn, lp(top = 12))
        root.addView(upd, lp(top = 14))

        // how to use
        val how = LinearLayout(this)
        how.orientation = LinearLayout.VERTICAL
        fun section(title: String, steps: List<String>, first: Boolean = false) {
            how.addView(label(title, 13f, C.ACC, true), lp(top = if (first) 0 else 14))
            for ((i, s) in steps.withIndex()) how.addView(stepRow(i + 1, s))
        }
        section("Wi-Fi", listOf(
            "Start Sonarix on the PC. It should say Waiting for phone.",
            "Put the phone and the PC on the same Wi-Fi (5 GHz is best).",
            "Choose Wi-Fi above, tap Find PC and pick your PC.",
            "Tap Connect. The first time, type the password shown in Sonarix PC (Setup). The phone remembers it."
        ), true)
        section("USB  (lowest delay)", listOf(
            "Phone: Settings > Developer options > turn on USB debugging.",
            "Plug in a data cable and switch on USB mode in Sonarix PC. Tap Allow on the phone.",
            "Choose USB above, tap Find PC and pick your PC.",
            "Tap Connect. The first time, type the password shown in Sonarix PC (Setup)."
        ))
        section("PC sound", listOf(
            "While the phone is connected the PC stays silent and the sound plays only on the phone.",
            "Use the PC sound switch here or in Sonarix PC. They always match.",
            "If the connection drops, the PC pauses your music before its speakers come back."
        ))
        section("Phone mic as PC mic", listOf(
            "Install the free VB-Cable on the PC and choose CABLE Input in Sonarix PC.",
            "Set Mode to Mic to PC (or Both) and connect.",
            "In Discord / OBS / Zoom choose CABLE Output as the microphone."
        ))
        how.addView(label("Tips", 13f, C.ACC, true), lp(top = 14))
        how.addView(label("Too much delay: use USB, or lower the jitter buffer. Cracking audio: raise it or choose Balanced / Saver. If the PC is not found, allow Sonarix in the Windows Firewall and turn off mobile data.", 12f, C.MUTED), lp(top = 4))
        root.addView(collapsibleCard("How to use", false, how), lp(top = 14))

        // developer
        val dev = card("Developer")
        val devRow = LinearLayout(this)
        devRow.gravity = Gravity.CENTER_VERTICAL
        val av = ImageView(this)
        av.setImageResource(R.drawable.ic_bars)
        av.background = accentGradient(dp(14).toFloat())
        av.setPadding(dp(10), dp(10), dp(10), dp(10))
        devRow.addView(av, LinearLayout.LayoutParams(dp(50), dp(50)))
        val devTxt = LinearLayout(this)
        devTxt.orientation = LinearLayout.VERTICAL
        devTxt.setPadding(dp(14), 0, 0, 0)
        devTxt.addView(label("Zetheres Maverick", 18f, C.TXT, true))
        devTxt.addView(label("Developer of Sonarix", 12f, C.MUTED))
        devRow.addView(devTxt)
        dev.addView(devRow)
        val links = LinearLayout(this)
        links.addView(linkButton("GitHub", "https://github.com/zetheres", false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        links.addView(linkButton("Telegram", "https://t.me/Zetheres", true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        dev.addView(links, lp(top = 14))
        dev.addView(label("github.com/zetheres   -   t.me/Zetheres", 11f, C.MUTED), lp(top = 10))
        root.addView(dev, lp(top = 14))

        return scroll
    }

    private fun linkButton(text: String, url: String, filled: Boolean): TextView {
        val b = label(text, 14f, if (filled) C.DARK_ON_ACC else C.ACC, true)
        b.gravity = Gravity.CENTER
        b.setPadding(0, dp(12), 0, dp(12))
        b.background = if (filled) accentGradient(dp(12).toFloat()) else rounded(C.BG2, dp(12).toFloat(), C.ACC, dp(1))
        b.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Exception) {
                toast("Open $url in your browser")
            }
        }
        return b
    }

    private fun dimmed(c: Int): Int = (c and 0x00FFFFFF) or 0x66000000

    private fun markDirty() {
        if (active()) dirty = true
    }

    private fun updateTransportUi() {
        val usb = prefs.transport == "usb"
        manualBox.visibility = if (usb) View.GONE else View.VISIBLE
        usbHint.visibility = if (usb) View.VISIBLE else View.GONE
    }

    private fun saveFields() {
        if (!::hostEt.isInitialized) return
        prefs.host = hostEt.text.toString().trim()
        prefs.port = portEt.text.toString().toIntOrNull() ?: Proto.PORT
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun clearFound() {
        selectedIp = null
        pcList.removeAllViews()
        pcList.visibility = View.GONE
    }

    private fun showFound(list: List<Discovery.Found>) {
        pcList.removeAllViews()
        pcList.visibility = View.VISIBLE
        if (list.isEmpty()) {
            val usb = prefs.transport == "usb"
            pcList.addView(
                label(
                    if (usb) "No PC found over USB. Is the cable plugged in and USB mode ON in Sonarix PC?"
                    else "No PC found. Same Wi-Fi? Sonarix PC running? Firewall allowed?",
                    12f, C.WARN
                ), lp(top = 8)
            )
            return
        }
        for (f in list) {
            val sub = if (f.viaUsb) "USB cable" else "${f.ip}   -   Wi-Fi"
            pcList.addView(PcItem(this, f.name, sub, f.ip == selectedIp) { selectFound(f, list) }, lp(top = 8))
        }
    }

    private fun selectFound(f: Discovery.Found, list: List<Discovery.Found>) {
        selectedIp = f.ip
        if (!f.viaUsb) hostEt.setText(f.ip)
        portEt.setText(f.port.toString())
        saveFields()
        showFound(list)
    }

    private fun findPc() {
        if (finding) return
        finding = true
        findBtn.setBusy(true)
        saveFields()
        val usb = prefs.transport == "usb"
        val port = prefs.port
        Thread {
            val found: List<Discovery.Found> =
                if (usb) listOfNotNull(Discovery.findUsb(port)) else Discovery.find(this)
            runOnUiThread {
                finding = false
                findBtn.setBusy(false)
                if (usb != (prefs.transport == "usb")) return@runOnUiThread  // mode changed while searching
                selectedIp = found.firstOrNull { it.ip == prefs.host }?.ip
                showFound(found)
                if (found.size == 1) selectFound(found[0], found)
            }
        }.start()
    }

    // ------------------------------------------------------------------ connect / disconnect
    private fun onConnectClick() {
        if (active()) {
            stopService(Intent(this, StreamService::class.java))
            Stats.state = Stats.IDLE
            return
        }
        saveFields()
        if (prefs.transport == "wifi" && prefs.host.isEmpty()) {
            toast("Enter the PC IP, or tap Find PC")
            return
        }
        val need = ArrayList<String>()
        if (prefs.mode != "play" && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 1)
            return
        }
        startStream()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (prefs.mode != "play" && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Microphone permission is needed for Mic mode")
            return
        }
        startStream()
    }

    private fun startStream() {
        dirty = false
        Stats.resetLive()
        Stats.message = ""
        Stats.state = Stats.CONNECTING
        startForegroundService(Intent(this, StreamService::class.java))
    }

    // ------------------------------------------------------------------ password
    private fun showPasswordDialog() {
        if (pwDialog?.isShowing == true || isFinishing || isDestroyed) return
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        if (Stats.passwordError.isNotEmpty()) {
            box.addView(label(Stats.passwordError, 12f, C.BAD, true), lp(top = 0))
        }
        val et = field("ABCD-EFGH", "", false)
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        et.filters = arrayOf(InputFilter.LengthFilter(12), InputFilter.AllCaps())
        et.textSize = 20f
        et.letterSpacing = 0.12f
        box.addView(et, lp(top = if (Stats.passwordError.isNotEmpty()) 8 else 0))
        pwDialog = darkDialog(
            "Enter PC password",
            "Open Sonarix on ${Stats.pcName} and type the password shown in Setup. You only do this once.",
            box, "Connect", "Cancel",
            onNegative = { Stats.state = Stats.IDLE; Stats.message = "" }
        ) {
            val pw = Auth.normalize(et.text.toString())
            if (pw.length < 8) {
                Stats.passwordError = "The password has 8 letters / numbers."
                pwDialog = null
                showPasswordDialog()
            } else {
                Stats.pendingPassword = pw
                startStream()
            }
        }
        et.requestFocus()
    }

    // ------------------------------------------------------------------ updates
    private fun onUpdateButton() {
        val info = updateInfo
        if (info != null) startUpdate(info) else checkUpdates(true)
    }

    private fun checkUpdates(manual: Boolean) {
        if (manual) {
            updStatus.text = "Checking..."
            updStatus.setTextColor(C.MUTED)
        }
        Thread {
            val info = try { Updater.fetchLatest() } catch (_: Exception) { null }
            runOnUiThread { onUpdateResult(info, manual) }
        }.start()
    }

    private fun onUpdateResult(info: Updater.Info?, manual: Boolean) {
        if (isFinishing || isDestroyed) return
        val cur = Updater.currentVersion(this)
        if (info == null) {
            if (manual) {
                updStatus.text = "Could not check for updates. Are you online?"
                updStatus.setTextColor(C.BAD)
            }
            return
        }
        if (Updater.isNewer(info.tag, cur)) {
            updateInfo = info
            updStatus.text = "Update available: ${info.tag}  (you have v$cur)"
            updStatus.setTextColor(C.WARN)
            updBtn.text = "Download & install ${info.tag}"
            updBtn.setTextColor(C.DARK_ON_ACC)
            updBtn.background = accentGradient(dp(12).toFloat())
            if (!manual) {
                val notes = if (info.notes.length > 300) info.notes.take(300) + "..." else info.notes
                darkDialog(
                    "Update available",
                    "Sonarix ${info.tag} is ready (you have v$cur)." + if (notes.isNotEmpty()) "\n\n$notes" else "",
                    null, "Update now", "Later"
                ) { startUpdate(info) }
            }
        } else if (manual) {
            updStatus.text = "You're on the latest version (v$cur)"
            updStatus.setTextColor(C.GOOD)
        }
    }

    private fun startUpdate(info: Updater.Info) {
        val url = info.apkUrl
        if (url == null) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.page))) } catch (_: Exception) {}
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            toast("Allow Sonarix to install updates, then tap Update again")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        if (updating) return
        updating = true
        updBtn.text = "Downloading 0%"
        Thread {
            try {
                val f = File(cacheDir, "Sonarix-update.apk")
                Updater.download(url, f) { p -> runOnUiThread { updBtn.text = "Downloading $p%" } }
                runOnUiThread { updBtn.text = "Installing..." }
                Updater.install(this, f)          // Android then shows its own Install button
            } catch (e: Exception) {
                runOnUiThread {
                    toast("Update failed: ${e.message}")
                    updBtn.text = "Retry update"
                }
            } finally {
                updating = false
            }
        }.start()
    }

    // ------------------------------------------------------------------ live refresh
    private fun fmtTime(ms: Long): String {
        val s = (ms / 1000).toInt()
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }

    private fun refresh() {
        val on = active()
        if (!on) dirty = false
        applyHint.visibility = if (on && dirty) View.VISIBLE else View.GONE
        val link = if (prefs.transport == "usb") "USB" else "Wi-Fi"
        when (Stats.state) {
            Stats.CONNECTED -> {
                statusTv.text = "Connected"
                statusTv.setTextColor(C.GOOD)
                subTv.text = "${Stats.serverName}  -  $link  -  ${fmtTime(System.currentTimeMillis() - Stats.connectedAt)}"
            }
            Stats.CONNECTING -> {
                statusTv.text = "Connecting..."
                statusTv.setTextColor(C.WARN)
                subTv.text = if (Stats.message.isNotEmpty()) Stats.message else "Looking for the PC"
            }
            Stats.RETRY -> {
                statusTv.text = "Reconnecting..."
                statusTv.setTextColor(C.WARN)
                subTv.text = Stats.message
            }
            Stats.NEED_PASSWORD -> {
                statusTv.text = "Password needed"
                statusTv.setTextColor(C.WARN)
                subTv.text = "Enter the password shown on ${Stats.pcName}"
            }
            Stats.ERROR -> {
                statusTv.text = "Connection failed"
                statusTv.setTextColor(C.BAD)
                subTv.text = Stats.message
            }
            else -> {
                statusTv.text = "Not connected"
                statusTv.setTextColor(C.MUTED)
                subTv.text = if (Stats.message.isNotEmpty()) Stats.message else "Tap Connect to start"
            }
        }
        if (Stats.state == Stats.NEED_PASSWORD) showPasswordDialog()
        if (on) {
            connectBtn.text = "Disconnect"
            connectBtn.setTextColor(C.BAD)
            connectBtn.background = rounded(android.graphics.Color.parseColor("#2A1518"), dp(14).toFloat(), C.BAD, dp(1))
        } else {
            connectBtn.text = "Connect"
            connectBtn.setTextColor(C.DARK_ON_ACC)
            connectBtn.background = accentGradient(dp(14).toFloat())
        }

        val connected = Stats.state == Stats.CONNECTED
        if (connected) {
            val lat = Stats.latencyMs
            tiles["Latency (est.)"]!!.set("${lat.toInt()} ms", if (lat < 60) C.GOOD else if (lat < 120) C.WARN else C.BAD)
            tiles["Ping"]!!.set("%.1f ms".format(Stats.rttMs))
            tiles["Jitter buffer"]!!.set("${Stats.bufferMs.toInt()} ms")
            tiles["Output buffer"]!!.set("${Stats.outputMs.toInt()} ms")
            tiles["Bitrate (down / up)"]!!.set("${Stats.kbpsIn.toInt()} / ${Stats.kbpsOut.toInt()} kbps")
            tiles["Gaps / dropped"]!!.set("${Stats.underruns} / ${Stats.dropped}")
            tiles["Format"]!!.set(if (Stats.rate > 0) "%.1f kHz %s".format(Stats.rate / 1000f, if (Stats.channels == 1) "mono" else "stereo") else "mic only")
            tiles["Uptime"]!!.set(fmtTime(System.currentTimeMillis() - Stats.connectedAt))
            muteCard.visibility = if (Stats.mode != "mic") View.VISIBLE else View.GONE
            if (muteSwitch.isChecked != Stats.mutePc) {
                muteProgrammatic = true
                muteSwitch.isChecked = Stats.mutePc
                muteProgrammatic = false
            }
            graph.setData(Stats.latHistory(), Stats.rttHistory())
            meterPc.level = Stats.level
            meterMic.level = Stats.micLevel
            Stats.level *= 0.8f
            Stats.micLevel *= 0.8f
        } else {
            muteCard.visibility = View.GONE
            for (t in tiles.values) t.set("-", C.MUTED)
            graph.setData(FloatArray(0), FloatArray(0))
            meterPc.level = 0f
            meterMic.level = 0f
        }
    }
}
