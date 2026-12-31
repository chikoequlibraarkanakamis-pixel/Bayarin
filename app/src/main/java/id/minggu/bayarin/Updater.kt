package id.minggu.bayarin

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Cek dan unduh pembaruan dari GitHub Releases. Semua fungsi dipanggil di luar thread utama. */
object Updater {
    private const val API = "https://api.github.com/repos/chikoequlibraarkanakamis-pixel/Bayarin/releases/latest"

    @Volatile private var apkUrl = ""
    @Volatile private var latest = ""
    @Volatile var job = 0

    fun current(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 20000
        setRequestProperty("User-Agent", "Bayarin")
    }

    private fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    fun check(c: Context): JSONObject {
        val cur = current(c)
        val none = JSONObject().put("newer", false).put("latest", cur)
        val con = open(API)
        try {
            if (con.responseCode == 404) return none // belum ada rilis
            require(con.responseCode == 200)
            val rel = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
            val ver = rel.getString("tag_name").removePrefix("v").substringBefore('-')
            val assets = rel.getJSONArray("assets")
            val url = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") }?.getString("browser_download_url")
            if (url == null || !newer(ver, cur)) return none
            apkUrl = url
            latest = ver
            return JSONObject().put("newer", true).put("latest", ver)
        } finally {
            con.disconnect()
        }
    }

    private fun dir(c: Context) = File(c.cacheDir, "update").apply { mkdirs() }

    fun file(c: Context) = File(dir(c), "Bayarin-$latest.apk")

    private fun valid(c: Context, f: File) =
        f.exists() && c.packageManager.getPackageArchiveInfo(f.path, 0)?.packageName == c.packageName

    fun download(c: Context, id: Int, progress: (Int, Long, Long) -> Unit): Boolean {
        if (apkUrl.isEmpty()) return false
        val out = file(c)
        if (valid(c, out)) return true
        dir(c).listFiles()?.forEach { it.delete() }
        val part = File(dir(c), "unduhan-$id.part")
        val con = open(apkUrl)
        try {
            require(con.responseCode == 200)
            val total = con.contentLength
            var done = 0L
            var last = -1
            con.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(16384)
                    while (true) {
                        if (id != job) return false
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != last) { last = pct; progress(pct, done, total.toLong()) }
                    }
                }
            }
            return part.renameTo(out) && valid(c, out)
        } finally {
            con.disconnect()
            part.delete()
        }
    }
}
