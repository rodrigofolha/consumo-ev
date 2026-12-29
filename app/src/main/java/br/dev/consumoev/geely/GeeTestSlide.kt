package br.dev.consumoev.geely

import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.RSAPublicKeySpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/**
 * Captcha de "arrastar a peça" da Geely (GeeTest v4 hospedado em captcha4.geely.com),
 * desenhado pelo próprio app. Quem posiciona a peça é você; o app só envia a resposta.
 * Protocolo adaptado de YossiKon/geely-connect (MIT), sem o resolvedor automático.
 */
object GeeTestSlide {
    private const val HOST = GeelyConfig.CAPTCHA_HOST
    private const val UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) " +
        "AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"

    // Chave pública RSA própria da Geely para o captcha (não é a padrão do GeeTest).
    private const val RSA_N_HEX =
        "a07fe9d66006cb5ff61b6ab0c77208bca38a4674a96f121f9e8406c019ddd3b4" +
            "c2fc0d76e54973328ea5cd08af91ac7cd166a200708f4f5650f405a3ab1d14f9" +
            "c2dd6b94d788de87fa2249ff0826c0bb9b9a1d49d5662888afad8e891b235358" +
            "7a89175cb4dc215764b067b8e4531414d4efb2d7c3cfe7b1f69355968cd9b2ab"
    private const val SERIAL = "7eb32de3afb26299903b0e5bfaee17ab!!3a304286ca668d724d20f4ae2edf4481"
    private val rnd = SecureRandom()

    class Challenge(
        val data: JSONObject,
        val bg: ByteArray,
        val slice: ByteArray,
    ) {
        val lotNumber: String get() = data.optString("lot_number")
        val ypos: Int get() = data.optInt("ypos", -1)
    }

    /** Pede um desafio novo e baixa as duas imagens. Faz rede: fora da thread principal. */
    fun load(): Challenge {
        val callback = "geetest_${System.currentTimeMillis()}"
        val params = linkedMapOf(
            "captcha_id" to GeelyConfig.CAPTCHA_ID,
            "challenge" to UUID.randomUUID().toString(),
            "client_type" to "web",
            "language" to "eng",
            "encryption" to "AES_RSA",
            "ext" to "{\"ua\":\"$UA\"}",
            "callback" to callback,
        )
        val j = jsonp(get("/load", params), callback, "/load")
        if (j.optString("status") != "success") throw GeelyException("Captcha recusado em /load: ${j.toString().take(200)}")
        val d = j.getJSONObject("data")
        val bg = image(d, d.getString("bg"))
        val slice = image(d, d.getString("slice"))
        return Challenge(d, bg, slice)
    }

    /**
     * Envia a resposta (posição da peça, em pixels da imagem). Retorna o objeto com
     * lot_number, pass_token, captcha_output e gen_time, ou lança erro se a peça não encaixou.
     */
    fun verify(ch: Challenge, answerPx: Int, passtimeMs: Int, track: List<IntArray>): JSONObject {
        val plaintext = payload(answerPx, passtimeMs, track)
        val w = encryptW(plaintext)
        val callback = "geetest_${System.currentTimeMillis()}"
        val d = ch.data
        val params = linkedMapOf(
            "lot_number" to d.optString("lot_number"),
            "captcha_id" to d.optString("captcha_id"),
            "client_type" to "web",
            "challenge" to d.optString("challenge"),
            "pt" to (d.opt("pt")?.toString() ?: "10"),
            "payload" to d.optString("payload"),
            "payload_protocol" to (d.opt("payload_protocol")?.toString() ?: "1"),
            "process_token" to d.optString("process_token"),
            "w" to w,
            "callback" to callback,
        )
        val j = jsonp(get("/verify", params), callback, "/verify")
        val data = j.optJSONObject("data")
        if (j.optString("status") != "success" || data == null) {
            throw GeelyException("Captcha: resposta inesperada (${j.toString().take(160)})")
        }
        if (data.optString("result") != "success") {
            throw GeelyException("A peça não encaixou. Tente de novo.")
        }
        // Os campos podem vir direto em data ou dentro de data.seccode.
        val out = JSONObject()
        val sec = data.optJSONObject("seccode")
        for (k in listOf("lot_number", "pass_token", "captcha_output", "gen_time")) {
            val v = data.opt(k) ?: sec?.opt(k)
            if (v == null) throw GeelyException("Captcha aceito, mas sem o campo $k")
            out.put(k, v)
        }
        return out
    }

    // ---------- payload e criptografia ----------

    fun payload(answerPx: Int, passtimeMs: Int, track: List<IntArray>): String {
        val env = quote("{\"roe\":{\"aup\":\"3\",\"sep\":\"3\",\"egp\":\"3\",\"auh\":\"3\"," +
            "\"rew\":\"3\",\"snh\":\"1\",\"res\":\"3\",\"cdc\":\"3\"}}")
        val trackJson = track.joinToString(",", "[", "]") { "[${it[0]},${it[1]},${it[2]}]" }
        val gct = rnd.nextInt().toString()
        return "{\"serial\":\"$SERIAL\",\"env\":\"$env\",\"geetest\":\"captcha\",\"gct\":\"$gct\"," +
            "\"bjpr\":\"zc1h7e6d\",\"em\":{\"ph\":0,\"cp\":0,\"ek\":\"11\",\"wd\":1,\"nt\":0,\"si\":0,\"sc\":0}," +
            "\"type\":\"slide\",\"answer\":$answerPx,\"passtime\":$passtimeMs," +
            "\"trackOffset\":\"${trackJson.replace("\"", "\\\"")}\"}"
    }

    /** AES-128-CBC com chave aleatória (16 caracteres hex) + RSA PKCS#1 v1.5 da chave. */
    fun encryptW(plaintext: String): String {
        val keyHex = ByteArray(8).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val aes = Cipher.getInstance("AES/CBC/PKCS5Padding")
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyHex.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec("0000000000000000".toByteArray(Charsets.UTF_8)))
        val ct = aes.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val pub = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(RSA_N_HEX, 16), BigInteger.valueOf(65537)))
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        rsa.init(Cipher.ENCRYPT_MODE, pub)
        val rk = rsa.doFinal(keyHex.toByteArray(Charsets.UTF_8))
        return hex(ct) + hex(rk)
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** Equivale a urllib.parse.quote(s) do Python (mantém só letras, números, _ . - ~ e /). */
    fun quote(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (c < 0x80 && (ch.isLetterOrDigit() || ch in "_.-~/")) sb.append(ch)
            else sb.append('%').append("%02X".format(c))
        }
        return sb.toString()
    }

    // ---------- rede ----------

    private fun get(path: String, params: Map<String, String>): String {
        val q = params.entries.joinToString("&") { "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}" }
        return String(fetch("https://$HOST$path?$q"), Charsets.UTF_8)
    }

    private fun image(d: JSONObject, path: String): ByteArray {
        if (path.startsWith("http")) return fetch(path)
        val hosts = ArrayList<String>()
        d.optJSONArray("static_servers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val h = arr.optString(i).trim().trimEnd('/')
                if (h.matches(Regex("[A-Za-z0-9.-]+")) && (h.endsWith(".geely.com") || h.endsWith(".geetest.com"))) hosts.add(h)
            }
        }
        if (HOST !in hosts) hosts.add(HOST)
        var last: Exception? = null
        for (h in hosts) {
            try {
                return fetch("https://$h/${path.trimStart('/')}")
            } catch (e: Exception) {
                last = e
            }
        }
        throw GeelyException("Não consegui baixar a imagem do captcha: ${last?.message}")
    }

    private fun fetch(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", UA)
            val code = c.responseCode
            if (code != 200) throw GeelyException("HTTP $code em ${URL(url).path}")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    private fun jsonp(text: String, callback: String, what: String): JSONObject {
        val start = text.indexOf("$callback(")
        val end = text.lastIndexOf(')')
        if (start < 0 || end <= start) throw GeelyException("$what: resposta fora do formato (${text.take(80)})")
        return JSONObject(text.substring(start + callback.length + 1, end))
    }
}
