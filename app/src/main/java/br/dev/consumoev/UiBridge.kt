package br.dev.consumoev

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.location.Geocoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.content.FileProvider
import br.dev.consumoev.geely.GeeTestSlide
import br.dev.consumoev.geely.GeelyClient
import br.dev.consumoev.geely.GeelyConfig
import br.dev.consumoev.geely.GeelyException
import br.dev.consumoev.monitor.AutoTrips
import br.dev.consumoev.monitor.Charges
import br.dev.consumoev.monitor.SampleJson
import br.dev.consumoev.monitor.TripMonitorService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/**
 * O que as telas podem pedir ao Android (objeto Nativo no JavaScript).
 * Estes métodos rodam fora da thread principal; as respostas demoradas voltam por doAndroid().
 */
class UiBridge(private val act: MainActivity, private val web: WebView) {

    companion object {
        private val lines = ArrayDeque<String>()

        /** Registro técnico mostrado na tela da conta (só em memória). */
        fun log(text: String) = synchronized(lines) {
            lines.addFirst(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + " " + text)
            while (lines.size > 60) lines.removeLast()
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val geoIo = Executors.newSingleThreadExecutor()
    private val client = GeelyClient.get(act)
    private val kv = act.getSharedPreferences("telas", Context.MODE_PRIVATE)
    private var challenge: GeeTestSlide.Challenge? = null

    @Volatile
    var pendingCharge: String? = null

    @Volatile
    private var closed = false

    fun close() {
        closed = true
        io.shutdownNow()
        geoIo.shutdownNow()
    }

    fun emit(ev: JSONObject) {
        ui.post { if (!closed) web.evaluateJavascript("window.doAndroid && doAndroid($ev)", null) }
    }

    fun flushPending() {
        val id = pendingCharge ?: return
        pendingCharge = null
        emit(JSONObject().put("tipo", "abrir").put("recarga", id))
    }

    // ---------- estado ----------

    @JavascriptInterface
    fun estado(): String {
        val s = LiveState.snapshot
        val st = client.store
        val mp = TripMonitorService.prefs(act)
        // Logo depois de abrir, antes da primeira leitura, vale a última que o registro guardou.
        val last = SampleJson.read(mp.getString("lastSample", null)) ?: SampleJson.read(mp.getString("lastParked", null))
        val car = JSONObject()
            .put("soc", s.cloudSocPct?.toDouble() ?: last?.soc ?: JSONObject.NULL)
            .put("autonomia", s.cloudRangeKm?.toDouble() ?: last?.rangeKm ?: JSONObject.NULL)
            .put("odo", s.cloudOdometerKm ?: last?.odoKm ?: JSONObject.NULL)
            .put("atualizado", s.cloudUpdateMs ?: last?.updateMs ?: JSONObject.NULL)
            .put("lido", s.cloudReadMs ?: last?.readMs ?: JSONObject.NULL)
            .put("lat", s.cloudLat ?: last?.lat ?: JSONObject.NULL)
            .put("lon", s.cloudLon ?: last?.lon ?: JSONObject.NULL)
            .put("ligado", s.cloudEngineOn ?: last?.engineOn ?: JSONObject.NULL)
            .put("carregando", s.cloudCharging == true)
            // Uma falha isolada é comum (túnel, wi-fi trocando); só avisa quando insiste.
            .put("erro", if (s.cloudErrors >= 3) s.cloudStatus.removePrefix("erro: ") else JSONObject.NULL)
        val charge = SampleJson.read(mp.getString("chargeStart", null))?.let { a ->
            val b = SampleJson.read(mp.getString("chargeTop", null)) ?: a
            JSONObject().put("soc0", a.soc ?: JSONObject.NULL).put("soc1", b.soc ?: JSONObject.NULL).put("inicio", a.readMs)
        }
        val enabled = TripMonitorService.isEnabled(act)
        return JSONObject()
            .put("escuro", act.dark)
            .put("app", version())
            .put("versao", TripFiles.fingerprint(act, s.tripName?.takeIf { s.recording }))
            .put("conta", JSONObject()
                .put("pronta", st.ready).put("logado", st.loggedIn)
                .put("email", st.email ?: JSONObject.NULL).put("final", st.vin?.takeLast(4) ?: JSONObject.NULL)
                .put("modelo", st.series ?: JSONObject.NULL).put("regiao", st.region ?: JSONObject.NULL))
            .put("carro", car)
            .put("monitor", JSONObject()
                .put("ligado", enabled)
                .put("andando", enabled && mp.getBoolean("driving", false))
                .put("arquivo", mp.getString("tripFile", null) ?: JSONObject.NULL)
                .put("recarga", if (enabled && charge != null) charge else JSONObject.NULL))
            .put("gravacao", JSONObject()
                .put("ativa", s.recording).put("km", s.distanceKm)
                .put("velocidade", s.gpsSpeedKmh?.toDouble() ?: JSONObject.NULL)
                .put("altitude", s.altitudeM ?: JSONObject.NULL)
                .put("arquivo", if (s.recording) "${s.tripName}.csv" else JSONObject.NULL)
                .put("mensagem", s.message ?: JSONObject.NULL))
            .put("permissoes", JSONObject()
                .put("bateria", act.ignoringBatteryLimits()).put("alarmes", act.exactAlarmsAllowed())
                .put("local", act.has(Manifest.permission.ACCESS_FINE_LOCATION)))
            .put("cfg", JSONObject().put("capacidade", Prefs.capacity(act)))
            .toString()
    }

    private fun version(): String = try {
        act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }

    @JavascriptInterface
    fun registro(): String = synchronized(lines) { lines.joinToString("\n") }

    @JavascriptInterface
    fun ler(key: String): String = kv.getString(key, "") ?: ""

    @JavascriptInterface
    fun gravar(key: String, value: String) = kv.edit().putString(key, value).apply()

    @JavascriptInterface
    fun capacidade(kwh: Double) = Prefs.setCapacity(act, kwh.toFloat())

    // ---------- registro automático e GPS ----------

    @JavascriptInterface
    fun monitor(on: Boolean) {
        ui.post {
            try {
                if (on) {
                    TripMonitorService.start(act)
                    act.askNotifications()
                } else TripMonitorService.stop(act)
            } catch (e: Exception) {
                log("Registro automático: ${e.message}")
                act.toast("O Android não deixou ligar o registro agora")
            }
        }
    }

    @JavascriptInterface
    fun segundoPlano() {
        ui.post { act.askBackground() }
    }

    /** Tela do Android onde cada tipo de notificação do app pode ser desligado. */
    @JavascriptInterface
    fun notificacoes() {
        ui.post {
            runCatching {
                act.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName))
            }
        }
    }

