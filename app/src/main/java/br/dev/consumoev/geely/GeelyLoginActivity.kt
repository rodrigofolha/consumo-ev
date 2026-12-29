package br.dev.consumoev.geely

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import br.dev.consumoev.fmt
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject

/** Conecta o app à conta Geely: captcha → código por e-mail → carro → certificado → teste. */
class GeelyLoginActivity : Activity() {

    private val client by lazy { GeelyClient.get(this) }
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var statusText: TextView
    private lateinit var emailInput: EditText
    private lateinit var otpInput: EditText
    private lateinit var logText: TextView
    private var captchaDialog: AlertDialog? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Conta Geely"
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val p = dp(16)
        root.setPadding(p, p, p, p)

        statusText = TextView(this)
        statusText.textSize = 15f
        root.addView(statusText)

        root.addView(note(
            "O app lê a bateria do carro pela mesma nuvem do app Geely. " +
                "Não é um recurso oficial da Geely e pode parar de funcionar se ela mudar algo. " +
                "Ao conectar, o app Geely do celular pode pedir login de novo."
        ))

        root.addView(header("1. E-mail da conta Geely"))
        emailInput = EditText(this)
        emailInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        emailInput.setText(client.store.email ?: "")
        root.addView(emailInput)
        root.addView(button("Receber código por e-mail") { openCaptcha() })

        root.addView(header("2. Código recebido"))
        otpInput = EditText(this)
        otpInput.inputType = InputType.TYPE_CLASS_NUMBER
        otpInput.hint = "6 dígitos"
        root.addView(otpInput)
        root.addView(button("Entrar e configurar o carro") { loginAndSetup() })

        root.addView(header("3. Teste"))
        root.addView(button("Ler bateria agora") { testStatus() })
        root.addView(button("Refazer só o certificado") { runStep("Certificado") { client.provisionCert(); log("Certificado criado") } })
        root.addView(button("Desconectar conta") { confirmLogout() })

        root.addView(header("Registro"))
        logText = TextView(this)
        logText.typeface = Typeface.MONOSPACE
        logText.textSize = 12f
        logText.setTextIsSelectable(true)
        root.addView(logText)

