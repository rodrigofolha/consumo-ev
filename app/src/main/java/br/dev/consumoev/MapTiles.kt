package br.dev.consumoev

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Imagens do mapa do OpenStreetMap, com cache no celular.
 *
 * Segue as regras de uso (https://operations.osmfoundation.org/policies/tiles/): identifica o app,
 * respeita a validade informada pelo servidor (ou 7 dias), revalida com ETag e só baixa o que está na tela.
 */
object MapTiles {
    private const val SERVER = "https://tile.openstreetmap.org"
    private const val WEEK_MS = 7 * 24 * 3_600_000L
    private const val MAX_BYTES = 60L * 1024 * 1024
    private val PATH = Regex("(\\d{1,2})/(\\d{1,7})/(\\d{1,7})\\.png")

    /** [path] no formato z/x/y.png. Null quando não há imagem nem na internet nem no cache. */
    fun get(ctx: Context, path: String): ByteArray? {
        val m = PATH.matchEntire(path) ?: return null
        val (z, x, y) = m.destructured.toList().map { it.toInt() }
        val n = 1 shl z.coerceAtMost(19)
        if (z > 19 || x >= n || y >= n) return null

        val dir = File(ctx.cacheDir, "mapa")
        dir.mkdirs()
        val img = File(dir, "$z-$x-$y.png")
        val info = File(dir, "$z-$x-$y.txt") // validade (ms) e ETag
        val saved = if (info.isFile && img.isFile) info.readText().split("\n") else null
        val expires = saved?.getOrNull(0)?.toLongOrNull() ?: 0L
        if (saved != null && System.currentTimeMillis() < expires) return img.readBytes()

        return try {
            val c = URL("$SERVER/$z/$x/$y.png").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                c.setRequestProperty("User-Agent", "ConsumoEV/${version(ctx)} (Android; +https://github.com/rodrigofolha)")
                saved?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { c.setRequestProperty("If-None-Match", it) }
                val code = c.responseCode
                val until = System.currentTimeMillis() + (maxAge(c.getHeaderField("Cache-Control")) ?: WEEK_MS)
                when {
                    code == 304 && saved != null -> {
                        info.writeText("$until\n${saved.getOrNull(1) ?: ""}")
                        img.readBytes()
                    }
                    code == 200 -> {
                        val body = c.inputStream.use { it.readBytes() }
                        img.writeBytes(body)
                        info.writeText("$until\n${c.getHeaderField("ETag") ?: ""}")
                        prune(dir)
                        body
                    }
                    else -> if (saved != null) img.readBytes() else null
                }
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            if (saved != null) img.readBytes() else null // sem internet: vale a imagem antiga
        }
    }

    private fun maxAge(header: String?): Long? =
        header?.let { Regex("max-age=(\\d+)").find(it) }?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }?.times(1000)

    private fun version(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1"
    } catch (e: Exception) {
        "1"
    }

    /** Apaga as imagens mais antigas quando o cache passa do limite. */
    @Synchronized
    private fun prune(dir: File) {
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_BYTES) return
        for (f in files.filter { it.name.endsWith(".png") }.sortedBy { it.lastModified() }) {
            total -= f.length()
            f.delete()
            File(dir, f.nameWithoutExtension + ".txt").delete()
            if (total <= MAX_BYTES * 3 / 4) return
        }
    }
}
