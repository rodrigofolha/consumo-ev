package br.dev.consumoev

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import br.dev.consumoev.geely.GeelyClient
import br.dev.consumoev.geely.GeelyLoginActivity
import java.io.File

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var statusText: TextView
    private lateinit var startButton: Button
    private lateinit var liveText: TextView
    private lateinit var carText: TextView
    private lateinit var cloudText: TextView
    private lateinit var cloudButton: Button
    private lateinit var pctInput: EditText
    private lateinit var capInput: EditText
    private lateinit var tripsBox: LinearLayout
    private var lastRecording = false

    private val ticker = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val p = dp(16)
        root.setPadding(p, p, p, p)

        statusText = TextView(this)
        statusText.textSize = 16f
        root.addView(statusText)

        startButton = Button(this)
        startButton.setOnClickListener { toggleRecording() }
        root.addView(startButton)

        root.addView(header("Ao vivo"))
        liveText = mono()
        root.addView(liveText)

        root.addView(header("Bateria lida no painel (%)"))
        pctInput = EditText(this)
        pctInput.hint = "ex.: 82"
        pctInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        root.addView(inputRow(pctInput, "Registrar") { registerManualPct() })

        root.addView(header("Capacidade útil da bateria (kWh)"))
        capInput = EditText(this)
        capInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        capInput.setText(Prefs.capacity(this).fmt(1))
        root.addView(inputRow(capInput, "Salvar") { saveCapacity() })

        root.addView(header("Nuvem Geely (app remoto)"))
        cloudText = mono()
        root.addView(cloudText)
        cloudButton = Button(this)
        cloudButton.setOnClickListener { startActivity(Intent(this, GeelyLoginActivity::class.java)) }
        root.addView(cloudButton)

        root.addView(header("Dados do carro (Android Auto)"))
        carText = mono()
        root.addView(carText)

        root.addView(header("Viagens gravadas"))
        tripsBox = LinearLayout(this)
        tripsBox.orientation = LinearLayout.VERTICAL
        root.addView(tripsBox)

        val scroll = ScrollView(this)
        scroll.fitsSystemWindows = true
        scroll.addView(root)
        setContentView(scroll)

        requestNeededPermissions()
    }

    override fun onResume() {
        super.onResume()
        refreshTrips()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    // ---------- ações ----------

    private fun toggleRecording() {
        if (LiveState.snapshot.recording) {
            TripRecorderService.stop(this)
        } else {
            if (!hasLocationPermission()) {
                requestNeededPermissions()
                toast("Permita a localização para gravar")
                return
            }
            TripRecorderService.start(this)
        }
        handler.postDelayed({ render() }, 300L)
    }

    private fun registerManualPct() {
        val v = pctInput.text.toString().replace(',', '.').trim().toFloatOrNull()
        if (v == null || v < 0f || v > 100f) {
            toast("Digite um valor entre 0 e 100")
            return
        }
        TripRecorderService.markBattery(this, v)
        pctInput.setText("")
        toast("Bateria registrada: ${v.fmt(1, "%")}")
        render()
    }

    private fun saveCapacity() {
        val v = capInput.text.toString().replace(',', '.').trim().toFloatOrNull()
        if (v == null || v < 5f || v > 200f) {
            toast("Valor inválido")
            return
        }
        Prefs.setCapacity(this, v)
        toast("Capacidade salva: ${v.fmt(1, " kWh")}")
        refreshTrips()
    }

    private fun share(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/csv"
        send.putExtra(Intent.EXTRA_STREAM, uri)
        send.putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Enviar viagem"))
    }

    private fun confirmDelete(file: File) {
        val s = LiveState.snapshot
        if (s.recording && s.tripName == file.nameWithoutExtension) {
            toast("Pare a gravação antes de apagar")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Apagar ${file.name}?")
            .setPositiveButton("Apagar") { _, _ ->
                file.delete()
                refreshTrips()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- tela ----------

    private fun render() {
        val s = LiveState.snapshot
        val cap = Prefs.capacity(this)

        statusText.text = when {
            !hasLocationPermission() -> "⚠ Sem permissão de localização"
            s.recording -> "● Gravando: ${s.tripName}"
            else -> "Parado"
        }
        s.message?.let { statusText.append("\n$it") }
        startButton.text = if (s.recording) "Parar viagem" else "Iniciar viagem"

        val elapsed = if (s.recording) System.currentTimeMillis() - s.tripStartMs else 0L
        val start = s.startBatteryPct?.toDouble()
        val now = s.bestBatteryPct?.toDouble()
        val kwh = Consumption.kwhUsed(start, now, cap)
        val per100 = Consumption.kwhPer100km(kwh, s.distanceKm)

        liveText.text = buildString {
            appendLine("Tempo        ${formatDuration(elapsed)}")
            appendLine("Distância    ${s.distanceKm.fmt(2, " km")}")
            appendLine("Velocidade   ${s.gpsSpeedKmh.fmt(0, " km/h")} (GPS)")
            appendLine("Altitude     ${s.altitudeM.fmt(0, " m")} (±${s.gpsAccuracyM.fmt(0, " m")})")
            appendLine("Subida       +${s.elevGainM.fmt(0, " m")}  descida -${s.elevLossM.fmt(0, " m")}")
            appendLine("Bateria      início ${start.fmt(1, "%")} → agora ${now.fmt(1, "%")}")
            appendLine("Gasto        ${kwh.fmt(2, " kWh")}")
            append("Consumo      ${per100.fmt(1, " kWh/100 km")}")
        }

        carText.text = buildString {
            appendLine("Conectado    ${if (s.carConnected) "sim" else "não (abra o Consumo EV na tela do carro)"}")
            appendLine("API do carro ${s.carApiLevel ?: "—"}")
            appendLine("Modelo       ${s.carModel ?: "—"}")
            appendLine("Bateria      ${s.carBatteryPct.fmt(1, "%")} (${s.carBatteryStatus})")
            appendLine("Autonomia    ${s.carRangeKm.fmt(0, " km")}")
            appendLine("Velocidade   ${s.carSpeedKmh.fmt(0, " km/h")} (${s.carSpeedStatus})")
            append("Odômetro     ${s.carOdometerKm.fmt(1, " km")} (${s.carOdometerStatus})")
            s.carMessage?.let { append("\n$it") }
        }

        val geely = GeelyClient.get(this).store
        cloudButton.text = if (geely.ready) "Conta Geely: testar / reconfigurar" else "Conectar conta Geely"
        cloudText.text = buildString {
            appendLine("Conta        ${if (geely.ready) "conectada (carro …${geely.vin?.takeLast(4)})" else "não conectada"}")
            appendLine("Bateria      ${s.cloudSocPct.fmt(0, "%")}  autonomia ${s.cloudRangeKm.fmt(0, " km")}")
            appendLine("Odômetro     ${s.cloudOdometerKm.fmt(1, " km")}")
            val carAge = s.cloudUpdateMs?.let { (System.currentTimeMillis() - it) / 60000 }
            val readAge = s.cloudReadMs?.let { (System.currentTimeMillis() - it) / 1000 }
            appendLine("Dado do carro de ${carAge?.let { "$it min atrás" } ?: "—"}")
            append("Última leitura ${readAge?.let { "há $it s" } ?: "—"} · ${s.cloudStatus}")
        }

        if (lastRecording && !s.recording) refreshTrips()
        lastRecording = s.recording
    }

    private fun refreshTrips() {
        tripsBox.removeAllViews()
        val files = TripFiles.list(this)
        if (files.isEmpty()) {
            val empty = TextView(this)
            empty.text = "Nenhuma viagem ainda."
            tripsBox.addView(empty)
            return
        }
        val cap = Prefs.capacity(this)
        for (f in files.take(30)) {
            val info = TextView(this)
            info.text = TripAnalyzer.analyze(f)?.describe(cap) ?: f.name
            info.setPadding(0, dp(12), 0, dp(4))
            tripsBox.addView(info)

            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            val sendBtn = Button(this)
            sendBtn.text = "Enviar CSV"
            sendBtn.setOnClickListener { share(f) }
            row.addView(sendBtn)
            val delBtn = Button(this)
            delBtn.text = "Apagar"
            delBtn.setOnClickListener { confirmDelete(f) }
            row.addView(delBtn)
            tripsBox.addView(row)
        }
    }

    // ---------- permissões e utilidades ----------

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    private fun inputRow(input: EditText, buttonText: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val b = Button(this)
        b.text = buttonText
        b.setOnClickListener { onClick() }
        row.addView(b)
        return row
    }

    private fun header(t: String): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = 16f
        v.setTypeface(v.typeface, Typeface.BOLD)
        v.setPadding(0, dp(16), 0, dp(4))
        return v
    }

    private fun mono(): TextView {
        val v = TextView(this)
        v.typeface = Typeface.MONOSPACE
        v.textSize = 13f
        return v
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
