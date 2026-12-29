package br.dev.consumoev.geely

import android.content.Context
import java.io.ByteArrayInputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Leitura do estado do carro na nuvem Geely. */
data class CloudStatus(
    val socPct: Double?,
    val rangeKm: Double?,
    val odometerKm: Double?,
    val updateTimeMs: Long?,
    val lat: Double?,
    val lon: Double?,
    val altitudeM: Double?,
    val engineOn: Boolean? = null,
    val speedKmh: Double? = null,
    val trip1Km: Double? = null,
    val trip2Km: Double? = null,
    val avgConsumption: Double? = null,
    val tripConsumption: Double? = null,
    val charging: Boolean? = null,
    val plugged: Boolean? = null,
)

/**
 * Cliente da nuvem Geely. Todas as funções fazem rede: chame fora da thread principal.
 * Uma instância por processo (ver [get]) para compartilhar a sessão (JWT).
 */
class GeelyClient private constructor(ctx: Context) {

    companion object {
        @Volatile
        private var instance: GeelyClient? = null

        fun get(ctx: Context): GeelyClient =
            instance ?: synchronized(this) {
                instance ?: GeelyClient(ctx.applicationContext).also { instance = it }
            }

        private val SUCCESS_LOGIN = setOf("10000000")
        private val SUCCESS_TSP = setOf("1000")
        private val AUTH_FAIL = setOf("60000000", "60000001", "60000110", "1402")
        // "token de outra região" (1501) e "assinatura inválida" (1445): tenta a próxima região
        private val REGION_MISMATCH = setOf("1501", "1445")
    }

    val store = GeelyStore(ctx)
    private val lock = Any()
    private var jwt: String? = null
    private var jwtExpMs: Long = 0L

    // ---------------- login ----------------

    private fun appHeaders(withSession: Boolean): MutableMap<String, String> {
        val now = System.currentTimeMillis()
        val h = linkedMapOf(
            "Content-Type" to "application/json",
            "User-Agent" to "geely/1.9.8 (iPhone; iOS 26.3.1; Scale/3.00)",
            "version" to "1.9.8",
            "devicename" to "Consumo EV",
            "model" to "iPhone",
            "system-flag" to "1",
            "systemversion" to "26.3.1",
            "countrycode" to GeelyConfig.COUNTRY,
            "accept-language" to "en-GB",
            "lang" to "en-GB",
            "accept" to "*/*",
            "devicehardwareidfa" to store.idfa,
            "devicehardwareidfv" to store.idfv,
            "requesttime" to now.toString(),
            "requestid" to now.toString() + UUID.randomUUID().toString().replace("-", "").take(12),
        )
        if (withSession) {
            store.token?.let { h["token"] = it }
            store.userId?.let { h["userid"] = it }
        }
        return h
    }

    private fun json(text: String, step: String): JSONObject = try {
        JSONObject(text)
    } catch (e: Exception) {
        throw GeelyException("$step: resposta não é JSON (${text.take(120)})")
    }

    private fun codeOf(j: JSONObject): String = j.opt("code")?.toString() ?: ""

    private fun describe(j: JSONObject): String {
        val msg = j.optString("message").ifBlank { j.optString("msg") }.ifBlank { j.optString("hint") }
        return "código ${codeOf(j)}${if (msg.isNotBlank()) " – $msg" else ""}"
    }

    /** Passo 1: com o captcha resolvido, pede o envio do código por e-mail. */
    fun sendOtp(email: String, captcha: JSONObject) {
        val body = JSONObject()
            .put("captchaType", "2")
            .put("passToken", captcha.getString("pass_token"))
            .put("platform", "ios-login")
            .put("lotNumber", captcha.getString("lot_number"))
            .put("captchaOutput", captcha.getString("captcha_output"))
            .put("genTime", captcha.get("gen_time").toString())
            .put("email", email)
            .put("captchaScene", "101")
        val r = GeelyHttp.send(GeelyConfig.LOGIN_HOST, "POST", "/cidpsso/captcha/v3/getCaptcha",
            appHeaders(false), body.toString().toByteArray())
        val j = json(r.body, "Envio do código")
        if (!(j.optBoolean("success") || codeOf(j) in SUCCESS_LOGIN)) {
            throw GeelyException("A Geely recusou o envio do código: ${describe(j)}")
        }
        store.email = email
    }

