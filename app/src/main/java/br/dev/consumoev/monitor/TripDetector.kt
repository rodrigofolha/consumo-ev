package br.dev.consumoev.monitor

import kotlin.math.max

/** Uma leitura da nuvem Geely. [readMs] = quando o app leu; [updateMs] = quando o carro enviou. */
data class Sample(
    val readMs: Long,
    val updateMs: Long?,
    val soc: Double?,
    val rangeKm: Double?,
    val odoKm: Double?,
    val lat: Double?,
    val lon: Double?,
    val alt: Double?,
    val engineOn: Boolean? = null,
    val speedKmh: Double? = null,
    val trip1Km: Double? = null,
    val trip2Km: Double? = null,
    val avgConsumption: Double? = null,
    val tripConsumption: Double? = null,
    /** O carro diz que está carregando / com o cabo ligado (null = não informou). */
    val charging: Boolean? = null,
    val plugged: Boolean? = null,
)

/** Estado do detector (persistido entre leituras). */
data class DetectorState(
    val driving: Boolean = false,
    val lastParked: Sample? = null,
    val tripStart: Sample? = null,
    val lastSample: Sample? = null,
    /** Quando (hora do app) chegou o último dado novo do carro. */
    val lastChangeMs: Long = 0L,
    /** Quando (hora do carro) o odômetro mudou pela última vez. */
    val lastOdoChangeMs: Long = 0L,
)

sealed class TripEvent {
    /** Começou um trajeto: [start] é a última leitura com o carro parado. */
    data class Started(val start: Sample) : TripEvent()
    data class Moved(val sample: Sample) : TripEvent()
    data class Ended(val start: Sample, val end: Sample) : TripEvent()
}

/**
 * Detecta trajetos só com as leituras da nuvem.
 *
 * Começo: o odômetro passa da última leitura parada.
 *
 * Fim, conforme o que o carro disse no último envio:
 *  - desligado e sem mandar nada há [STOP_MS] → chegou;
 *  - desligado, mandando dados (ex.: carregando) e odômetro parado há [PARKED_MS] → chegou;
 *  - ligado e em silêncio → provavelmente estrada sem sinal: espera até [NO_SIGNAL_MAX_MS];
 *  - sem essa informação → fecha depois de [UNKNOWN_MS] de silêncio.
 *
 * Buracos de sinal não afetam o total: o resumo compara a saída (parado) com a chegada.
 */
object TripDetector {
    const val STOP_MS = 15 * 60_000L
    const val PARKED_MS = 20 * 60_000L
    const val NO_SIGNAL_MAX_MS = 4 * 3_600_000L
    const val UNKNOWN_MS = 30 * 60_000L
    const val MAX_TRIP_MS = 24 * 3_600_000L
    private const val MIN_KM = 0.05

    fun step(st: DetectorState, s: Sample): Pair<DetectorState, List<TripEvent>> {
        val odo = s.odoKm ?: return st to emptyList()
        val events = ArrayList<TripEvent>()
        val prev = st.lastSample ?: st.lastParked
        val changed = prev == null || prev.updateMs != s.updateMs || prev.odoKm != s.odoKm
        var state = if (changed) st.copy(lastChangeMs = s.readMs) else st
        val carTime = s.updateMs ?: s.readMs

        if (!state.driving) {
            val lp = state.lastParked
            val lpOdo = lp?.odoKm
            if (lp != null && lpOdo != null && odo > lpOdo + MIN_KM) {
                events.add(TripEvent.Started(lp))
                events.add(TripEvent.Moved(s))
                state = state.copy(driving = true, tripStart = lp, lastSample = s, lastOdoChangeMs = carTime)
            } else {
                return state.copy(lastParked = s, lastSample = null) to events
            }
        } else {
            val last = state.lastSample
            if (last == null || last.updateMs != s.updateMs || last.odoKm != s.odoKm) {
                events.add(TripEvent.Moved(s))
                if (last?.odoKm == null || odo > (last.odoKm ?: 0.0) + 0.01) state = state.copy(lastOdoChangeMs = carTime)
                state = state.copy(lastSample = s)
            }
        }

        val silence = s.readMs - (s.updateMs ?: state.lastChangeMs)
        val odoStill = carTime - state.lastOdoChangeMs
        val start = state.tripStart
        val tooLong = start != null && s.readMs - start.readMs > MAX_TRIP_MS
        val arrived = when (s.engineOn) {
            false -> silence >= STOP_MS || odoStill >= PARKED_MS
            true -> silence >= NO_SIGNAL_MAX_MS
            null -> silence >= UNKNOWN_MS
        }
        if (arrived || tooLong) {
            events.add(TripEvent.Ended(start ?: s, s))
            state = DetectorState(driving = false, lastParked = s, lastChangeMs = state.lastChangeMs)
        }
        return state to events
    }
}

