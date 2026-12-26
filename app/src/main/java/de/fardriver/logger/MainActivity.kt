package de.fardriver.logger

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : Activity() {

    companion object {
        const val HOST = "https://appassets.androidplatform.net"
        const val HOME = "$HOST/assets/www/app.html"
        private const val REQ_FILE = 11
        private const val REQ_PERM = 12
    }

    private lateinit var web: WebView
    private lateinit var scanner: Scanner
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private val shim by lazy { assets.open("www/shim.js").bufferedReader().use { it.readText() } }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scanner = Scanner(this)
        Thread { LoggerService.recoverOrphans(this) }.start()

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/logs/") { path ->
                val f = File(LoggerService.logsDir(this), Uri.decode(path))
                if (f.isFile && f.canonicalPath.startsWith(LoggerService.logsDir(this).canonicalPath))
                    WebResourceResponse("text/csv", "utf-8", FileInputStream(f)) else null
            }
            .build()

        web = WebView(this)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
        }
        web.addJavascriptInterface(Bridge(), "FDApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(r.url)

            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if (u.host == "appassets.androidplatform.net") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                return true
            }

            override fun onPageFinished(v: WebView, url: String) {
                if (!url.contains("app.html")) v.evaluateJavascript(shim, null)
                val overlay = url.contains("overlay.html")
                if (overlay || Prefs(this@MainActivity).keepScreen) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                val accept = p.acceptTypes.joinToString(",")
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                when {
                    accept.contains("video") -> i.type = "video/*"
                    accept.contains(".json") -> { i.type = "*/*" }
                    else -> { i.type = "*/*"; i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "application/octet-stream", "text/csv", "text/comma-separated-values")) }
                }
                if (p.mode == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                return try { startActivityForResult(i, REQ_FILE); true } catch (e: Exception) { fileCb = null; false }
            }
        }
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(HOME)
        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleShare(intent) }

    /** CSV per Teilen-Menue an die App geschickt -> in den Log-Ordner kopieren und im Viewer oeffnen. */
    private fun handleShare(intent: Intent?) {
        if (intent == null) return
        val uris = ArrayList<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> streamUri(intent)?.let { uris.add(it) }
            Intent.ACTION_VIEW -> intent.data?.let { uris.add(it) }
            else -> return
        }
        val names = ArrayList<String>()
        for (u in uris) try {
            var name = "Import_${System.currentTimeMillis()}.csv"
            contentResolver.query(u, null, null, null, null)?.use { c ->
                val ix = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (ix >= 0 && c.moveToFirst()) c.getString(ix)?.let { name = it.replace(Regex("[^A-Za-z0-9._ -]"), "_") }
            }
            if (!name.endsWith(".csv", true) && !name.endsWith(".txt", true)) name += ".csv"
            contentResolver.openInputStream(u)?.use { inp -> FileOutputStream(File(LoggerService.logsDir(this), name)).use { inp.copyTo(it) } }
            names.add(name)
        } catch (_: Exception) {}
        if (names.isNotEmpty()) web.post { web.loadUrl("$HOST/assets/www/index.html?log=" + Uri.encode(names[0])) }
    }

    @Suppress("DEPRECATION")
    private fun streamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); web.saveState(outState) }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            val cb = fileCb; fileCb = null
            if (resultCode != RESULT_OK || data == null) { cb?.onReceiveValue(null); return }
            val list = ArrayList<Uri>()
            data.clipData?.let { c -> for (i in 0 until c.itemCount) list.add(c.getItemAt(i).uri) }
            if (list.isEmpty()) data.data?.let { list.add(it) }
            cb?.onReceiveValue(list.toTypedArray())
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() { scanner.stop(); super.onDestroy() }

    private fun neededPermissions(): List<String> {
        val l = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) { l += Manifest.permission.BLUETOOTH_SCAN; l += Manifest.permission.BLUETOOTH_CONNECT }
        l += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.POST_NOTIFICATIONS
        return l.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    // ---------------- Video-/Datei-Ausgabe fuer das Overlay ----------------
    private class OutFile(val pfd: ParcelFileDescriptor, val ch: FileChannel, val uri: Uri?, val file: File?, val name: String)
    private val outs = HashMap<Int, OutFile>()
    private val outId = AtomicInteger(1)

    private fun openOut(name: String, mime: String, video: Boolean): Int {
        val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) Environment.DIRECTORY_MOVIES + "/Fardriver" else Environment.DIRECTORY_DOWNLOADS + "/Fardriver")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val coll = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                           else MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = contentResolver.insert(coll, cv) ?: return -1
                val pfd = contentResolver.openFileDescriptor(uri, "rw") ?: return -1
                val id = outId.getAndIncrement()
                synchronized(outs) { outs[id] = OutFile(pfd, FileOutputStream(pfd.fileDescriptor).channel, uri, null, safe) }
                id
            } else {
                val dir = File(getExternalFilesDir(if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_DOWNLOADS), "Fardriver").apply { mkdirs() }
                val f = File(dir, safe)
                val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
                val id = outId.getAndIncrement()
                synchronized(outs) { outs[id] = OutFile(pfd, FileOutputStream(pfd.fileDescriptor).channel, null, f, safe) }
                id
            }
        } catch (e: Exception) { toast("Datei kann nicht angelegt werden: ${e.message}"); -1 }
    }

    private fun closeOut(id: Int, keep: Boolean): String {
        val o = synchronized(outs) { outs.remove(id) } ?: return ""
        try { o.ch.force(true) } catch (_: Exception) {}
        try { o.ch.close() } catch (_: Exception) {}
        try { o.pfd.close() } catch (_: Exception) {}
        if (o.uri != null) {
            if (keep) contentResolver.update(o.uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            else contentResolver.delete(o.uri, null, null)
        } else if (!keep) o.file?.delete()
        return o.file?.absolutePath ?: o.name
    }

    inner class Bridge {
        @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME

        @JavascriptInterface fun state(): String {
            val o = JSONObject(LoggerService.instance?.stateJson ?: "{\"running\":false}")
            if (!o.has("lastSaved")) o.put("lastSaved", LoggerService.lastSaved)
            o.put("scan", scanner.json())
            o.put("prefs", Prefs(this@MainActivity).toJson())
            o.put("missingPerms", JSONArray(neededPermissions()))
            val ad = BluetoothAdapter.getDefaultAdapter()
            o.put("btOn", ad?.isEnabled == true)
            return o.toString()
        }

        @JavascriptInterface fun requestPermissions() = runOnUiThread {
            val p = neededPermissions()
            if (p.isNotEmpty()) this@MainActivity.requestPermissions(p.toTypedArray(), REQ_PERM)
        }

        @JavascriptInterface fun openAppSettings() = runOnUiThread {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        @JavascriptInterface fun enableBluetooth() = runOnUiThread {
            try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: Exception) {}
        }

        @JavascriptInterface fun scan(on: Boolean) = runOnUiThread { if (on) scanner.start() else scanner.stop() }

        @JavascriptInterface fun selectDevice(type: String, mac: String, name: String) {
            val p = Prefs(this@MainActivity)
            if (type == "fd") { p.fdMac = mac; p.fdName = name } else { p.bmsMac = mac; p.bmsName = name }
        }

        @JavascriptInterface fun setPref(key: String, value: String) {
            val p = Prefs(this@MainActivity)
            when (key) {
                "sampleHz" -> p.sampleHz = value.toIntOrNull()?.coerceIn(1, 50) ?: 10
                "wheelCirc" -> p.wheelCircumference = value.replace(',', '.').toDoubleOrNull() ?: 0.0
                "gps" -> p.gps = value == "true"
                "rawLog" -> p.rawLog = value == "true"
                "keepScreen" -> { p.keepScreen = value == "true"; runOnUiThread {
                    if (p.keepScreen) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }
            }
        }

        @JavascriptInterface fun service(action: String) {
            if (action != LoggerService.ACTION_STOP && action != LoggerService.ACTION_RECORD_STOP && neededPermissions().any { it != Manifest.permission.POST_NOTIFICATIONS }) {
                requestPermissions(); return
            }
            runOnUiThread { scanner.stop(); LoggerService.send(this@MainActivity, action) }
        }

        @JavascriptInterface fun listLogs(): String {
            val arr = JSONArray()
            LoggerService.logsDir(this@MainActivity).listFiles()?.filter { it.isFile && (it.name.endsWith(".csv") || it.name.endsWith(".txt") || it.name.endsWith(".fdraw")) }
                ?.sortedByDescending { it.lastModified() }?.forEach {
                    arr.put(JSONObject().apply { put("name", it.name); put("size", it.length()); put("mtime", it.lastModified()) })
                }
            return arr.toString()
        }

        @JavascriptInterface fun deleteLog(name: String): Boolean {
            val f = File(LoggerService.logsDir(this@MainActivity), File(name).name)
            return f.delete()
        }

        @JavascriptInterface fun shareLog(name: String) = runOnUiThread {
            val f = File(LoggerService.logsDir(this@MainActivity), File(name).name)
            if (!f.exists()) return@runOnUiThread
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
            val i = Intent(Intent.ACTION_SEND).setType(if (f.name.endsWith(".fdraw")) "text/plain" else "text/csv").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "Log teilen"))
        }

        @JavascriptInterface fun exportLog(name: String): String {
            val f = File(LoggerService.logsDir(this@MainActivity), File(name).name)
            if (!f.exists()) return ""
            val id = openOut(f.name, "text/csv", false)
            if (id < 0) return ""
            val o = synchronized(outs) { outs[id] }!!
            FileInputStream(f).channel.use { src -> src.transferTo(0, src.size(), o.ch) }
            closeOut(id, true)
            return "Download/Fardriver/${f.name}"
        }

        @JavascriptInterface fun importLogs() = runOnUiThread {
            // Ueber den Viewer: Datei-Auswahl oeffnet die Logs direkt
        }

        // ---- Overlay: Schreiben grosser Dateien ----
        @JavascriptInterface fun fileOpen(name: String, mime: String): Int = openOut(name, mime.ifEmpty { "video/mp4" }, mime.startsWith("video") || mime.isEmpty())

        @JavascriptInterface fun fileWrite(id: Int, position: Double, b64: String): Boolean {
            val o = synchronized(outs) { outs[id] } ?: return false
            return try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val bb = ByteBuffer.wrap(bytes)
                var pos = position.toLong()
                while (bb.hasRemaining()) pos += o.ch.write(bb, pos)
                true
            } catch (e: Exception) { toast("Schreibfehler: ${e.message}"); false }
        }

        @JavascriptInterface fun fileClose(id: Int): String {
            val p = closeOut(id, true)
            if (p.isNotEmpty()) toast("Gespeichert: Filme/Fardriver/$p")
            return p
        }

        @JavascriptInterface fun fileAbort(id: Int) { closeOut(id, false) }

        @JavascriptInterface fun saveBlob(name: String, mime: String, b64: String): String {
            val id = openOut(name, mime, mime.startsWith("video"))
            if (id < 0) return ""
            fileWrite(id, 0.0, b64)
            val p = closeOut(id, true)
            toast("Gespeichert: Download/Fardriver/$p")
            return p
        }

        @JavascriptInterface fun home() = runOnUiThread { web.loadUrl(HOME) }
    }
}
