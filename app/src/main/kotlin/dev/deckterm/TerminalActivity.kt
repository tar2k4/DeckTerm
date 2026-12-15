package dev.deckterm

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayOutputStream

class TerminalActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var distroId: String
    private var asRoot = false
    private var session: Session? = null

    // Shell output is coalesced (~12 ms) so heavy output does not flood the WebView bridge.
    private val handler = Handler(Looper.getMainLooper())
    private val pending = ByteArrayOutputStream()
    private var scheduled = false
    private val flush = Runnable {
        val data = synchronized(pending) {
            scheduled = false
            pending.toByteArray().also { pending.reset() }
        }
        var off = 0
        while (off < data.size) {
            val n = minOf(48 * 1024, data.size - off)
            web.evaluateJavascript("w('${Base64.encodeToString(data, off, n, Base64.NO_WRAP)}')", null)
            off += n
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        distroId = intent.getStringExtra("distro") ?: "debian"
        asRoot = intent.getBooleanExtra("root", false)
        title = "${Distros.byId(distroId).name} · " + if (asRoot) "root" else Proot.USER_NAME

        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0b0f14"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            addJavascriptInterface(Bridge(), "Bridge")
        }
        setContentView(web)
        web.loadUrl("file:///android_asset/terminal.html")
    }

    override fun onDestroy() {
        session?.detach()
        handler.removeCallbacks(flush)
        web.removeJavascriptInterface("Bridge")
        web.destroy()
        super.onDestroy()
    }

    private fun js(code: String) = web.post { web.evaluateJavascript(code, null) }

    inner class Bridge {
        @JavascriptInterface
        fun ready(cols: Int, rows: Int) {
            val app = applicationContext
            val key = Sessions.key(distroId, asRoot)
            var s = Sessions.map[key]
            if (s == null || s.exited) {
                s = Session(app, distroId, asRoot)
                // set before start() so a shell that dies immediately is still reported
                s.onExit = { code ->
                    Sessions.remove(app, key)
                    js("msg('process exited ($code) - press back')")
                }
                try {
                    s.start(rows, cols)
                } catch (e: Exception) {
                    val m = (e.message ?: "error").replace(Regex("[^A-Za-z0-9 ._()/-]"), " ")
                    js("msg('failed to start: $m')")
                    return
                }
                Sessions.add(app, key, s)
            } else {
                s.onExit = { code ->
                    Sessions.remove(app, key)
                    js("msg('process exited ($code) - press back')")
                }
                s.resize(rows, cols)
            }
            session = s
            s.attach { data ->
                synchronized(pending) {
                    pending.write(data)
                    if (!scheduled) {
                        scheduled = true
                        handler.postDelayed(flush, 12)
                    }
                }
            }
        }

        @JavascriptInterface
        fun input(b64: String) {
            session?.write(Base64.decode(b64, Base64.DEFAULT))
        }

        @JavascriptInterface
        fun resize(cols: Int, rows: Int) {
            session?.resize(rows, cols)
        }
    }
}
