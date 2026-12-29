package br.dev.consumoev.geely

import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Assinatura HMAC-SHA1 das requisições à nuvem Geely (igual à do app oficial). */
object GeelySigner {
    const val ACCEPT = "application/json;responseformat=3"
    private const val SIG_VERSION = "1.0"
    private const val HEX = "0123456789abcdef"
    private const val ALNUM = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private val rnd = SecureRandom()

    fun nonce(nowMs: Long): String {
        fun pick(chars: String, n: Int) = buildString { repeat(n) { append(chars[rnd.nextInt(chars.length)]) } }
        return "${pick(HEX, 3)}-${pick(HEX, 12)}${pick(ALNUM, 7)}$nowMs"
    }

    /** Equivale a quote(s, safe="!*'();@&=+$?#[]") do Python. */
    fun percentEncode(s: String): String {
        val safe = "!*'();@&=+\$?#[]"
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = (b.toInt() and 0xFF)
            val ch = c.toChar()
            val unreserved = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '_' || ch == '.' || ch == '-' || ch == '~'
            if (c < 0x80 && (unreserved || safe.indexOf(ch) >= 0)) sb.append(ch)
            else sb.append('%').append(HEX.uppercase()[c shr 4]).append(HEX.uppercase()[c and 0xF])
        }
        return sb.toString()
    }

    /** Equivale a parse_qsl(query, keep_blank_values=True). */
    private fun parseQuery(query: String): List<Pair<String, String>> {
        if (query.isEmpty()) return emptyList()
        return query.split("&").filter { it.isNotEmpty() }.map { part ->
            val i = part.indexOf('=')
            val k = if (i < 0) part else part.substring(0, i)
            val v = if (i < 0) "" else part.substring(i + 1)
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }
    }

    fun signString(method: String, path: String, query: String, nonce: String, timestampMs: Long, body: ByteArray): String {
        val canonicalHeaders = "x-api-signature-nonce:$nonce\nx-api-signature-version:$SIG_VERSION\n"
        val canonicalQuery = parseQuery(query).sortedBy { it.first }
            .joinToString("&") { "${it.first}=${percentEncode(it.second)}" }
        val md5 = Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(body))
        return listOf(ACCEPT, canonicalHeaders, canonicalQuery, md5, timestampMs.toString(), method.uppercase(), path)
            .joinToString("\n")
    }

    fun hmac(secret: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        return Base64.getEncoder().encodeToString(mac.doFinal(data.toByteArray(Charsets.UTF_8)))
    }

    /**
     * Cabeçalhos assinados. [deviceId] != null gera o conjunto completo usado no
     * gateway de controle; null gera o do servidor de certificados.
     */
    fun signedHeaders(
        appId: String,
        appSecret: String,
        method: String,
        path: String,
        query: String,
        body: ByteArray,
        deviceId: String?,
        nowMs: Long = System.currentTimeMillis(),
        nonce: String = nonce(nowMs),
    ): LinkedHashMap<String, String> {
        val sig = hmac(appSecret, signString(method, path, query, nonce, nowMs, body))
        val h = LinkedHashMap<String, String>()
        h["X-APP-ID"] = appId
        h["Accept"] = ACCEPT
        h["X-AGENT-TYPE"] = "android"
        h["X-DEVICE-TYPE"] = "mobile"
        h["X-OPERATOR-CODE"] = "geely"
        if (deviceId != null) h["X-DEVICE-IDENTIFIER"] = deviceId
        h["X-ENV-TYPE"] = "production"
        h["X-VERSION"] = "geelyNew"
        if (deviceId != null) {
            h["X-TIMEZONE"] = "UTC"
            h["Accept-Language"] = "en_US"
        }
        h["Content-Type"] = "application/json; charset=utf-8"
        h["X-api-signature-version"] = SIG_VERSION
        h["X-api-signature-nonce"] = nonce
        h["X-timestamp"] = nowMs.toString()
        h["X-signature"] = sig
        h["User-Agent"] = "okhttp/4.11.0"
        return h
    }

    fun md5Hex(s: String): String = hex(MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)))
    fun sha256Hex(s: String): String = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)))
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
