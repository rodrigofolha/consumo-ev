package br.dev.consumoev

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.ContextCompat
import br.dev.consumoev.monitor.TripMonitorService
import java.io.ByteArrayInputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Janela do app. As telas ficam em assets/ui (HTML, CSS e JS próprios, sem internet) e conversam
 * com o Android por [UiBridge]. Os arquivos das viagens são servidos em /dados/ só para elas.
 */
class MainActivity : Activity() {

    companion object {
        /** Endereço reservado pelo Android para conteúdo local; nada sai do celular. */
        private const val HOST = "appassets.androidplatform.net"
        const val EXTRA_CHARGE = "recarga"
        private const val REQ_LOCATION = 1
        private const val REQ_NOTIFY = 2
    }

    private lateinit var web: WebView
    private lateinit var bridge: UiBridge
    private var loaded = false

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(getColor(R.color.fundo))
        web.isVerticalScrollBarEnabled = false
        web.overScrollMode = android.view.View.OVER_SCROLL_NEVER
        val s = web.settings
        s.javaScriptEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setSupportZoom(false)
        s.textZoom = s.textZoom.coerceIn(85, 130) // respeita o tamanho de letra do Android, com limite
        web.webViewClient = Client()
        bridge = UiBridge(this, web)
        web.addJavascriptInterface(bridge, "Nativo")
        setContentView(web)
        web.loadUrl("https://$HOST/ui/index.html")
        openFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** Veio da notificação "quanto custou a recarga?". */
    private fun openFrom(intent: Intent?) {
        val id = intent?.getStringExtra(EXTRA_CHARGE) ?: return
        intent.removeExtra(EXTRA_CHARGE)
        bridge.pendingCharge = id
        if (loaded) bridge.flushPending()
    }

    override fun onResume() {
        super.onResume()
        // Se o registro deveria estar ligado mas o sistema o encerrou, religa.
        if (TripMonitorService.isEnabled(this)) {
            try {
                TripMonitorService.start(this)
            } catch (e: Exception) {
                UiBridge.log("Não consegui religar o registro: ${e.message}")
            }
        }
        web.onResume()
        if (loaded) bridge.emit(JSONObject().put("tipo", "retomar"))
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        bridge.close()
        web.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!loaded) {
            finish()
            return
        }
        web.evaluateJavascript("window.voltarTela ? voltarTela() : false") { handled ->
            if (handled != "true") finish()
        }
    }

    // ---------- permissões ----------

    val dark: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun ignoringBatteryLimits(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    fun exactAlarmsAllowed(): Boolean =
        Build.VERSION.SDK_INT < 31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun has(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
        }
    }

    @SuppressLint("BatteryLife")
    fun askBackground() {
        val me = Uri.parse("package:$packageName")
        try {
            if (!ignoringBatteryLimits()) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me))
            } else if (!exactAlarmsAllowed()) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, me))
            } else {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me))
            }
        } catch (e: Exception) {
            toast("Abra as configurações de bateria do Android e libere o Consumo EV")
        }
    }

    fun startGps() {
        if (has(Manifest.permission.ACCESS_FINE_LOCATION)) TripRecorderService.start(this)
        else requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION
        )
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION) {
            if (has(Manifest.permission.ACCESS_FINE_LOCATION)) TripRecorderService.start(this)
            else toast("Sem a localização precisa, o percurso não pode ser gravado")
        }
    }

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------- conteúdo local ----------

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val uri = request.url
            if (uri.host != HOST) return reply(404, "text/plain", ByteArray(0)) // a tela não acessa a internet
            val path = uri.path ?: ""
            return try {
                when {
                    path == "/dados/trajetos" -> reply(200, "text/plain", autoTrips().toByteArray())
                    path == "/dados/gravacoes" -> {
                        val names = JSONArray()
                        TripFiles.list(this@MainActivity).forEach { names.put(it.name) }
                        reply(200, "application/json", names.toString().toByteArray())
                    }
                    path.startsWith("/dados/arquivo/") -> {
                        val f = TripFiles.byName(this@MainActivity, path.removePrefix("/dados/arquivo/"))
                        if (f == null) reply(404, "text/plain", ByteArray(0)) else reply(200, "text/plain", f.readBytes())
                    }
                    path.startsWith("/mapa/") -> {
                        val img = MapTiles.get(this@MainActivity, path.removePrefix("/mapa/"))
                        if (img == null) reply(404, "text/plain", ByteArray(0)) else reply(200, "image/png", img)
                    }
                    path.startsWith("/ui/") -> reply(200, mime(path), assets.open(path.removePrefix("/")).use { it.readBytes() })
                    else -> reply(404, "text/plain", ByteArray(0))
                }
            } catch (e: Exception) {
                reply(404, "text/plain", ByteArray(0))
            }
        }

        /** Todas as viagens automáticas numa resposta só: nome, quebra de linha, conteúdo, separador. */
        private fun autoTrips(): String =
            TripFiles.auto(this@MainActivity).joinToString("\u001e") { it.name + "\n" + it.readText() }

        private fun reply(code: Int, mime: String, body: ByteArray): WebResourceResponse =
            WebResourceResponse(mime, "utf-8", code, if (code == 200) "OK" else "Not Found",
                mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(body))

        private fun mime(path: String) = when (path.substringAfterLast('.')) {
            "html" -> "text/html"
            "js" -> "text/javascript"
            "css" -> "text/css"
            "woff2" -> "font/woff2"
            else -> "application/octet-stream"
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.host != HOST

        override fun onPageFinished(view: WebView, url: String) {
            loaded = true
            bridge.flushPending()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            recreate() // o Android encerrou a tela para liberar memória: abre de novo
            return true
        }
    }
}
