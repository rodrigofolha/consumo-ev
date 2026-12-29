package br.dev.consumoev.monitor

import android.content.Context
import br.dev.consumoev.TripFiles
import br.dev.consumoev.csv
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

/** Arquivos do monitor automático: um resumo (trajetos.csv) e um arquivo por trajeto. */
object AutoTrips {
    const val SUMMARY_FILE = "trajetos.csv"
    const val SUMMARY_HEADER = "inicio,fim,duracao_min,km,soc_inicio_pct,soc_fim_pct,kwh,kwh_100km," +
        "vel_media_kmh,subida_m,descida_m,alt_min_m,alt_max_m,autonomia_inicio_km,autonomia_fim_km,arquivo," +
        "consumo_bordo_kwh100,maior_trecho_sem_sinal_min"
    private const val SAMPLE_HEADER = "hora_carro,lida_em,soc_pct,autonomia_km,odometro_km,lat,lon,alt_m,evento," +
        "ligado,vel_carro_kmh,parcial1_km,parcial2_km,consumo_medio_kwh100,consumo_trajeto_kwh100"

    private fun iso(ms: Long?): String =
        if (ms == null) "" else SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(ms))

    fun summaryFile(ctx: Context) = File(TripFiles.dir(ctx), SUMMARY_FILE)

    /** Cria o arquivo do trajeto com a última leitura parada. Retorna o nome do arquivo. */
    fun newTrip(ctx: Context, start: Sample): String {
        val t = start.readMs // quando o carro ainda estava parado
        val name = "trajeto_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(t)) + ".csv"
        File(TripFiles.dir(ctx), name).writeText(SAMPLE_HEADER + "\n" + row(start, "parado_antes") + "\n")
        return name
    }

    fun append(ctx: Context, file: String, s: Sample, event: String) {
        File(TripFiles.dir(ctx), file).appendText(row(s, event) + "\n")
    }

    private fun row(s: Sample, event: String) = listOf(
        iso(s.updateMs), iso(s.readMs), s.soc.csv(0), s.rangeKm.csv(0), s.odoKm.csv(1),
        s.lat.csv(6), s.lon.csv(6), s.alt.csv(0), event,
        when (s.engineOn) { true -> "1"; false -> "0"; null -> "" },
        s.speedKmh.csv(0), s.trip1Km.csv(1), s.trip2Km.csv(1), s.avgConsumption.csv(1), s.tripConsumption.csv(1),
    ).joinToString(",")

    /** Lê as leituras de um trajeto (para recalcular o resumo no fim). */
    fun readSamples(ctx: Context, file: String): List<Sample> {
        val f = File(TripFiles.dir(ctx), file)
        if (!f.exists()) return emptyList()
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        fun t(v: String?): Long? = v?.takeIf { it.isNotBlank() }?.let { runCatching { fmt.parse(it)?.time }.getOrNull() }
        return f.readLines().drop(1).filter { it.isNotBlank() }.mapNotNull { line ->
            val c = line.split(",")
            val read = t(c.getOrNull(1)) ?: return@mapNotNull null
            fun d(i: Int) = c.getOrNull(i)?.toDoubleOrNull()
            val engine = when (c.getOrNull(9)) { "1" -> true; "0" -> false; else -> null }
            Sample(read, t(c.getOrNull(0)), d(2), d(3), d(4), d(5), d(6), d(7), engine, d(10), d(11), d(12), d(13), d(14))
        }
    }

    /** Fecha o trajeto: grava a chegada e uma linha no resumo. */
    fun finish(ctx: Context, file: String, end: Sample, capacityKwh: Double): AutoTripSummary? {
        append(ctx, file, end, "chegada")
        val all = readSamples(ctx, file)
        val start = all.firstOrNull() ?: return null
        val moving = all.drop(1).distinctBy { listOf(it.updateMs, it.odoKm) }
        val s = TripMath.summarize(start, moving, capacityKwh)
        val sf = summaryFile(ctx)
        if (!sf.exists()) sf.writeText(SUMMARY_HEADER + "\n")
        val line = listOf(
            iso(s.startMs), iso(s.endMs), ((s.endMs - s.startMs) / 60000.0).csv(0), s.km.csv(1),
            s.socStart.csv(0), s.socEnd.csv(0), s.kwh.csv(2), s.kwhPer100.csv(1), s.avgKmh.csv(0),
            s.gainM.csv(0), s.lossM.csv(0), s.altMin.csv(0), s.altMax.csv(0),
            s.rangeStart.csv(0), s.rangeEnd.csv(0), file,
            s.onboardKwhPer100.csv(1), s.maxGapMin.csv(0),
        ).joinToString(",")
        sf.appendText(line + "\n")
        return s
    }

    /** Linhas do resumo, da mais nova para a mais velha. */
    fun list(ctx: Context): List<Map<String, String>> {
        val f = summaryFile(ctx)
        if (!f.exists()) return emptyList()
        val lines = f.readLines().filter { it.isNotBlank() }
        if (lines.size < 2) return emptyList()
        val h = lines[0].split(",")
        return lines.drop(1).map { l -> h.zip(l.split(",")).toMap() }.reversed()
    }
}

/** Gravação do estado do detector nas preferências (sobrevive a reinícios). */
object SampleJson {
    fun write(s: Sample?): String? {
        if (s == null) return null
        val j = JSONObject().put("r", s.readMs)
        s.updateMs?.let { j.put("u", it) }
        s.soc?.let { j.put("s", it) }
        s.rangeKm?.let { j.put("k", it) }
        s.odoKm?.let { j.put("o", it) }
        s.lat?.let { j.put("la", it) }
        s.lon?.let { j.put("lo", it) }
        s.alt?.let { j.put("a", it) }
        s.engineOn?.let { j.put("e", if (it) 1 else 0) }
        return j.toString()
    }

    fun read(text: String?): Sample? {
        if (text.isNullOrBlank()) return null
        return try {
            val j = JSONObject(text)
            fun d(k: String): Double? = if (j.has(k)) j.getDouble(k) else null
            val engine = if (j.has("e")) j.getLong("e") == 1L else null
            Sample(j.getLong("r"), if (j.has("u")) j.getLong("u") else null, d("s"), d("k"), d("o"), d("la"), d("lo"), d("a"), engine)
        } catch (e: Exception) {
            null
        }
    }
}
