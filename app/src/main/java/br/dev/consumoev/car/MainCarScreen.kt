package br.dev.consumoev.car

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import br.dev.consumoev.Consumption
import br.dev.consumoev.LiveState
import br.dev.consumoev.Prefs
import br.dev.consumoev.TripRecorderService
import br.dev.consumoev.fmt
import br.dev.consumoev.formatDuration

/** Tela única no Android Auto: bateria, viagem, movimento e diagnóstico. */
class MainCarScreen(
    carContext: CarContext,
    private val collector: CarDataCollector,
) : Screen(carContext) {

    private val handler = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() {
            invalidate()
            handler.postDelayed(this, 3000L)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                handler.postDelayed(refresher, 3000L)
            }

            override fun onStop(owner: LifecycleOwner) {
                handler.removeCallbacks(refresher)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val s = LiveState.snapshot
        val cap = Prefs.capacity(carContext)
        val start = s.startBatteryPct?.toDouble()
        val now = s.bestBatteryPct?.toDouble()
        val kwh = Consumption.kwhUsed(start, now, cap)
        val per100 = Consumption.kwhPer100km(kwh, s.distanceKm)
        val elapsed = if (s.recording) System.currentTimeMillis() - s.tripStartMs else 0L

        val pane = Pane.Builder()
            .addRow(
                Row.Builder()
                    .setTitle("Bateria")
                    .addText("Carro ${s.carBatteryPct.fmt(0, "%")} (${s.carBatteryStatus}) · Manual ${s.manualBatteryPct.fmt(0, "%")}")
                    .addText("Autonomia ${s.carRangeKm.fmt(0, " km")} · Início ${start.fmt(0, "%")}")
                    .build()
            )
            .addRow(
                Row.Builder()
                    .setTitle("Viagem")
                    .addText(
                        if (s.recording) "Gravando · ${s.distanceKm.fmt(1, " km")} · ${formatDuration(elapsed)}"
                        else "Parado"
                    )
                    .addText("Gasto ${kwh.fmt(1, " kWh")} · ${per100.fmt(1, " kWh/100 km")}")
                    .build()
            )
            .addRow(
                Row.Builder()
                    .setTitle("Movimento")
                    .addText("GPS ${s.gpsSpeedKmh.fmt(0, " km/h")} · Carro ${s.carSpeedKmh.fmt(0, " km/h")}")
                    .addText("Altitude ${s.altitudeM.fmt(0, " m")} · +${s.elevGainM.fmt(0)} / -${s.elevLossM.fmt(0)} m")
                    .build()
            )
            .addRow(
                Row.Builder()
                    .setTitle("Diagnóstico")
                    .addText("API ${s.carApiLevel ?: "—"} · ${s.carModel ?: "modelo não lido"}")
                    .addText(s.carMessage ?: "Velocidade: ${s.carSpeedStatus} · Odômetro: ${s.carOdometerStatus}")
                    .build()
            )

        if (!collector.hasPermissions()) {
            pane.addAction(
                Action.Builder()
                    .setTitle("Permitir dados")
                    .setOnClickListener { collector.requestPermissions { invalidate() } }
                    .build()
            )
        }
        pane.addAction(
            Action.Builder()
                .setTitle(if (s.recording) "Parar" else "Iniciar")
                .setOnClickListener { toggle() }
                .build()
        )

        return PaneTemplate.Builder(pane.build())
            .setTitle("Consumo EV")
            .setHeaderAction(Action.APP_ICON)
            .build()
    }

    private fun toggle() {
        try {
            if (LiveState.snapshot.recording) {
                TripRecorderService.stop(carContext)
            } else {
                val hasLocation = ContextCompat.checkSelfPermission(
                    carContext, Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasLocation) {
                    CarToast.makeText(carContext, "Abra o app no celular e permita a localização", CarToast.LENGTH_LONG).show()
                    return
                }
                TripRecorderService.start(carContext)
            }
        } catch (e: Exception) {
            CarToast.makeText(carContext, "Não deu para iniciar pelo carro; use o celular", CarToast.LENGTH_LONG).show()
        }
        handler.postDelayed({ invalidate() }, 600L)
    }
}
