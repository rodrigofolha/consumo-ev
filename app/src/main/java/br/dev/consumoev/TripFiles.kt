package br.dev.consumoev

import android.content.Context
import java.io.File
import java.io.FileFilter

object TripFiles {
    const val HEADER =
        "timestamp,tempo_s,lat,lon,precisao_m,vel_gps_kmh,altitude_m,altitude_suave_m," +
            "distancia_km,subida_acum_m,descida_acum_m," +
            "bateria_carro_pct,autonomia_carro_km,vel_carro_kmh,odometro_km," +
            "bateria_manual_pct,evento," +
            "carro_conectado,carro_api,status_bateria_carro,carro_msg," +
            "soc_nuvem_pct,autonomia_nuvem_km,odometro_nuvem_km,hora_nuvem," +
            "lat_nuvem,lon_nuvem,alt_nuvem,status_nuvem"

    fun dir(ctx: Context): File {
        val d = ctx.getExternalFilesDir("trips") ?: File(ctx.filesDir, "trips")
        d.mkdirs()
        return d
    }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles(FileFilter { it.name.startsWith("viagem_") && it.name.endsWith(".csv") })
            ?.sortedByDescending { it.name }
            ?: emptyList()
}

data class TripSummary(
    val name: String,
    val durationS: Double,
    val distanceKm: Double,
    val gainM: Double,
    val lossM: Double,
    val maxSpeedKmh: Double?,
    val startPct: Double?,
    val endPct: Double?,
    val minAlt: Double?,
    val maxAlt: Double?,
    val batterySource: String? = null,
    val odometerKm: Double? = null,
) {
    val avgSpeedKmh: Double?
        get() = if (durationS > 60.0) distanceKm / (durationS / 3600.0) else null

    fun describe(capacityKwh: Double): String {
        val kwh = Consumption.kwhUsed(startPct, endPct, capacityKwh)
        // o odômetro do carro (via nuvem) é mais confiável que a soma do GPS
        val km = if (odometerKm != null && odometerKm >= 1.0) odometerKm else distanceKm
        val per100 = Consumption.kwhPer100km(kwh, km)
        return buildString {
            appendLine(name)
            if (odometerKm != null && odometerKm > 0.0) appendLine("Odômetro do carro: ${odometerKm.fmt(1, " km")}")
            appendLine(
                "${distanceKm.fmt(1, " km")} · ${formatDuration((durationS * 1000).toLong())}" +
                    " · média ${avgSpeedKmh.fmt(0, " km/h")} · máx ${maxSpeedKmh.fmt(0, " km/h")}"
            )
            appendLine(
                "Subida +${gainM.fmt(0, " m")} / descida -${lossM.fmt(0, " m")}" +
                    " · altitude ${minAlt.fmt(0)}–${maxAlt.fmt(0, " m")}"
            )
            append(
                "Bateria ${startPct.fmt(0, "%")} → ${endPct.fmt(0, "%")}" +
                    " · ${kwh.fmt(1, " kWh")} · ${per100.fmt(1, " kWh/100 km")}" +
                    (batterySource?.let { " ($it)" } ?: "")
            )
            if (per100 != null && per100 > 0.0) append(" · ${(100.0 / per100).fmt(1, " km/kWh")}")
        }
    }
}

object TripAnalyzer {
    fun analyze(file: File): TripSummary? {
        val lines = try {
            file.readLines()
        } catch (e: Exception) {
            return null
        }
        if (lines.size < 2) return null

        val header = lines.first().split(",")
        val iTime = header.indexOf("tempo_s")
        val iDist = header.indexOf("distancia_km")
        val iGain = header.indexOf("subida_acum_m")
        val iLoss = header.indexOf("descida_acum_m")
        val iSpeed = header.indexOf("vel_gps_kmh")
        val iAlt = header.indexOf("altitude_suave_m")
        val iCarPct = header.indexOf("bateria_carro_pct")
        val iManPct = header.indexOf("bateria_manual_pct")
        val iCloudPct = header.indexOf("soc_nuvem_pct")
        val iCloudOdo = header.indexOf("odometro_nuvem_km")

        var duration = 0.0
        var dist = 0.0
        var gain = 0.0
        var loss = 0.0
        var maxSpeed: Double? = null
        // primeira e última leitura de cada fonte de bateria: carro, nuvem, manual
        val first = arrayOfNulls<Double>(3)
        val last = arrayOfNulls<Double>(3)
        var odoFirst: Double? = null
        var odoLast: Double? = null
        var minAlt: Double? = null
        var maxAlt: Double? = null

        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val c = line.split(",")
            fun num(i: Int): Double? = if (i < 0) null else c.getOrNull(i)?.toDoubleOrNull()

            num(iTime)?.let { duration = maxOf(duration, it) }
            num(iDist)?.let { dist = it }
            num(iGain)?.let { gain = it }
            num(iLoss)?.let { loss = it }
            num(iSpeed)?.let { v -> maxSpeed = maxOf(maxSpeed ?: v, v) }
            num(iAlt)?.let { a ->
                minAlt = minOf(minAlt ?: a, a)
                maxAlt = maxOf(maxAlt ?: a, a)
            }
            listOf(iCarPct, iCloudPct, iManPct).forEachIndexed { k, idx ->
                num(idx)?.let { v ->
                    if (first[k] == null) first[k] = v
                    last[k] = v
                }
            }
            num(iCloudOdo)?.let { v ->
                if (odoFirst == null) odoFirst = v
                odoLast = v
            }
        }
        // usa uma fonte só, para não misturar leituras diferentes
        val names = listOf("Android Auto", "nuvem Geely", "manual")
        val src = (0..2).firstOrNull { first[it] != null && last[it] != null && first[it] != last[it] }
            ?: (0..2).firstOrNull { first[it] != null }
        val odo = odoFirst?.let { a -> odoLast?.let { b -> b - a } }
        return TripSummary(
            name = file.nameWithoutExtension,
            durationS = duration,
            distanceKm = dist,
            gainM = gain,
            lossM = loss,
            maxSpeedKmh = maxSpeed,
            startPct = src?.let { first[it] },
            endPct = src?.let { last[it] },
            minAlt = minAlt,
            maxAlt = maxAlt,
            batterySource = src?.let { names[it] },
            odometerKm = odo,
        )
    }
}
