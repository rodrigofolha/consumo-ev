package br.dev.consumoev.car

import android.content.pm.PackageManager
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.CarInfo
import androidx.car.app.hardware.info.EnergyLevel
import androidx.car.app.hardware.info.Mileage
import androidx.car.app.hardware.info.Model
import androidx.car.app.hardware.info.Speed
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.content.ContextCompat
import br.dev.consumoev.LiveState

/**
 * Lê do carro, via Android Auto, tudo que a multimídia aceitar enviar:
 * % de bateria, autonomia, velocidade e odômetro. Cada dado tem um "status"
 * que diz se o carro realmente informa aquilo — é o teste de viabilidade.
 */
class CarDataCollector(private val carContext: CarContext) {

    companion object {
        val CAR_PERMISSIONS = listOf(
            "com.google.android.gms.permission.CAR_FUEL",
            "com.google.android.gms.permission.CAR_SPEED",
            "com.google.android.gms.permission.CAR_MILEAGE",
        )
    }

    private val executor = ContextCompat.getMainExecutor(carContext)
    private var carInfo: CarInfo? = null
    private val notes = mutableListOf<String>()

    private val energyListener = OnCarDataAvailableListener<EnergyLevel> { e ->
        val pct = e.batteryPercent
        val range = e.rangeRemainingMeters
        LiveState.update {
            it.copy(
                carBatteryPct = pct.okValue(),
                carBatteryStatus = statusText(pct.status),
                carRangeKm = range.okValue()?.let { m -> m / 1000f },
            )
        }
    }

    private val speedListener = OnCarDataAvailableListener<Speed> { sp ->
        val raw = sp.rawSpeedMetersPerSecond
        LiveState.update {
            it.copy(
                carSpeedKmh = raw.okValue()?.let { v -> v * 3.6f },
                carSpeedStatus = statusText(raw.status),
            )
        }
    }

    private val mileageListener = OnCarDataAvailableListener<Mileage> { m ->
        val odo = m.odometerMeters
        LiveState.update {
            it.copy(
                carOdometerKm = odo.okValue()?.let { v -> v / 1000f },
                carOdometerStatus = statusText(odo.status),
            )
        }
    }

    fun hasPermissions(): Boolean = CAR_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(carContext, it) == PackageManager.PERMISSION_GRANTED
    }

    /** Pede as permissões (a confirmação aparece no celular). */
    fun requestPermissions(onDone: () -> Unit) {
        carContext.requestPermissions(CAR_PERMISSIONS) { _, _ ->
            stop()
            start()
            onDone()
        }
    }

    fun start() {
        notes.clear()
        val api = carContext.carAppApiLevel
        LiveState.update { it.copy(carConnected = true, carApiLevel = api) }

        if (api < CarAppApiLevels.LEVEL_3) {
            setMessage("O Android Auto deste carro não oferece dados do veículo (API $api; precisa 3+)")
            return
        }
        val info = try {
            carContext.getCarService(CarHardwareManager::class.java).carInfo
        } catch (e: Exception) {
            setMessage("Dados do carro indisponíveis: ${e.javaClass.simpleName}")
            return
        }
        carInfo = info

        tryOrNote("modelo") {
            info.fetchModel(executor) { m ->
                LiveState.update { it.copy(carModel = describeModel(m)) }
            }
        }
        tryOrNote("bateria") { info.addEnergyLevelListener(executor, energyListener) }
        tryOrNote("velocidade") { info.addSpeedListener(executor, speedListener) }
        tryOrNote("odômetro") { info.addMileageListener(executor, mileageListener) }

        setMessage(if (notes.isEmpty()) null else notes.joinToString("; "))
    }

    fun stop() {
        val info = carInfo ?: return
        try { info.removeEnergyLevelListener(energyListener) } catch (e: Exception) { /* ignora */ }
        try { info.removeSpeedListener(speedListener) } catch (e: Exception) { /* ignora */ }
        try { info.removeMileageListener(mileageListener) } catch (e: Exception) { /* ignora */ }
        carInfo = null
    }

    fun disconnect() {
        stop()
        LiveState.update { it.copy(carConnected = false) }
    }

    private fun tryOrNote(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: SecurityException) {
            notes.add("$what: sem permissão")
        } catch (e: Exception) {
            notes.add("$what: ${e.javaClass.simpleName}")
        }
    }

    private fun setMessage(msg: String?) {
        LiveState.update { it.copy(carMessage = msg) }
    }

    private fun describeModel(m: Model): String {
        val parts = listOfNotNull(
            m.manufacturer.okValue(),
            m.name.okValue(),
            m.year.okValue()?.toString(),
        )
        return if (parts.isEmpty()) "não informado" else parts.joinToString(" ")
    }
}

fun <T> CarValue<T>.okValue(): T? =
    if (status == CarValue.STATUS_SUCCESS) value else null

fun statusText(status: Int): String = when (status) {
    CarValue.STATUS_SUCCESS -> "ok"
    CarValue.STATUS_UNIMPLEMENTED -> "carro não informa"
    CarValue.STATUS_UNAVAILABLE -> "indisponível"
    else -> "desconhecido"
}
