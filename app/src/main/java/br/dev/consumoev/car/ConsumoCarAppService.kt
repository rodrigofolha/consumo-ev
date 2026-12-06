package br.dev.consumoev.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** Ponto de entrada do Android Auto. */
class ConsumoCarAppService : CarAppService() {

    // Uso pessoal (instalado fora da Play Store): aceita qualquer host do Android Auto.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = ConsumoSession()
}

class ConsumoSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        val collector = CarDataCollector(carContext)
        collector.start()
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                collector.disconnect()
            }
        })
        return MainCarScreen(carContext, collector)
    }
}
