package id.minggu.bayarin

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private var cbId = 0
    private var outBytes: ByteArray? = null
    private var pausedAt = 0L
    private val host = "appassets.androidplatform.net"

    private val createDoc = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        val bytes = outBytes
        val ok = r.resultCode == RESULT_OK && uri != null && bytes != null && runCatching {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
        }.isSuccess
        outBytes = null
        reply(cbId, ok, null)
    }

    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val txt = uri?.let { u -> runCatching { contentResolver.openInputStream(u)!!.bufferedReader().use { it.readText() } }.getOrNull() }
        reply(cbId, txt != null, txt)
    }


    // ---- Pengingat harian ----
    private var remCb = 0
    private var remPending: Array<Any>? = null

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val p = remPending
        remPending = null
        if (p == null) return@registerForActivityResult
        if (granted) {
            Reminder.save(this, true, p[0] as Int, p[1] as Int, p[2] as String)
            Reminder.schedule(this)
            reply(remCb, true, if (Reminder.canExact(this)) "exact" else "inexact")
        } else reply(remCb, false, "denied")
    }

    private val tonePick = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri: Uri? = if (r.resultCode == Activity.RESULT_OK) pickedUri(r.data) else null
        if (uri == null) { reply(remCb, false, null); return@registerForActivityResult }
        val isDef = uri == Settings.System.DEFAULT_NOTIFICATION_URI
        val name = if (isDef) "Bawaan perangkat" else runCatching { RingtoneManager.getRingtone(this, uri).getTitle(this) }.getOrNull() ?: "Nada pilihan"
        val j = JSONObject().put("uri", if (isDef) "" else uri.toString()).put("name", name)
        reply(remCb, true, j.toString())
    }


    private val audioPick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val j = uri?.let { importTone(it) }
        reply(remCb, j != null, j?.toString())
    }

    /** Salin file audio pilihan ke tempat yang bisa dibaca sistem notifikasi. */
    private fun importTone(src: Uri): JSONObject? = runCatching {
        val name = contentResolver.query(src, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getColumnIndex(OpenableColumns.DISPLAY_NAME).let { i -> if (i >= 0) it.getString(i) else null } else null
        } ?: "nada.mp3"
        val title = name.substringBeforeLast('.')
        val out: Uri = if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "Bayarin_$name")
                put(MediaStore.Audio.Media.MIME_TYPE, contentResolver.getType(src) ?: "audio/mpeg")
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Notifications/Bayarin")
                put(MediaStore.Audio.Media.IS_NOTIFICATION, 1)
            }
            val u = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)!!
            contentResolver.openInputStream(src)!!.use { i -> contentResolver.openOutputStream(u)!!.use { o -> i.copyTo(o) } }
            u
        } else {
            val f = File(File(filesDir, "nada").apply { mkdirs() }, name.replace('/', '_'))
            contentResolver.openInputStream(src)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            val u = FileProvider.getUriForFile(this, "$packageName.files", f)
            grantUriPermission("com.android.systemui", u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            u
        }
        JSONObject().put("uri", out.toString()).put("name", title)
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun pickedUri(d: Intent?): Uri? =
        if (Build.VERSION.SDK_INT >= 33) d?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        else d?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)

    private fun tx(id: String, en: String) = if (java.util.Locale.getDefault().language in listOf("in", "id")) id else en

    private fun notifEnabled() = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun notifAllowed() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loader = WebViewAssetLoader.Builder()
            .setDomain(host)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web = WebView(this)
        setContentView(web)
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.setBackgroundColor(Color.TRANSPARENT) // supaya latar ungu loading terlihat, bukan kedipan putih
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            textZoom = 100
        }
        web.addJavascriptInterface(Bridge(), "AndroidApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(req.url)

            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                if (req.url.host == host) return false
                openExternal(req.url.toString())
                return true
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("window.nBack?nBack():false") { r -> if (r != "true") moveTaskToBack(true) }
            }
        })
        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl("https://$host/assets/index.html")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        pausedAt = System.currentTimeMillis()
    }

    override fun onResume() {
        super.onResume()
        Reminder.schedule(this) // pastikan alarm tepat waktu jika izin alarm baru diberikan
        if (pausedAt > 0) {
            val away = System.currentTimeMillis() - pausedAt
            web.evaluateJavascript("window.nResume&&nResume($away)", null)
        }
    }

    private fun reply(id: Int, ok: Boolean, data: String?) = runOnUiThread {
        web.evaluateJavascript("window.__nb&&__nb($id,$ok,${JSONObject.quote(data ?: "")})", null)
    }

    private fun openExternal(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    inner class Bridge {
        @JavascriptInterface
        fun saveFile(id: Int, name: String, mime: String, b64: String) = runOnUiThread {
            cbId = id
            outBytes = Base64.decode(b64, Base64.DEFAULT)
            createDoc.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name))
        }

        @JavascriptInterface
        fun pickFile(id: Int) = runOnUiThread {
            cbId = id
            openDoc.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }

        @JavascriptInterface
        fun shareFile(id: Int, name: String, mime: String, b64: String) = runOnUiThread {
            val ok = runCatching {
                val dir = File(cacheDir, "share").apply { mkdirs() }
                val f = File(dir, name).apply { writeBytes(Base64.decode(b64, Base64.DEFAULT)) }
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, tx("Bagikan", "Share")))
            }.isSuccess
            reply(id, ok, null)
        }

        @JavascriptInterface
        fun bio(id: Int, title: String) = runOnUiThread {
            val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK
            if (BiometricManager.from(this@MainActivity).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
                reply(id, false, null); return@runOnUiThread
            }
            val cb = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = reply(id, true, null)
                override fun onAuthenticationError(code: Int, msg: CharSequence) = reply(id, false, null)
            }
            val info = BiometricPrompt.PromptInfo.Builder().setTitle(title)
                .setNegativeButtonText(tx("Pakai PIN", "Use PIN")).setAllowedAuthenticators(auth).build()
            BiometricPrompt(this@MainActivity, ContextCompat.getMainExecutor(this@MainActivity), cb).authenticate(info)
        }

        @JavascriptInterface
        fun remSync(on: Boolean, h: Int, m: Int, tone: String) {
            Reminder.save(this@MainActivity, on, h, m, tone)
            Reminder.schedule(this@MainActivity)
        }

        @JavascriptInterface
        fun remSet(id: Int, on: Boolean, h: Int, m: Int, tone: String) = runOnUiThread {
            if (!on) {
                Reminder.save(this@MainActivity, false, h, m, tone)
                Reminder.cancel(this@MainActivity)
                reply(id, true, null); return@runOnUiThread
            }
            if (notifAllowed() && !notifEnabled()) {
                reply(id, false, "denied")
            } else if (notifAllowed()) {
                Reminder.save(this@MainActivity, true, h, m, tone)
                Reminder.schedule(this@MainActivity)
                reply(id, true, if (Reminder.canExact(this@MainActivity)) "exact" else "inexact")
            } else {
                remCb = id
                remPending = arrayOf<Any>(h, m, tone)
                notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        @JavascriptInterface
        fun remPickTone(id: Int, current: String) = runOnUiThread {
            remCb = id
            val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, tx("Nada pengingat", "Reminder tone"))
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Settings.System.DEFAULT_NOTIFICATION_URI)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                    if (current.isEmpty()) Settings.System.DEFAULT_NOTIFICATION_URI else Uri.parse(current))
            if (runCatching { tonePick.launch(i) }.isFailure) reply(id, false, null)
        }

        @JavascriptInterface
        fun remPickFile(id: Int) = runOnUiThread {
            remCb = id
            if (runCatching { audioPick.launch(arrayOf("audio/*")) }.isFailure) reply(id, false, null)
        }

        @JavascriptInterface
        fun remTest(id: Int) = runOnUiThread {
            if (!notifAllowed() || !notifEnabled()) { reply(id, false, "denied"); return@runOnUiThread }
            Reminder.show(this@MainActivity)
            reply(id, true, null)
        }

        @JavascriptInterface
        fun remExactSettings() = runOnUiThread {
            if (Build.VERSION.SDK_INT >= 31) {
                runCatching { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) }
            }
        }

        @JavascriptInterface
        fun remNotifSettings() = runOnUiThread {
            runCatching {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }

        // ---- Pembaruan aplikasi ----
        @JavascriptInterface
        fun appVersion(): String = Updater.current(this@MainActivity)

        @JavascriptInterface
        fun updCheck(id: Int) {
            val j = ++Updater.job
            kotlin.concurrent.thread {
                val r = runCatching { Updater.check(applicationContext) }.getOrNull()
                if (j == Updater.job) reply(id, r != null, r?.toString())
            }
        }

        @JavascriptInterface
        fun updDownload(id: Int) {
            val j = ++Updater.job
            kotlin.concurrent.thread {
                val ok = runCatching {
                    Updater.download(applicationContext, j) { p, done, total ->
                        runOnUiThread { web.evaluateJavascript("window.updProg&&updProg($p,$done,$total)", null) }
                    }
                }.getOrDefault(false)
                if (j == Updater.job) reply(id, ok, null)
            }
        }

        @JavascriptInterface
        fun updCancel() { Updater.job++ }

        @JavascriptInterface
        fun updInstall(id: Int) = runOnUiThread {
            if (!packageManager.canRequestPackageInstalls()) {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
                reply(id, false, "izin"); return@runOnUiThread
            }
            val ok = runCatching {
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", Updater.file(this@MainActivity))
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.isSuccess
            reply(id, ok, null)
        }

        @JavascriptInterface
        fun openUrl(url: String) = runOnUiThread { openExternal(url) }

        @JavascriptInterface
        fun bars(color: String, dark: Boolean) = runOnUiThread {
            val c = runCatching { Color.parseColor(color) }.getOrNull() ?: return@runOnUiThread
            window.statusBarColor = c
            window.navigationBarColor = c
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }

    }
}
