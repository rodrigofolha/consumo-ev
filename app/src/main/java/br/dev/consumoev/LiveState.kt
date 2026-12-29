package br.dev.consumoev

/**
 * Estado ao vivo compartilhado entre o serviço de gravação (GPS),
 * a tela do celular e a tela do Android Auto.
 */
data class Snapshot(
    // Gravação
    val recording: Boolean = false,
    val tripName: String? = null,
    val tripStartMs: Long = 0L,
    val samples: Int = 0,
    val message: String? = null,

    // GPS do celular
    val gpsSpeedKmh: Float? = null,
    val altitudeM: Double? = null,
    val gpsAccuracyM: Float? = null,
    val distanceKm: Double = 0.0,
    val elevGainM: Double = 0.0,
    val elevLossM: Double = 0.0,

    // Bateria
    val startBatteryPct: Float? = null,
    val manualBatteryPct: Float? = null,

    // Dados do carro (Android Auto)
    val carConnected: Boolean = false,
    val carApiLevel: Int? = null,
    val carModel: String? = null,
    val carBatteryPct: Float? = null,
    val carBatteryStatus: String = "—",
    val carRangeKm: Float? = null,
    val carSpeedKmh: Float? = null,
    val carSpeedStatus: String = "—",
    val carOdometerKm: Float? = null,
    val carOdometerStatus: String = "—",
    val carMessage: String? = null,

    // Nuvem Geely (app remoto)
    val cloudSocPct: Float? = null,
    val cloudRangeKm: Float? = null,
    val cloudOdometerKm: Double? = null,
    val cloudUpdateMs: Long? = null,
    val cloudLat: Double? = null,
    val cloudLon: Double? = null,
    val cloudAltitudeM: Double? = null,
    val cloudReadMs: Long? = null,
    val cloudStatus: String = "—",

    // Monitor automático
    val monitorStatus: String = "desligado",
    val monitorLastTrip: String? = null,
) {
    /** Melhor leitura de bateria: a do carro (Android Auto), senão a da nuvem, senão a digitada. */
    val bestBatteryPct: Float?
        get() = carBatteryPct ?: cloudSocPct ?: manualBatteryPct
}

object LiveState {
    @Volatile
    var snapshot: Snapshot = Snapshot()
        private set

    @Synchronized
    fun update(transform: (Snapshot) -> Snapshot) {
        snapshot = transform(snapshot)
    }
}
