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
)

/** Estado do detector (persistido entre leituras). */
data class DetectorState(
    val driving: Boolean = false,
    val lastParked: Sample? = null,
    val tripStart: Sample? = null,
    val lastSample: Sample? = null,
    val lastChangeMs: Long = 0L,
)

sealed class TripEvent {
    /** Começou um trajeto: [start] é a última leitura com o carro parado. */
    data class Started(val start: Sample) : TripEvent()
    data class Moved(val sample: Sample) : TripEvent()
    data class Ended(val start: Sample, val end: Sample) : TripEvent()
}

/**
 * Detecta trajetos só com as leituras da nuvem:
 *  - começa quando o odômetro passa da última leitura parada;
 *  - termina quando o carro para de mandar dados (desligado) por [STOP_MS].
 * Enquanto anda, o EX2 manda dados a cada ~2 min.
 */
object TripDetector {
    const val STOP_MS = 15 * 60_000L
    const val MAX_TRIP_MS = 12 * 3_600_000L
    private const val MIN_KM = 0.05

    fun step(st: DetectorState, s: Sample): Pair<DetectorState, List<TripEvent>> {
        val odo = s.odoKm ?: return st to emptyList()
        val events = ArrayList<TripEvent>()
        val prev = st.lastSample ?: st.lastParked
        val changed = prev == null || prev.updateMs != s.updateMs || prev.odoKm != s.odoKm
        var state = if (changed) st.copy(lastChangeMs = s.readMs) else st

        if (!state.driving) {
            val lp = state.lastParked
            val lpOdo = lp?.odoKm
            if (lp != null && lpOdo != null && odo > lpOdo + MIN_KM) {
                events.add(TripEvent.Started(lp))
                events.add(TripEvent.Moved(s))
                state = state.copy(driving = true, tripStart = lp, lastSample = s)
            } else {
                return state.copy(lastParked = s, lastSample = null) to events
            }
        } else {
            val last = state.lastSample
            if (last == null || last.updateMs != s.updateMs || last.odoKm != s.odoKm) {
                events.add(TripEvent.Moved(s))
                state = state.copy(lastSample = s)
            }
        }

        // O carro parou de mandar dados? Então o trajeto acabou.
        val lastSignal = s.updateMs ?: state.lastChangeMs
        val start = state.tripStart
        val tooLong = start != null && s.readMs - start.readMs > MAX_TRIP_MS
        if (s.readMs - lastSignal > STOP_MS || tooLong) {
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
)

object TripMath {
    /**
     * [start] = última leitura parada antes de sair; [moving] = leituras durante o trajeto
     * (a última é a chegada).
     */
    fun summarize(start: Sample, moving: List<Sample>, capacityKwh: Double): AutoTripSummary {
        val end = moving.lastOrNull() ?: start
        val first = moving.firstOrNull() ?: end
        // Se o carro carregou entre a última leitura parada e a saída, a primeira leitura andando é maior.
        val socStart = listOfNotNull(start.soc, first.soc).maxOrNull()
        val socEnd = end.soc
        val km = ((end.odoKm ?: 0.0) - (start.odoKm ?: 0.0)).coerceAtLeast(0.0)
        val kwh = if (socStart != null && socEnd != null) (socStart - socEnd) / 100.0 * capacityKwh else null
        val per100 = if (kwh != null && km >= 1.0) kwh / km * 100.0 else null

        val t0 = first.updateMs ?: first.readMs
        val t1 = end.updateMs ?: end.readMs
        val kmWindow = (end.odoKm ?: 0.0) - (first.odoKm ?: 0.0)
        val hours = (t1 - t0) / 3_600_000.0
        val avg = if (hours > 0.03 && kmWindow > 0.5) kmWindow / hours else null

        var gain = 0.0
        var loss = 0.0
        var ref: Double? = null
        val alts = (listOf(start) + moving).mapNotNull { it.alt }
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
        )
    }
}
