package br.dev.consumoev.geely

import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

class HttpResult(val code: Int, val body: String)

object GeelyHttp {

    fun send(
        host: String,
        method: String,
        pathAndQuery: String,
        headers: Map<String, String>,
        body: ByteArray?,
        socketFactory: SSLSocketFactory? = null,
        verifier: HostnameVerifier? = null,
        timeoutMs: Int = 30_000,
    ): HttpResult {
        val conn = URL("https://$host$pathAndQuery").openConnection() as HttpsURLConnection
        try {
            if (socketFactory != null) conn.sslSocketFactory = socketFactory
            if (verifier != null) conn.hostnameVerifier = verifier
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.useCaches = false
            conn.instanceFollowRedirects = false
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            if (body != null && method != "GET") {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return HttpResult(code, text)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Conexão com o gateway de controle: aceita só o certificado do servidor com a
     * chave fixada e apresenta o certificado do cliente (mTLS).
     */
    fun controlFactory(host: String, key: PrivateKey, cert: X509Certificate): Pair<SSLSocketFactory, HostnameVerifier> {
        val pin = GeelyConfig.CONTROL_HOST_PINS[host]
            ?: throw GeelyException("Servidor de controle desconhecido: $host")
        return pinnedFactory(host, pin, key, cert)
    }

    fun pinnedFactory(host: String, pin: String, key: PrivateKey, cert: X509Certificate): Pair<SSLSocketFactory, HostnameVerifier> {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(arrayOf<KeyManager>(SingleKeyManager(key, arrayOf(cert))), arrayOf<TrustManager>(PinTrustManager(pin)), SecureRandom())
        return ctx.socketFactory to HostnameVerifier { h, _ -> h == host }
    }

    fun spkiSha256(cert: X509Certificate): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded))

    private class PinTrustManager(private val pin: String) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("não usado")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("sem certificado do servidor")
            leaf.checkValidity()
            if (spkiSha256(leaf) != pin) throw CertificateException("certificado do servidor não confere com o fixado")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }

    private class SingleKeyManager(
        private val key: PrivateKey,
        private val chain: Array<X509Certificate>,
    ) : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(ALIAS)
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String = ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String = ALIAS
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getCertificateChain(alias: String?): Array<X509Certificate> = chain
        override fun getPrivateKey(alias: String?): PrivateKey = key

        companion object {
            const val ALIAS = "geely"
        }
    }
}

class GeelyException(message: String) : Exception(message)
