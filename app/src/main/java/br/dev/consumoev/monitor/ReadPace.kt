package br.dev.consumoev.monitor

/**
 * De quanto em quanto tempo consultar a nuvem, para não gastar bateria à toa.
 *
 * Andando, o carro envia dados a cada 2 min: a leitura é marcada para logo depois do próximo envio.
 * Parado, ele fica em silêncio, e as leituras vão ficando raras. Quem adianta a próxima é o próprio
 * celular, quando sente movimento ou conecta no Android Auto.
 */
object ReadPace {
    private const val MIN = 60_000L
    const val UPLOAD_MS = 2 * MIN
    private const val SLACK_MS = 10_000L
    const val PARKED_SOON_MS = 10 * MIN
    const val PARKED_MS = 30 * MIN
    /** Celular em movimento e carro parado (a pessoa a pé, por exemplo): no máximo uma leitura a cada 15 min. */
    const val MOTION_MS = 15 * MIN
    /** O carro só manda o primeiro dado uns 2 min depois de sair: ler no instante do movimento seria cedo demais. */
    private const val MOTION_DELAY_MS = 3 * MIN

    /** Hora da próxima leitura quando o celular sente movimento, sem passar da que já estava marcada. */
    fun onMotion(now: Long, lastRead: Long, due: Long): Long =
        maxOf(now + MOTION_DELAY_MS, lastRead + MOTION_MS).coerceAtMost(maxOf(due, now))

    /** [awake] = manter o processador acordado até a próxima leitura. */
    data class Next(val delayMs: Long, val awake: Boolean)

    /**
     * [silenceMs] = há quanto tempo o carro não envia nada; [charging] = recarga em andamento;
     * [inCar] = celular no Android Auto ou gravando o percurso.
     */
    fun next(driving: Boolean, silenceMs: Long, charging: Boolean, inCar: Boolean): Next = when {
        driving && silenceMs < 6 * MIN -> {
            val untilUpload = UPLOAD_MS + SLACK_MS - silenceMs
            Next(if (untilUpload in 20_000L..(UPLOAD_MS + SLACK_MS)) untilUpload else MIN, true)
        }
        driving && silenceMs < 20 * MIN -> Next(3 * MIN, true)
        inCar -> Next(UPLOAD_MS, true)
        // Ligado e em silêncio há muito tempo: estrada sem sinal. Espera sem segurar o processador.
        driving && silenceMs < 60 * MIN -> Next(5 * MIN, false)
        driving || (charging && silenceMs < 180 * MIN) || silenceMs < 60 * MIN -> Next(PARKED_SOON_MS, false)
        else -> Next(PARKED_MS, false)
    }
}
