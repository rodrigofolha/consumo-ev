package br.dev.consumoev.monitor

import android.content.Context
import br.dev.consumoev.TripFiles
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Recargas registradas (recargas.json). Campos de cada uma:
 * id, inicio, fim (ms), soc0, soc1 (%), kwh (medido no carregador, opcional), valor (R$, opcional),
 * lugar (texto, opcional), lat, lon, odo, auto (detectada pelo app).
 */
object Charges {
    private const val FILE = "recargas.json"
    private val lock = Any()

    fun file(ctx: Context) = File(TripFiles.dir(ctx), FILE)

    fun all(ctx: Context): JSONArray = synchronized(lock) { read(ctx) }

    /** Grava uma recarga nova ou substitui a de mesmo id. Retorna o id. */
    fun save(ctx: Context, charge: JSONObject): String = synchronized(lock) {
        val id = charge.optString("id").ifBlank { "r" + System.currentTimeMillis() }
        charge.put("id", id)
        val out = JSONArray()
        val list = read(ctx)
        var replaced = false
        for (i in 0 until list.length()) {
            val c = list.optJSONObject(i) ?: continue
            if (c.optString("id") == id) {
                out.put(charge)
                replaced = true
            } else out.put(c)
        }
        if (!replaced) out.put(charge)
        write(ctx, out)
        id
    }

    fun delete(ctx: Context, id: String) = synchronized(lock) {
        val out = JSONArray()
        val list = read(ctx)
        for (i in 0 until list.length()) {
            val c = list.optJSONObject(i) ?: continue
            if (c.optString("id") != id) out.put(c)
        }
        write(ctx, out)
    }

    fun fromDetection(r: ChargeResult): JSONObject {
        val j = JSONObject()
        // Início: última vez que a bateria ainda estava baixa. Fim: hora do dado com o maior %.
        j.put("inicio", maxOf(r.start.readMs, r.start.updateMs ?: 0L).coerceAtMost(r.end.updateMs ?: r.end.readMs))
        j.put("fim", r.end.updateMs ?: r.end.readMs)
        r.start.soc?.let { j.put("soc0", it) }
        r.end.soc?.let { j.put("soc1", it) }
        r.end.odoKm?.let { j.put("odo", it) }
        r.end.lat?.let { j.put("lat", it) }
        r.end.lon?.let { j.put("lon", it) }
        j.put("auto", true)
        return j
    }

    /** Planilha das recargas para enviar. */
    fun toCsv(ctx: Context): File {
        val f = File(TripFiles.dir(ctx), "recargas.csv")
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        val sb = StringBuilder("inicio,fim,soc_inicio_pct,soc_fim_pct,kwh_carregador,valor_reais,lugar,odometro_km,lat,lon,detectada_pelo_app\n")
        val list = all(ctx)
        for (i in 0 until list.length()) {
            val c = list.optJSONObject(i) ?: continue
            fun v(k: String) = if (c.has(k) && c.opt(k) != JSONObject.NULL) c.opt(k).toString() else ""
            fun t(k: String) = v(k).toDoubleOrNull()?.let { fmt.format(java.util.Date(it.toLong())) } ?: ""
            val place = v("lugar").replace(',', ';').replace('\n', ' ')
            sb.append(listOf(t("inicio"), t("fim"), v("soc0"), v("soc1"), v("kwh"), v("valor"), place, v("odo"), v("lat"), v("lon"), v("auto")).joinToString(","))
            sb.append('\n')
        }
        f.writeText(sb.toString())
        return f
    }

    private fun read(ctx: Context): JSONArray {
        val f = file(ctx)
        if (!f.exists()) return JSONArray()
        return try {
            JSONArray(f.readText())
        } catch (e: Exception) {
            // Arquivo danificado: guarda uma cópia em vez de sobrescrever.
            f.copyTo(File(f.parentFile, "recargas_danificado_${System.currentTimeMillis()}.json"), overwrite = true)
            JSONArray()
        }
    }

    private fun write(ctx: Context, data: JSONArray) {
        val f = file(ctx)
        val tmp = File(f.parentFile, "$FILE.tmp")
        tmp.writeText(data.toString())
        if (!tmp.renameTo(f)) {
            f.writeText(data.toString())
            tmp.delete()
        }
    }
}