    /** Passo 2: troca o código do e-mail pela sessão da conta. */
    fun login(email: String, otp: String) {
        val body = JSONObject()
            .put("countryCode", GeelyConfig.COUNTRY)
            .put("account", email)
            .put("code", otp)
            .put("registerSource", 102)
            .put("loginType", 3)
            .put("accountType", 2)
        val r = GeelyHttp.send(GeelyConfig.LOGIN_HOST, "POST", "/cidpsso/user/v3/login",
            appHeaders(false), body.toString().toByteArray())
        val j = json(r.body, "Login")
        val data = j.optJSONObject("data")
        val token = data?.optString("token").orEmpty()
        val uid = data?.opt("userId")?.toString().orEmpty()
        if (token.isBlank() || uid.isBlank()) throw GeelyException("Login recusado: ${describe(j)}")
        store.email = email
        store.token = token
        store.userId = uid
        synchronized(lock) { jwt = null; jwtExpMs = 0 }
    }

    /** Passo 3: carros da conta. */
    fun listVehicles(): List<JSONObject> {
        val r = GeelyHttp.send(GeelyConfig.APP_HOST, "GET", "/cidpcar/vehicleOwner/v2/controlCars",
            appHeaders(true), null)
        val j = json(r.body, "Lista de carros")
        if (codeOf(j) in AUTH_FAIL) throw GeelyException("Sessão recusada ao listar carros: ${describe(j)}")
        val arr: JSONArray = j.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    /** Escolhe o carro. Retorna a região detectada no registro (null se não veio). */
    fun selectVehicle(v: JSONObject): String? {
        val vin = GeelyConfig.text(v, "vin") ?: throw GeelyException("O carro não veio com VIN")
        val region = GeelyConfig.resolveRegion(v)
        store.vin = vin
        store.series = GeelyConfig.seriesCode(v)
        store.region = region
        store.deviceId = GeelySigner.md5Hex("consumoev:${store.userId}:$vin")
        store.certPem = null
        store.keyPkcs8 = null
        return region
    }

    private fun region(): GeelyConfig.Region {
        val code = store.region ?: "EU"
        return GeelyConfig.REGIONS[code]
            ?: throw GeelyException("Seu carro está na região \"$code\", que este app ainda não suporta")
    }

    /**
     * Passo 4: gera a chave do app e obtém o certificado do carro (mTLS), tentando as
     * regiões possíveis. Retorna a lista de tentativas (para o registro).
     */
    fun provisionCert(): List<String> {
        val notes = ArrayList<String>()
        val candidates = GeelyConfig.candidateRegions(store.region)
        for (code in candidates) {
            val reg = GeelyConfig.REGIONS.getValue(code)
            try {
                provisionCertIn(reg)
                store.region = code
                notes.add("região $code: certificado aceito")
                return notes
            } catch (e: RegionMismatch) {
                notes.add("região $code: ${e.message}")
            }
        }
        throw GeelyException("Nenhuma região aceitou o certificado (${notes.joinToString("; ")})")
    }

    private class RegionMismatch(message: String) : Exception(message)

    private fun provisionCertIn(reg: GeelyConfig.Region) {
        val uid = store.userId ?: throw GeelyException("Faça login primeiro")
        val token = store.token ?: throw GeelyException("Faça login primeiro")

        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        val kp = gen.generateKeyPair()
        val csr = Csr.build(kp, GeelySigner.sha256Hex(uid).take(8))

        val infoBody = JSONObject().put("checkValue", uid).toString().toByteArray()
        val infoHeaders = GeelySigner.signedHeaders(reg.appId, reg.appSecret, "POST", "/auth/cert/info", "", infoBody, null)
        val info = json(GeelyHttp.send(reg.certHost, "POST", "/auth/cert/info", infoHeaders, infoBody).body, "Certificado (1/2)")
        if (codeOf(info) !in SUCCESS_TSP) {
            if (codeOf(info) in REGION_MISMATCH) throw RegionMismatch("recusou (1/2): ${describe(info)}")
            throw GeelyException("Servidor de certificados recusou (1/2): ${describe(info)}")
        }
        val checkCode = info.getJSONObject("data").get("checkCode").toString()

        val fileBody = JSONObject()
            .put("csr", csr)
            .put("identityType", "geelyos")
            .put("accessToken", token)
            .put("deviceId", GeelySigner.sha256Hex("${uid}_geely_ex5_ha"))
            .put("checkCode", checkCode)
            .toString().toByteArray()
        val fileHeaders = GeelySigner.signedHeaders(reg.appId, reg.appSecret, "POST", "/auth/cert/file", "", fileBody, null)
        val file = json(GeelyHttp.send(reg.certHost, "POST", "/auth/cert/file", fileHeaders, fileBody).body, "Certificado (2/2)")
        if (codeOf(file) !in SUCCESS_TSP) {
            if (codeOf(file) in REGION_MISMATCH) throw RegionMismatch("recusou (2/2): ${describe(file)}")
            throw GeelyException("Servidor de certificados recusou (2/2): ${describe(file)}")
        }
        val certPem = file.getJSONObject("data").getString("cert")
        parseCert(certPem) // valida antes de guardar
        store.certPem = certPem
        store.keyPkcs8 = Base64.getEncoder().encodeToString(kp.private.encoded)
        synchronized(lock) { jwt = null; jwtExpMs = 0 }
    }

    private fun parseCert(pem: String): X509Certificate =
        CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(pem.toByteArray())) as X509Certificate