    @JavascriptInterface
    fun gravar_gps(on: Boolean) {
        ui.post { if (on) act.startGps() else TripRecorderService.stop(act) }
    }

    @JavascriptInterface
    fun anotarBateria(pct: Double) {
        ui.post { TripRecorderService.markBattery(act, pct.toFloat()) }
    }

    @JavascriptInterface
    fun lerCarro() {
        if (TripMonitorService.isEnabled(act)) {
            ui.post { runCatching { TripMonitorService.start(act) } }
        } else io.execute {
            try {
                LiveState.cloudOk(client.status())
            } catch (e: Exception) {
                LiveState.cloudFailed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    // ---------- recargas e arquivos ----------

    @JavascriptInterface
    fun recargas(): String = Charges.all(act).toString()

    @JavascriptInterface
    fun salvarRecarga(json: String): String = Charges.save(act, JSONObject(json))

    @JavascriptInterface
    fun apagarRecarga(id: String) = Charges.delete(act, id)

    /** Os outros gastos em planilha, para irem junto quando os dados são enviados. */
    @JavascriptInterface
    fun planilhaGastos(csv: String) {
        val f = File(TripFiles.dir(act), "gastos.csv")
        if (csv.isBlank()) f.delete() else f.writeText(csv)
    }

    @JavascriptInterface
    fun arquivos(): String {
        val out = JSONArray()
        TripFiles.exportable(act).forEach {
            out.put(JSONObject().put("nome", it.name).put("tam", it.length()).put("t", it.lastModified()))
        }
        return out.toString()
    }

    @JavascriptInterface
    fun apagarArquivo(name: String) {
        val f = TripFiles.byName(act, name) ?: return
        val s = LiveState.snapshot
        val inUse = (s.recording && f.nameWithoutExtension == s.tripName) ||
            f.name == TripMonitorService.prefs(act).getString("tripFile", null)
        if (inUse) {
            ui.post { act.toast("Este arquivo ainda está sendo gravado") }
            return
        }
        AutoTrips.forget(act, f.name)
        f.delete()
    }

    /** Envia um arquivo, ou todos quando o nome vem vazio. As recargas vão em planilha. */
    @JavascriptInterface
    fun enviar(name: String) {
        val chosen = if (name.isBlank()) TripFiles.exportable(act) else listOfNotNull(TripFiles.byName(act, name))
        val files = chosen.map { if (it.name == Charges.file(act).name) Charges.toCsv(act) else it }
        if (files.isEmpty()) return
        val uris = ArrayList<Uri>(files.map { FileProvider.getUriForFile(act, "${act.packageName}.files", it) })
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.type = "text/csv"
        send.putExtra(Intent.EXTRA_SUBJECT, "Consumo EV")
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ui.post { act.startActivity(Intent.createChooser(send, "Enviar dados")) }
    }

    @JavascriptInterface
    fun mapa(lat: Double, lon: Double) {
        ui.post {
            try {
                act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon")))
            } catch (e: Exception) {
                act.toast("Nenhum aplicativo de mapas instalado")
            }
        }
    }

    /** Página de créditos do mapa. */
    @JavascriptInterface
    fun creditoMapa() {
        ui.post {
            runCatching { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright"))) }
        }
    }

    /** Nome da rua, do bairro e da cidade (serviço de endereços do Android; precisa de internet). */
    @JavascriptInterface
    fun endereco(key: String, lat: Double, lon: Double) {
        if (closed || !Geocoder.isPresent()) return
        geoIo.execute {
            val data = try {
                @Suppress("DEPRECATION")
                Geocoder(act, Locale.forLanguageTag("pt-BR")).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { a ->
                    JSONObject()
                        .put("rua", a.thoroughfare ?: JSONObject.NULL)
                        .put("bairro", a.subLocality ?: JSONObject.NULL)
                        .put("cidade", a.locality ?: a.subAdminArea ?: JSONObject.NULL)
                }
            } catch (e: Exception) {
                null
            }
            emit(JSONObject().put("tipo", "endereco").put("chave", key).put("dados", data ?: JSONObject.NULL))
        }
    }

    // ---------- conta Geely ----------

    @JavascriptInterface
    fun captcha() {
        io.execute {
            try {
                val ch = GeeTestSlide.load()
                val bg = size(ch.bg)
                val piece = size(ch.slice)
                challenge = ch
                val y = when {
                    piece.second >= bg.second * 0.9 -> 0
                    ch.ypos >= 0 -> ch.ypos
                    else -> (bg.second - piece.second) / 2
                }
                emit(JSONObject().put("tipo", "captcha")
                    .put("fundo", Base64.getEncoder().encodeToString(ch.bg))
                    .put("peca", Base64.getEncoder().encodeToString(ch.slice))
                    .put("lf", bg.first).put("af", bg.second).put("lp", piece.first).put("y", y))
            } catch (e: Exception) {
                fail("captcha", "Não consegui carregar a verificação", e)
            }
        }
    }

    private fun size(img: ByteArray): Pair<Int, Int> {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(img, 0, img.size, o)
        if (o.outWidth <= 0) throw GeelyException("a imagem da verificação veio inválida")
        return o.outWidth to o.outHeight
    }

    @JavascriptInterface
    fun captchaEnviar(email: String, answer: Int, ms: Int, trackJson: String) {
        val ch = challenge ?: return
        io.execute {
            val pass = try {
                val a = JSONArray(trackJson)
                val track = (0 until a.length()).map { i ->
                    val p = a.getJSONArray(i)
                    intArrayOf(p.getInt(0), p.getInt(1), p.getInt(2))
                }
                GeeTestSlide.verify(ch, answer, ms, track)
            } catch (e: Exception) {
                log("Verificação: ${e.message}")
                emit(JSONObject().put("tipo", "captcha-erro").put("erro", "A peça não encaixou. Tente de novo."))
                return@execute
            }
            try {
                client.sendOtp(email, pass)
                log("Código enviado")
                emit(JSONObject().put("tipo", "codigo"))
            } catch (e: Exception) {
                fail("codigo", "O código não foi enviado", e)
            }
        }
    }

    @JavascriptInterface
    fun entrar(email: String, code: String) {
        io.execute {
            try {
                client.login(email, code)
                log("Login aceito")
            } catch (e: Exception) {
                fail("conectado", "A Geely não aceitou o código", e)
                return@execute
            }
            setupCar(true)
        }
    }

    @JavascriptInterface
    fun configurarCarro() {
        io.execute { setupCar(false) }
    }

    private fun setupCar(isNew: Boolean) {
        try {
            step("Procurando o carro")
            val cars = client.listVehicles()
            log("Carros na conta: ${cars.size}")
            val car = cars.firstOrNull() ?: throw GeelyException("nenhum carro encontrado nesta conta")
            client.selectVehicle(car)
            log("Campos de região: ${GeelyConfig.regionHints(car)}")
            step("Autorizando este celular")
            client.provisionCert().forEach { log(it) }
            step("Lendo a bateria")
            read(isNew)
        } catch (e: Exception) {
            fail("conectado", "Entrei na conta, mas não consegui ligar ao carro", e)
        }
    }

    @JavascriptInterface
    fun testar() {
        io.execute {
            try {
                read(false)
            } catch (e: Exception) {
                LiveState.cloudFailed(e.message ?: e.javaClass.simpleName)
                fail("conectado", "Não consegui ler o carro", e)
            }
        }
    }

    private fun read(isNew: Boolean) {
        val s = client.status()
        LiveState.cloudOk(s)
        log("Bateria ${s.socPct.fmt(0, "%")}, autonomia ${s.rangeKm.fmt(0, " km")}, odômetro ${s.odometerKm.fmt(1, " km")}")
        emit(JSONObject().put("tipo", "conectado").put("novo", isNew)
            .put("texto", if (isNew) "Conta conectada, bateria em ${s.socPct.fmt(0, "%")}" else "Bateria em ${s.socPct.fmt(0, "%")}"))
    }

    @JavascriptInterface
    fun sair() {
        ui.post { TripMonitorService.stop(act) }
        client.logout()
        LiveState.cloudCleared()
        log("Conta desconectada")
    }

    private fun step(text: String) {
        log(text)
        emit(JSONObject().put("tipo", "andamento").put("texto", text))
    }

    private fun fail(kind: String, what: String, e: Exception) {
        val why = if (e is GeelyException) e.message else "verifique a internet (${e.javaClass.simpleName})"
        log("$what: ${e.message ?: e.javaClass.simpleName}")
        emit(JSONObject().put("tipo", kind).put("erro", "$what: $why"))
    }
}
