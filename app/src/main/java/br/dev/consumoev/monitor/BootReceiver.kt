package br.dev.consumoev.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Religa o monitor depois que o celular reinicia ou o app é atualizado. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (TripMonitorService.isEnabled(context)) {
            try {
                TripMonitorService.start(context)
            } catch (e: Exception) {
                // Sem permissão para iniciar agora: religa quando o app for aberto.
            }
        }
    }
}
