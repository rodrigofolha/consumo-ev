package br.dev.consumoev.monitor

/** Uma recarga em andamento ou terminada, vista pelas leituras da nuvem. */
data class ChargeState(
    val prev: Sample? = null,
    val start: Sample? = null,
    val top: Sample? = null,
    /** Quando (hora do app) a bateria subiu pela última vez. */
    val lastRiseMs: Long = 0L,
) {
    val open: Boolean get() = start != null
}

data class ChargeResult(val start: Sample, val end: Sample)

/**
 * Detecta recargas: a bateria sobe com o odômetro parado.
 *
 * Exige +2% (ou +1% se o carro disser que está carregando), porque o % pode oscilar 1 ponto
 * com o carro parado e a regeneração sobe a bateria com o carro andando.
 * Termina quando o carro anda, quando o cabo é solto ou depois de [IDLE_MS] sem subir.
 */
object ChargeDetector {
    const val IDLE_MS = 45 * 60_000L
    private const val SAME_PLACE_KM = 0.3

    fun step(st: ChargeState, s: Sample): Pair<ChargeState, ChargeResult?> {
        val soc = s.soc ?: return st to null
        val prev = st.prev ?: return ChargeState(prev = s) to null
        val prevSoc = prev.soc ?: return st.copy(prev = s) to null
        val moved = moved(prev, s)

        if (!st.open) {
            val rise = soc - prevSoc
            val needed = if (s.charging == true) 1.0 else 2.0
            if (!moved && rise >= needed) {
                return ChargeState(prev = s, start = prev, top = s, lastRiseMs = s.readMs) to null
            }
            // Subidas de 1 em 1 ponto: mantém a referência mais baixa enquanto está parado.
            val keepLow = !moved && rise > 0
            return ChargeState(prev = if (keepLow) prev.copy(readMs = prev.readMs) else s) to null
        }

        val start = st.start!!
        val top = st.top ?: start
        if (moved) return ChargeState(prev = s) to ChargeResult(start, top)
        if (soc > (top.soc ?: 0.0)) {
            return st.copy(prev = s, top = s, lastRiseMs = s.readMs) to null
        }
        val unplugged = s.plugged == false && s.charging != true
        val idle = s.readMs - st.lastRiseMs >= IDLE_MS && s.charging != true
        if (unplugged || idle) return ChargeState(prev = s) to ChargeResult(start, top)
        return st.copy(prev = s) to null
    }

    private fun moved(a: Sample, b: Sample): Boolean {
        val x = a.odoKm ?: return false
        val y = b.odoKm ?: return false
        return y - x > SAME_PLACE_KM
    }
}
