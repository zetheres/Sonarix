package com.sonarix.app

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Update checker: looks at the latest GitHub release and installs its Sonarix.apk. */
object Updater {
    const val REPO = "zetheres/Sonarix"          // releases of this repository are checked
    const val ACTION_RESULT = "com.sonarix.app.INSTALL_RESULT"

    data class Info(val tag: String, val apkUrl: String?, val notes: String, val page: String)

    @Suppress("DEPRECATION")
    fun currentVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0" } catch (_: Exception) { "0" }

    private fun parse(s: String): List<Int> = Regex("\\d+").findAll(s).map { it.value.toInt() }.take(4).toList()

    fun isNewer(latest: String, current: String): Boolean {
        val a = parse(latest)
        val b = parse(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Latest release, or null when offline / no release yet. Call from a background thread. */
    fun fetchLatest(): Info? {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Sonarix-Android")
            if (c.responseCode != 200) return null
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val assets = j.optJSONArray("assets")
            var apk: String? = null
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name")
                    if (name == "Sonarix.apk" || (apk == null && name.endsWith(".apk"))) apk = a.optString("browser_download_url")
                }
            }
            return Info(
                j.optString("tag_name"), apk, j.optString("body").trim(),
                j.optString("html_url", "https://github.com/$REPO/releases")
            )
        } finally {
            c.disconnect()
        }
    }

    fun download(url: String, dest: File, onProgress: (Int) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000
            c.readTimeout = 20000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Sonarix-Android")
            val total = c.contentLengthLong
            c.inputStream.use { ins ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    var got = 0L
                    var last = -1
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (total > 0) {
                            val p = (got * 100 / total).toInt()
                            if (p != last) { last = p; onProgress(p) }
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    /** Hands the APK to Android's installer; the result comes back as a broadcast (ACTION_RESULT). */
    fun install(act: Activity, apk: File) {
        val pi = act.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(act.packageName)
        val id = pi.createSession(params)
        pi.openSession(id).use { session ->
            apk.inputStream().use { ins ->
                session.openWrite("sonarix.apk", 0, apk.length()).use { out ->
                    ins.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(ACTION_RESULT).setPackage(act.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(act, id, intent, flags).intentSender)
        }
    }
}
