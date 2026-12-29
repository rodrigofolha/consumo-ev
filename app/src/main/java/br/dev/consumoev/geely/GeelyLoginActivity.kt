package br.dev.consumoev.geely

import android.app.Activity
import android.app.AlertDialog
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import br.dev.consumoev.fmt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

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
        root.addView(button("Refazer só o certificado") {
            runStep("Certificado") { client.provisionCert().forEach { log(it) }; log("Certificado criado") }
        })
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

    private fun openCaptcha() {
        val email = emailInput.text.toString().trim()
        if (!email.contains("@")) {
            log("Digite o e-mail da conta Geely")
            return
        }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), 0)
        val info = TextView(this)
        info.textSize = 14f
        val view = SlideCaptchaView(this)
        val bar = SeekBar(this)
        bar.max = 1000
        box.addView(info)
        box.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        box.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))

        var challenge: GeeTestSlide.Challenge? = null
        val track = ArrayList<IntArray>()
        var t0 = 0L

        fun loadChallenge() {
            challenge = null
            info.text = "Carregando desafio…"
            bar.isEnabled = false
            bar.progress = 0
            view.offsetPx = 0f
            io.execute {
                try {
                    val ch = GeeTestSlide.load()
                    val bg = BitmapFactory.decodeByteArray(ch.bg, 0, ch.bg.size)
                    val piece = BitmapFactory.decodeByteArray(ch.slice, 0, ch.slice.size)
                    if (bg == null || piece == null) throw GeelyException("Imagem do captcha inválida")
                    ui.post {
                        challenge = ch
                        view.setImages(bg, piece, ch.ypos)
                        info.text = "Arraste a barra até a peça encaixar no buraco da imagem."
                        bar.isEnabled = true
                    }
                } catch (e: Exception) {
                    val msg = e.message ?: e.javaClass.simpleName
                    ui.post { info.text = "Erro ao carregar o desafio: $msg" }
                    log("✗ captcha: $msg")
                }
            }
        }

        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                t0 = SystemClock.uptimeMillis()
                track.clear()
                track.add(intArrayOf(0, 0, 0))
            }

            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val x = progress / 1000f * view.maxOffsetPx
                view.offsetPx = x
                if (t0 > 0) track.add(intArrayOf(x.roundToInt(), 0, (SystemClock.uptimeMillis() - t0).toInt()))
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val ch = challenge ?: return
                val answer = (bar.progress / 1000f * view.maxOffsetPx).roundToInt()
                val passtime = (SystemClock.uptimeMillis() - t0).toInt().coerceAtLeast(300)
                val pts = thin(track)
                bar.isEnabled = false
                info.text = "Conferindo…"
                io.execute {
                    try {
                        val v = GeeTestSlide.verify(ch, answer, passtime, pts)
                        ui.post {
                            captchaDialog?.dismiss()
                            runStep("Envio do código") {
                                client.sendOtp(email, v)
                                log("Código enviado para $email. Confira a caixa de entrada (e o spam).")
                            }
                        }
                    } catch (e: Exception) {
                        val msg = e.message ?: e.javaClass.simpleName
                        log("captcha: $msg")
                        ui.post {
                            info.text = msg
                            ui.postDelayed({ loadChallenge() }, 1500)
                        }
                    }
                }
            }
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle("Encaixe a peça")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Fechar", null)
            .setNeutralButton("Outro desafio", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { loadChallenge() }
        captchaDialog = dialog
        log("Abrindo captcha…")
        loadChallenge()
    }

    /** Reduz o trajeto a no máximo ~40 pontos, mantendo o primeiro e o último. */
    private fun thin(points: List<IntArray>): List<IntArray> {
        if (points.size <= 40) return points.toList()
        val step = points.size / 39.0
        val out = (0 until 39).map { points[(it * step).toInt()] }.toMutableList()
        out.add(points.last())
        return out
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
            log("Carro …${client.store.vin?.takeLast(4)} · modelo ${client.store.series} · região ${region ?: "não informada"}")
            log("Campos de região: ${GeelyConfig.regionHints(car)}")
            client.provisionCert().forEach { log(it) }
            log("Certificado do app criado (região ${client.store.region})")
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