/** Resumo de um trajeto. */
data class AutoTripSummary(
    val startMs: Long,
    val endMs: Long,
    val km: Double,
    val socStart: Double?,
    val socEnd: Double?,
    val kwh: Double?,
    val kwhPer100: Double?,
    val avgKmh: Double?,
    val gainM: Double,
    val lossM: Double,
    val altMin: Double?,
    val altMax: Double?,
    val rangeStart: Double?,
    val rangeEnd: Double?,
    /** Consumo médio do computador de bordo no fim do trajeto (kWh/100 km), se o carro informar. */
    val onboardKwhPer100: Double? = null,
    /** Maior intervalo sem dados do carro durante o trajeto (min): mostra os trechos sem sinal. */
    val maxGapMin: Double? = null,
)

object TripMath {
    /** Quanto a bateria subiu (em pontos de %) com o carro parado durante a viagem. */
    fun rechargedPct(samples: List<Sample>): Double {
        var total = 0.0
        var i = 1 // a subida entre o carro parado e a primeira leitura já entra no % de saída
        while (i < samples.size) {
            var j = i
            val odo = samples[i].odoKm
            while (j + 1 < samples.size && odo != null && (samples[j + 1].odoKm ?: odo) - odo <= 0.3) j++
            val a = samples[i].soc
            val b = samples.subList(i, j + 1).mapNotNull { it.soc }.maxOrNull()
            if (a != null && b != null && b - a >= 2.0) total += b - a
            i = j + 1
        }
        return total
    }

    /**
     * [start] = última leitura parada antes de sair; [moving] = leituras durante o trajeto
     * (inclui a chegada e, às vezes, leituras já parado depois dela).
     */
    fun summarize(start: Sample, moving: List<Sample>, capacityKwh: Double): AutoTripSummary {
        val last = moving.lastOrNull() ?: start
        // Chegada = primeira leitura com o odômetro final (antes de uma eventual recarga).
        val finalOdo = last.odoKm
        val end = if (finalOdo == null) last
        else moving.firstOrNull { it.odoKm != null && it.odoKm >= finalOdo - 0.01 } ?: last
        val first = moving.firstOrNull() ?: end
        // Se o carro carregou entre a última leitura parada e a saída, a primeira leitura andando é maior.
        val socStart = listOfNotNull(start.soc, first.soc).maxOrNull()
        val socEnd = end.soc
        val km = ((end.odoKm ?: 0.0) - (start.odoKm ?: 0.0)).coerceAtLeast(0.0)
        // Recarga rápida no meio da viagem: devolve ao gasto o que entrou pelo cabo.
        val recharged = rechargedPct(listOf(start) + moving.takeWhile { it !== end } + end)
        val kwh = if (socStart != null && socEnd != null) (socStart - socEnd + recharged) / 100.0 * capacityKwh else null
        val per100 = if (kwh != null && km >= 1.0) kwh / km * 100.0 else null

        val t0 = first.updateMs ?: first.readMs
        val t1 = end.updateMs ?: end.readMs
        val kmWindow = (end.odoKm ?: 0.0) - (first.odoKm ?: 0.0)
        val hours = (t1 - t0) / 3_600_000.0
        val avg = if (hours > 0.03 && kmWindow > 0.5) kmWindow / hours else null

        var gain = 0.0
        var loss = 0.0
        var ref: Double? = null
        val upToEnd = moving.takeWhile { it !== end } + end
        val alts = (listOf(start) + upToEnd).mapNotNull { it.alt }
        for (a in alts) {
            val r = ref
            if (r == null) {
                ref = a
            } else if (a - r >= 3.0) {
                gain += a - r
                ref = a
            } else if (r - a >= 3.0) {
                loss += r - a
                ref = a
            }
        }
        val times = upToEnd.mapNotNull { it.updateMs }.distinct().sorted()
        val maxGap = times.zipWithNext { a, b -> (b - a) / 60000.0 }.maxOrNull()

        // Saída estimada: a primeira leitura andando pode chegar alguns minutos depois da partida;
        // descontamos o trecho já rodado nela (na velocidade média, ou 25 km/h).
        val kmBeforeFirst = ((first.odoKm ?: 0.0) - (start.odoKm ?: 0.0)).coerceAtLeast(0.0)
        val estStart = t0 - (kmBeforeFirst / (avg ?: 25.0) * 3_600_000.0).toLong()
        return AutoTripSummary(
            startMs = max(start.readMs, estStart).coerceAtMost(t0),
            endMs = t1,
            km = km,
            socStart = socStart,
            socEnd = socEnd,
            kwh = kwh,
            kwhPer100 = per100,
            avgKmh = avg,
            gainM = gain,
            lossM = loss,
            altMin = alts.minOrNull(),
            altMax = alts.maxOrNull(),
            rangeStart = start.rangeKm,
            rangeEnd = end.rangeKm,
            onboardKwhPer100 = end.tripConsumption ?: end.avgConsumption,
            maxGapMin = maxGap,
        )
    }
}
