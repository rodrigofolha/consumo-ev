package br.dev.consumoev.geely

import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.Signature
import java.util.Base64

/** Monta um pedido de certificado (CSR PKCS#10) com chave EC P-256, em DER puro. */
object Csr {
    private fun len(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        out.write(len(content.size))
        out.write(content)
        return out.toByteArray()
    }

    private fun cat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun seq(vararg parts: ByteArray) = tlv(0x30, cat(*parts))
    private fun set(vararg parts: ByteArray) = tlv(0x31, cat(*parts))

    fun oid(dotted: String): ByteArray {
        val nums = dotted.split(".").map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((nums[0] * 40 + nums[1]).toInt())
        for (v in nums.drop(2)) {
            val stack = ArrayList<Int>()
            var x = v
            stack.add((x and 0x7F).toInt())
            x = x shr 7
            while (x > 0) {
                stack.add(((x and 0x7F) or 0x80).toInt())
                x = x shr 7
            }
            for (i in stack.indices.reversed()) out.write(stack[i])
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun rdn(oid: String, value: String, tag: Int = 0x0C) =
        set(seq(oid(oid), tlv(tag, value.toByteArray(Charsets.UTF_8))))

    /** Retorna o CSR em PEM, assinado com a chave privada do [keyPair]. */
    fun build(keyPair: KeyPair, commonName: String): String {
        val subject = seq(
            rdn("2.5.4.6", "CN", 0x13), // PrintableString
            rdn("2.5.4.8", "ZheJiang"),
            rdn("2.5.4.7", "Hangzhou"),
            rdn("2.5.4.10", "ECARX"),
            rdn("2.5.4.11", "CloudDept"),
            rdn("2.5.4.3", commonName),
        )
        val info = seq(
            tlv(0x02, byteArrayOf(0)),       // versão 0
            subject,
            keyPair.public.encoded,          // SubjectPublicKeyInfo (DER)
            tlv(0xA0, ByteArray(0)),         // atributos vazios
        )
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(info)
        val sig = signer.sign()
        val der = seq(
            info,
            seq(oid("1.2.840.10045.4.3.2")), // ecdsa-with-SHA256
            tlv(0x03, cat(byteArrayOf(0), sig)),
        )
        val b64 = Base64.getEncoder().encodeToString(der).chunked(64).joinToString("\n")
        return "-----BEGIN CERTIFICATE REQUEST-----\n$b64\n-----END CERTIFICATE REQUEST-----\n"
    }
}