        val scroll = ScrollView(this)
        scroll.fitsSystemWindows = true
        scroll.addView(root)
        setContentView(scroll)
        refreshStatus()
    }

    override fun onDestroy() {
        io.shutdownNow()
        captchaDialog?.dismiss()
        super.onDestroy()
    }

    // ---------- captcha ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun openCaptcha() {
        val email = emailInput.text.toString().trim()
        if (!email.contains("@")) {
            log("Digite o e-mail da conta Geely")
            return
        }
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(520), 0f)
        val userAgent = web.settings.userAgentString ?: "Mozilla/5.0"
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val uri = request?.url ?: return null
                val host = uri.host ?: return null
                log("pedido ${host}${uri.path}")
                return try {
                    when {
                        // O /load da Geely devolve caminhos sem a barra inicial ("www/js/..."):
                        // corrigimos para "/www/js/..." antes de entregar ao captcha.
                        host == GeelyConfig.CAPTCHA_HOST && uri.path == "/load" &&
                            uri.getQueryParameter("callback") != "__probe" -> {
                            val fixed = fixPaths(httpGet(uri.toString(), userAgent))
                            WebResourceResponse("application/javascript", "utf-8", ByteArrayInputStream(fixed.toByteArray()))
                        }
                        // Endereço montado sem a barra ("captcha4.geely.comwww/..."): redireciona.
                        host.startsWith(GeelyConfig.CAPTCHA_HOST) && host != GeelyConfig.CAPTCHA_HOST -> {
                            val rest = host.removePrefix(GeelyConfig.CAPTCHA_HOST)
                            val url = "https://${GeelyConfig.CAPTCHA_HOST}/$rest${uri.path ?: ""}"
                            log("corrigido para $url")
                            WebResourceResponse(mimeOf(url), "utf-8", ByteArrayInputStream(httpGetBytes(url, userAgent)))
                        }
                        else -> null
                    }
                } catch (e: Exception) {
                    log("falha ao buscar ${host}${uri.path}: ${e.javaClass.simpleName} ${e.message}")
                    null
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                log("Rede: ${error?.description} em ${request?.url?.host}${request?.url?.path}")
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                log("HTTP ${errorResponse?.statusCode} em ${request?.url?.host}${request?.url?.path}")
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                consoleMessage?.let { log("console: ${it.message()}") }
                return true
            }
        }
        web.addJavascriptInterface(CaptchaBridge(email), "Android")
        web.loadDataWithBaseURL("https://${GeelyConfig.CAPTCHA_HOST}/", captchaHtml(), "text/html", "utf-8", null)
        captchaDialog = AlertDialog.Builder(this)
            .setTitle("Resolva o captcha")
            .setView(web)
            .setCancelable(false)
            .setNegativeButton("Fechar", null)
            .show()
        log("Abrindo captcha…")
    }

    private fun fixPaths(text: String): String {
        val a = Regex("""([:\[,]\s*)"www/""").replace(text) { m -> m.groupValues[1] + "\"/www/" }
        return Regex(""""(js|css|bg|slice|gct_path|static_path)"\s*:\s*"(?![/h])""")
            .replace(a) { m -> "\"${m.groupValues[1]}\":\"/" }
    }

    private fun mimeOf(url: String): String = when {
        url.contains(".js") -> "application/javascript"
        url.contains(".css") -> "text/css"
        url.contains(".png") -> "image/png"
        url.contains(".jpg") || url.contains(".jpeg") -> "image/jpeg"
        url.contains(".webp") -> "image/webp"
        else -> "application/octet-stream"
    }

    private fun httpGetBytes(url: String, userAgent: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Referer", "https://${GeelyConfig.CAPTCHA_HOST}/")
            val code = c.responseCode
            if (code != 200) throw GeelyException("HTTP $code")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    private fun httpGet(url: String, userAgent: String): String = String(httpGetBytes(url, userAgent), Charsets.UTF_8)

    private fun captchaHtml(): String = """
        <!DOCTYPE html><html><head>
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>body{font-family:sans-serif;padding:12px;min-height:480px}
        #diag{font-family:monospace;font-size:11px;color:#555;margin-top:12px;word-break:break-all}</style>
        </head><body>
        <p id="msg">Carregando captcha…</p>
        <div id="diag"></div>
        <script>
        var t0 = Date.now(), ready = false;
        function say(t){ document.getElementById('msg').innerText = t; }
        function diag(t){
          var line = '[' + ((Date.now() - t0) / 1000).toFixed(1) + 's] ' + t;
          var d = document.createElement('div'); d.innerText = line;
          document.getElementById('diag').appendChild(d);
          try { Android.diag(line); } catch (e) {}
        }
        window.onerror = function (m, src, line) { diag('erro JS: ' + m + ' @' + String(src || '').split('?')[0] + ':' + line); };
        function uuid(){ return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, function(c){ var r = Math.random()*16|0; return (c=='x'?r:(r&3|8)).toString(16); }); }

        // 1) teste direto: o servidor de captcha da Geely responde?
        window.__probe = function (d) {
          var x = d && d.data ? {type: d.data.captcha_type, static: d.data.static_servers, js: d.data.js} : d;
          diag('/load: ' + (d && d.status) + ' ' + JSON.stringify(x).slice(0, 220));
        };
        var p = document.createElement('script');
        p.src = 'https://${GeelyConfig.CAPTCHA_HOST}/load?captcha_id=${GeelyConfig.CAPTCHA_ID}&challenge=' + uuid() +
                '&client_type=web&lang=eng&callback=__probe';
        p.onerror = function(){ diag('/load: falha de rede'); };
        document.head.appendChild(p);

        // 2) carrega o captcha de verdade
        var g = document.createElement('script');
        g.src = 'https://static.geetest.com/v4/gt4.js';
        g.onerror = function(){ diag('gt4.js: falha de rede'); say('Não foi possível carregar o captcha.'); };
        g.onload = function () {
          diag('gt4.js carregado');
          initGeetest4({
            captchaId: '${GeelyConfig.CAPTCHA_ID}',
            product: 'bind',
            language: 'eng',
            protocol: 'https://',
            apiServers: ['${GeelyConfig.CAPTCHA_HOST}']
          }, function (c) {
            diag('init ok');
            c.onReady(function(){ ready = true; diag('pronto'); say('Resolva o desafio.'); c.showCaptcha(); })
             .onSuccess(function(){ Android.onResult(JSON.stringify(c.getValidate())); })
             .onError(function(e){ diag('erro do captcha: ' + JSON.stringify(e)); say('O captcha deu erro (veja abaixo).'); })
             .onClose(function(){ say('Captcha fechado. Toque em Fechar e tente de novo.'); });
          });
        };
        document.head.appendChild(g);
        setTimeout(function(){ if (!ready) { diag('sem resposta do captcha em 20 s'); say('O captcha não carregou. Mande um print desta tela.'); } }, 20000);
        </script></body></html>
    """.trimIndent()

    private inner class CaptchaBridge(private val email: String) {
        @JavascriptInterface
        fun onResult(json: String) {
            ui.post {
                captchaDialog?.dismiss()
                runStep("Envio do código") {
                    client.sendOtp(email, JSONObject(json))
                    log("Código enviado para $email. Confira a caixa de entrada (e o spam).")
                }
            }
        }

        @JavascriptInterface
        fun diag(line: String) {
            log("captcha $line")
        }
    }

    // ---------- passos ----------

    private fun loginAndSetup() {
        val email = emailInput.text.toString().trim()
        val otp = otpInput.text.toString().trim()
        if (otp.length < 4) {
            log("Digite o código recebido por e-mail")
            return
        }
        runStep("Configuração") {
            client.login(email, otp)
            log("Login OK")
            val cars = client.listVehicles()
            log("Carros na conta: ${cars.size}")
            val car = cars.firstOrNull() ?: throw GeelyException("Nenhum carro encontrado nesta conta")
            val region = client.selectVehicle(car)
            log("Carro …${client.store.vin?.takeLast(4)} · modelo ${client.store.series} · região $region")
            client.provisionCert()
            log("Certificado do app criado")
            readAndLog()
        }
    }

    private fun testStatus() = runStep("Leitura") { readAndLog() }

    private fun readAndLog() {
        val s = client.status()
        val age = s.updateTimeMs?.let { (System.currentTimeMillis() - it) / 60000 }
        log(
            "Bateria ${s.socPct.fmt(0, "%")} · autonomia ${s.rangeKm.fmt(0, " km")} · " +
                "odômetro ${s.odometerKm.fmt(1, " km")} · altitude ${s.altitudeM.fmt(0, " m")} · " +
                "atualizado há ${age ?: "?"} min"
        )
    }

    private fun confirmLogout() {
        AlertDialog.Builder(this)
            .setTitle("Desconectar a conta Geely?")
            .setMessage("Apaga o login e o certificado guardados neste app.")
            .setPositiveButton("Desconectar") { _, _ ->
                client.logout()
                log("Conta desconectada")
                refreshStatus()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun runStep(name: String, block: () -> Unit) {
        log("$name…")
        io.execute {
            try {
                block()
            } catch (e: GeelyException) {
                log("✗ ${e.message}")
            } catch (e: Exception) {
                log("✗ $name falhou: ${e.javaClass.simpleName}: ${e.message}")
            }
            ui.post { refreshStatus() }
        }
    }

    private fun refreshStatus() {
        val st = client.store
        statusText.text = when {
            st.ready -> "✓ Conectado · carro …${st.vin?.takeLast(4)} · região ${st.region}"
            st.loggedIn -> "Login feito, falta configurar o carro"
            else -> "Não conectado"
        }
    }

    private fun log(line: String) {
        val text = "${timeFmt.format(Date())} $line\n"
        ui.post { logText.text = text + logText.text }
    }

    // ---------- utilidades de tela ----------

    private fun button(t: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.setOnClickListener { onClick() }
        return b
    }

    private fun header(t: String): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = 16f
        v.setTypeface(v.typeface, Typeface.BOLD)
        v.setPadding(0, dp(16), 0, dp(4))
        return v
    }

    private fun note(t: String): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = 13f
        v.setPadding(0, dp(8), 0, 0)
        return v
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