    private fun privateKey(): PrivateKey {
        val b64 = store.keyPkcs8 ?: throw GeelyException("Certificado ainda não criado")
        return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(b64)))
    }

    // ---------------- sessão e leitura ----------------

    private fun controlCall(method: String, path: String, query: String, body: ByteArray, extra: Map<String, String>): JSONObject {
        val reg = region()
        val (factory, verifier) = GeelyHttp.controlFactory(reg.controlHost, privateKey(), parseCert(store.certPem!!))
        val headers = GeelySigner.signedHeaders(reg.appId, reg.appSecret, method, path, query, body, store.deviceId ?: "")
        headers.putAll(extra)
        val pq = if (query.isEmpty()) path else "$path?$query"
        val r = GeelyHttp.send(reg.controlHost, method, pq, headers, body, factory, verifier)
        return json(r.body, "Gateway (HTTP ${r.code})")
    }

    private fun refreshJwt() {
        val reg = region()
        val token = store.token ?: throw GeelyException("Faça login primeiro")
        // 1) código de acesso, emitido pelo mesmo backend regional
        val acBody = JSONObject().put("state", UUID.randomUUID().toString()).toString().toByteArray()
        val acResp = GeelyHttp.send(reg.mintHost, "POST", "/cidpsso/oauth2/v1/getCode",
            mapOf(
                "token" to token,
                "User-Agent" to "okhttp/4.11.0",
                "Content-Type" to "application/json; charset=utf-8",
            ), acBody)
        val ac = json(acResp.body, "Código de acesso")
        if (codeOf(ac) in AUTH_FAIL) throw GeelyException("Sessão da conta expirou: entre de novo (${describe(ac)})")
        if (codeOf(ac) !in SUCCESS_LOGIN) throw GeelyException("Código de acesso recusado: ${describe(ac)}")
        val accessCode = ac.getJSONObject("data").getString("accessCode")
        // 2) troca pelo JWT no gateway de controle (mTLS)
        val body = JSONObject().put("authCode", accessCode).toString().toByteArray()
        val s = controlCall("POST", "/auth/account/session/secure", "identity_type=geelyos", body, emptyMap())
        if (codeOf(s) !in SUCCESS_TSP) {
            val hint = if (codeOf(s) == "8500") " (região da conta não suportada?)" else ""
            throw GeelyException("Sessão do carro recusada$hint: ${describe(s)}")
        }
        val d = s.getJSONObject("data")
        val expires = d.optLong("expiresIn", 7200).let { if (it > 60) it else 7200 }
        jwt = d.getString("accessToken")
        jwtExpMs = System.currentTimeMillis() + expires * 1000
    }

    private fun ensureJwt(): String = synchronized(lock) {
        if (jwt == null || System.currentTimeMillis() > jwtExpMs - 60_000) refreshJwt()
        jwt ?: throw GeelyException("Sessão sem token")
    }

    private fun authedGet(path: String, query: String): JSONObject {
        fun call(token: String) = controlCall("GET", path, query, ByteArray(0), mapOf(
            "Authorization" to token,
            "X-CLIENT-ID" to GeelyConfig.CLIENT_ID,
            "X-VEHICLE-SERIES" to (store.series ?: GeelyConfig.DEFAULT_SERIES),
            "X-VEHICLE-MODEL" to (store.series ?: GeelyConfig.DEFAULT_SERIES),
            "X-Vehicle-IDENTIFIER" to (store.vin ?: ""),
        ))
        var j = call(ensureJwt())
        if (codeOf(j) == "1402") { // sessão derrubada (ex.: app oficial entrou): renova uma vez
            synchronized(lock) { jwt = null; jwtExpMs = 0 }
            j = call(ensureJwt())
        }
        if (codeOf(j) in AUTH_FAIL) throw GeelyException("Sessão recusada: ${describe(j)}")
        return j
    }

    /** Lê bateria, autonomia, odômetro e posição do carro. */
    fun status(): CloudStatus {
        if (!store.ready) throw GeelyException("Conta Geely não configurada")
        val j = authedGet("/remote-control/vehicle/status/${store.vin}", "userId=${store.userId}&latest=&target=")
        if (codeOf(j) !in SUCCESS_TSP && codeOf(j).isNotEmpty()) throw GeelyException("Leitura recusada: ${describe(j)}")
        val vs = j.optJSONObject("data")?.optJSONObject("vehicleStatus")
            ?: throw GeelyException("Resposta sem dados do carro (${describe(j)})")
        val add = vs.optJSONObject("additionalVehicleStatus")
        val ev = add?.optJSONObject("electricVehicleStatus")
        val maint = add?.optJSONObject("maintenanceStatus")
        val basic = vs.optJSONObject("basicVehicleStatus")
        val pos = basic?.optJSONObject("position")
        val run = add?.optJSONObject("runningStatus")
        val engine = when (GeelyConfig.text(basic, "engineStatus")?.lowercase()) {
            "engine_running", "running", "1" -> true
            "engine_off", "off", "0" -> false
            else -> null
        }
        return CloudStatus(
            socPct = num(ev, "chargeLevel"),
            rangeKm = num(ev, "distanceToEmptyOnBatteryOnly"),
            odometerKm = num(maint, "odometer"),
            updateTimeMs = num(vs, "updateTime")?.toLong(),
            lat = coord(num(pos, "latitude"), 90.0),
            lon = coord(num(pos, "longitude"), 180.0),
            altitudeM = num(pos, "altitude"),
            engineOn = engine,
            speedKmh = num(basic, "speed"),
            trip1Km = num(run, "tripMeter1"),
            trip2Km = num(run, "tripMeter2"),
            avgConsumption = num(ev, "averPowerConsumption"),
            tripConsumption = num(ev, "averTraPowerConsumption"),
            charging = charging(ev),
            plugged = GeelyConfig.text(ev, "statusOfChargerConnection")?.let { it != "0" },
        )
    }

    /**
     * Carregando? No AC o carro diz com o código 3 (em alguns modelos 3 é só "cabo ligado", e
     * isCharging / minutos restantes desempatam). No DC o sinal é o contator fechado com a
     * corrente entrando na bateria.
     */
    private fun charging(ev: JSONObject?): Boolean? {
        val code = GeelyConfig.text(ev, "statusOfChargerConnection") ?: return null
        if (code == "3") {
            val minutes = num(ev, "timeToFullyCharged")
            if (minutes != null && minutes > 0 && minutes < 2047) return true
            return GeelyConfig.text(ev, "isCharging")?.lowercase() != "false"
        }
        val dcCurrent = num(ev, "dcChargeIAct")
        return GeelyConfig.text(ev, "dcDcConnectStatus") == "3" && dcCurrent != null && dcCurrent < -0.5
    }

    private fun num(o: JSONObject?, key: String): Double? = o?.opt(key)?.toString()?.toDoubleOrNull()

    /** Posição vem em milissegundos de arco (graus × 3.600.000) ou já em graus. */
    private fun coord(v: Double?, maxAbs: Double): Double? {
        if (v == null) return null
        if (kotlin.math.abs(v) <= maxAbs) return v
        val deg = v / 3_600_000.0
        return if (kotlin.math.abs(deg) <= maxAbs) deg else null
    }

    fun logout() {
        synchronized(lock) { jwt = null; jwtExpMs = 0 }
        store.clearAccount()
    }
}
