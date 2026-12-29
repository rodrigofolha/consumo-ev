package br.dev.consumoev.geely

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import br.dev.consumoev.fmt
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
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(CaptchaBridge(email), "Android")
        web.loadDataWithBaseURL("https://${GeelyConfig.CAPTCHA_HOST}/", captchaHtml(), "text/html", "utf-8", null)
        captchaDialog = AlertDialog.Builder(this)
            .setTitle("Resolva o captcha")
            .setView(web)
            .setNegativeButton("Cancelar", null)
            .show()
        log("Abrindo captcha…")
    }

    private fun captchaHtml(): String = """
        <!DOCTYPE html><html><head>
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>body{font-family:sans-serif;padding:16px;min-height:420px}</style>
        <script src="https://static.geetest.com/v4/gt4.js"></script>
        </head><body>
        <p id="msg">Carregando captcha…</p>
        <script>
        function say(t){document.getElementById('msg').innerText=t;}
        if (typeof initGeetest4 !== 'function') {
          Android.onError('Não foi possível carregar o captcha (gt4.js)');
        } else {
          initGeetest4({
            captchaId: '${GeelyConfig.CAPTCHA_ID}',
            product: 'bind',
            language: 'eng',
            protocol: 'https://',
            apiServers: ['${GeelyConfig.CAPTCHA_HOST}']
          }, function (c) {
            c.onReady(function(){ say('Resolva o desafio.'); c.showCaptcha(); })
             .onSuccess(function(){ Android.onResult(JSON.stringify(c.getValidate())); })
             .onError(function(e){ Android.onError(JSON.stringify(e)); })
             .onClose(function(){ say('Captcha fechado. Toque em Cancelar e tente de novo.'); });
          });
        }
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
        fun onError(json: String) {
            ui.post { log("Erro no captcha: $json") }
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
