package br.dev.consumoev

import android.content.Context
import java.util.Locale

private val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

/** Formata para exibição (vírgula decimal); "—" quando não há valor. */
fun Number?.fmt(decimals: Int, suffix: String = ""): String =
    if (this == null) "—" else String.format(PT_BR, "%.${decimals}f", this.toDouble()) + suffix

/** Formata para CSV (ponto decimal); vazio quando não há valor. */
fun Number?.csv(decimals: Int): String =
    if (this == null) "" else String.format(Locale.US, "%.${decimals}f", this.toDouble())

fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
}

object Consumption {
    /** kWh gastos a partir da variação de % da bateria. */
    fun kwhUsed(startPct: Double?, endPct: Double?, capacityKwh: Double): Double? =
        if (startPct == null || endPct == null) null else (startPct - endPct) / 100.0 * capacityKwh

    fun kwhPer100km(kwh: Double?, km: Double): Double? =
        if (kwh == null || km < 1.0) null else kwh / km * 100.0
}

object Prefs {
    private const val NAME = "config"
    private const val KEY_CAPACITY = "capacidade_kwh"

    /** Capacidade útil da bateria. Confirme na ficha técnica da sua versão. */
    const val DEFAULT_CAPACITY_KWH = 39.4f

    fun capacity(ctx: Context): Double =
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .getFloat(KEY_CAPACITY, DEFAULT_CAPACITY_KWH).toDouble()

    fun setCapacity(ctx: Context, kwh: Float) {
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_CAPACITY, kwh).apply()
    }
}
