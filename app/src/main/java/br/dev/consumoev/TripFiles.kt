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

    /** Gravações com o GPS do celular, da mais nova para a mais velha. */
    fun list(ctx: Context): List<File> = files(ctx) { it.startsWith("viagem_") && it.endsWith(".csv") }.reversed()

    /** Viagens do registro automático. */
    fun auto(ctx: Context): List<File> = files(ctx) { it.startsWith("trajeto_") && it.endsWith(".csv") }

    /** Tudo que faz sentido enviar: viagens, gravações, resumo e recargas. */
    fun exportable(ctx: Context): List<File> =
        files(ctx) { (it.endsWith(".csv") && it != "recargas.csv") || it == "recargas.json" }.sortedByDescending { it.lastModified() }

    fun byName(ctx: Context, name: String): File? {
        if (!name.matches(Regex("[A-Za-z0-9_.-]+")) || name.startsWith(".")) return null
        return File(dir(ctx), name).takeIf { it.isFile }
    }

    /** Muda quando algum arquivo muda; a gravação em andamento fica de fora (muda a cada 2 s). */
    fun fingerprint(ctx: Context, recording: String?): String {
        var h = 7L
        for (f in files(ctx) { it != "$recording.csv" }) {
            h = h * 31 + f.name.hashCode()
            h = h * 31 + f.length()
            h = h * 31 + f.lastModified()
        }
        return h.toString()
    }

    private fun files(ctx: Context, keep: (String) -> Boolean): List<File> =
        dir(ctx).listFiles(FileFilter { it.isFile && keep(it.name) })?.sortedBy { it.name } ?: emptyList()
}
