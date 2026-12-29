package br.dev.consumoev.monitor

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import br.dev.consumoev.LiveState
import br.dev.consumoev.MainActivity
import br.dev.consumoev.Prefs
import br.dev.consumoev.R
import br.dev.consumoev.fmt
import br.dev.consumoev.geely.GeelyClient
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Monitor automático: consulta a nuvem Geely sozinho e registra cada trajeto do carro.
 * Parado: a cada [PARKED_MS]. Andando: a cada [DRIVING_MS], com o processador acordado.
 */
class TripMonitorService : Service() {

    companion object {
        private const val ACTION_START = "br.dev.consumoev.MONITOR_START"
        private const val ACTION_STOP = "br.dev.consumoev.MONITOR_STOP"
        private const val ACTION_TICK = "br.dev.consumoev.MONITOR_TICK"
        private const val CHANNEL = "monitor"
        private const val CHANNEL_TRIPS = "trajetos"
        private const val NOTIF_ID = 43
        private const val PARKED_MS = 10 * 60_000L
        private const val DRIVING_MS = 60_000L

        fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("monitor", Context.MODE_PRIVATE)
        fun isEnabled(ctx: Context) = prefs(ctx).getBoolean("enabled", false)

        fun start(ctx: Context) {
            prefs(ctx).edit().putBoolean("enabled", true).apply()
            ContextCompat.startForegroundService(ctx, Intent(ctx, TripMonitorService::class.java).setAction(ACTION_START))
        }

        fun stop(ctx: Context) {
            prefs(ctx).edit().putBoolean("enabled", false).apply()
            ctx.startService(Intent(ctx, TripMonitorService::class.java).setAction(ACTION_STOP))
        }
    }

    private val io = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)
    private val tickRunnable = Runnable { tick() }
    private var tickLock: PowerManager.WakeLock? = null
    private var driveLock: PowerManager.WakeLock? = null
    private var errors = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(PowerManager::class.java)
        tickLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "consumoev:leitura").apply { setReferenceCounted(false) }
        driveLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "consumoev:trajeto").apply { setReferenceCounted(false) }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Monitor automático", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_TRIPS, "Trajetos registrados", NotificationManager.IMPORTANCE_DEFAULT))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !isEnabled(this)) {
            shutdown()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notification(statusLine()), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {
            LiveState.update { it.copy(monitorStatus = "não pôde iniciar: ${e.message}") }
            stopSelf()
            return START_NOT_STICKY
        }
        // START, TICK do alarme ou reinício pelo sistema: faz uma leitura agora.
        tick()
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        releaseLocks()
        io.shutdownNow()
        super.onDestroy()
    }

    private fun shutdown() {
        cancelAlarm()
        handler.removeCallbacks(tickRunnable)
        releaseLocks()
        LiveState.update { it.copy(monitorStatus = "desligado") }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- leitura ----------

    private fun loadState(): DetectorState {
        val p = prefs(this)
        return DetectorState(
            driving = p.getBoolean("driving", false),
            lastParked = SampleJson.read(p.getString("lastParked", null)),
            tripStart = SampleJson.read(p.getString("tripStart", null)),
            lastSample = SampleJson.read(p.getString("lastSample", null)),
            lastChangeMs = p.getLong("lastChangeMs", 0L),
            lastOdoChangeMs = p.getLong("lastOdoChangeMs", 0L),
        )
    }

    private fun saveState(st: DetectorState) {
        prefs(this).edit()
            .putBoolean("driving", st.driving)
            .putString("lastParked", SampleJson.write(st.lastParked))
            .putString("tripStart", SampleJson.write(st.tripStart))
            .putString("lastSample", SampleJson.write(st.lastSample))
            .putLong("lastChangeMs", st.lastChangeMs)
            .putLong("lastOdoChangeMs", st.lastOdoChangeMs)
            .apply()
    }

    private fun tick() {
        handler.removeCallbacks(tickRunnable)
        if (!busy.compareAndSet(false, true)) return
        tickLock?.acquire(90_000L)
        io.execute {
            var driving = false
            try {
                driving = doTick()
            } catch (e: Exception) {
                LiveState.update { it.copy(monitorStatus = "erro: ${e.message ?: e.javaClass.simpleName}") }
            } finally {
                scheduleNext(driving)
                updateNotification()
                tickLock?.let { if (it.isHeld) it.release() }
                busy.set(false)
            }
        }
    }

    /** Uma leitura + detecção. Retorna true se está em trajeto. */
    private fun doTick(): Boolean {
        val client = GeelyClient.get(this)
        val st0 = loadState()
        if (!client.store.ready) {
            LiveState.update { it.copy(monitorStatus = "conta Geely não conectada") }
            return st0.driving
        }
        val now = System.currentTimeMillis()
        val c = try {
            client.status()
        } catch (e: Exception) {
            errors++
            val msg = e.message ?: e.javaClass.simpleName
            LiveState.update { it.copy(monitorStatus = "erro na leitura ($errors): $msg", cloudReadMs = now, cloudStatus = "erro: $msg") }
            if (errors == 6) notifyTrip("Consumo EV: não consigo ler a nuvem", "$msg. Abra o app e confira a conta Geely.")
            return st0.driving
        }
        errors = 0
        val s = Sample(now, c.updateTimeMs, c.socPct, c.rangeKm, c.odometerKm, c.lat, c.lon, c.altitudeM,
            c.engineOn, c.speedKmh, c.trip1Km, c.trip2Km, c.avgConsumption, c.tripConsumption)
        LiveState.update {
            it.copy(
                cloudSocPct = c.socPct?.toFloat(), cloudRangeKm = c.rangeKm?.toFloat(), cloudOdometerKm = c.odometerKm,
                cloudUpdateMs = c.updateTimeMs, cloudLat = c.lat, cloudLon = c.lon, cloudAltitudeM = c.altitudeM,
                cloudReadMs = now, cloudStatus = "ok",
            )
        }

        val (st, events) = TripDetector.step(st0, s)
        val p = prefs(this)
        for (e in events) {
            when (e) {
                is TripEvent.Started -> {
                    val file = AutoTrips.newTrip(this, e.start)
                    p.edit().putString("tripFile", file).apply()
                }
                is TripEvent.Moved -> p.getString("tripFile", null)?.let { AutoTrips.append(this, it, e.sample, "andando") }
                is TripEvent.Ended -> {
                    val file = p.getString("tripFile", null)
                    if (file != null) {
                        val sum = AutoTrips.finish(this, file, e.end, Prefs.capacity(this))
                        p.edit().remove("tripFile").apply()
                        if (sum != null) {
                            val text = "${sum.km.fmt(1, " km")} · ${sum.socStart.fmt(0, "%")} → ${sum.socEnd.fmt(0, "%")} · " +
                                "${sum.kwhPer100.fmt(1, " kWh/100 km")}"
                            LiveState.update { it.copy(monitorLastTrip = text) }
                            notifyTrip("Trajeto registrado", text)
                        }
                    }
                }
            }
        }
        saveState(st)
        val ageMin = c.updateTimeMs?.let { (now - it) / 60000 }
        LiveState.update {
            val car = when (c.engineOn) { true -> "carro ligado"; false -> "carro desligado"; null -> "carro" }
            it.copy(
                monitorStatus = if (st.driving) {
                    if ((ageMin ?: 0) >= 5) "em trajeto · sem sinal do carro há $ageMin min ($car)"
                    else "em trajeto · dado do carro de ${ageMin ?: "?"} min"
                } else "estacionado · próxima leitura em 10 min",
            )
        }
        return st.driving
    }

    // ---------- agendamento ----------

    private fun scheduleNext(driving: Boolean) {
        if (driving) {
            // Andando: processador acordado e leitura a cada minuto.
            driveLock?.acquire(3 * 3_600_000L)
            cancelAlarm()
            handler.postDelayed(tickRunnable, DRIVING_MS)
        } else {
            driveLock?.let { if (it.isHeld) it.release() }
            val am = getSystemService(AlarmManager::class.java)
            val at = System.currentTimeMillis() + PARKED_MS
            val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent())
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent())
        }
    }

    private fun alarmIntent(): PendingIntent = PendingIntent.getService(
        this, 7, Intent(this, TripMonitorService::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelAlarm() {
        getSystemService(AlarmManager::class.java).cancel(alarmIntent())
    }

    private fun releaseLocks() {
        tickLock?.let { if (it.isHeld) it.release() }
        driveLock?.let { if (it.isHeld) it.release() }
    }

    // ---------- notificações ----------

    private fun statusLine(): String {
        val s = LiveState.snapshot
        return "${s.monitorStatus} · bateria ${s.cloudSocPct.fmt(0, "%")}"
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Monitor de trajetos")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(statusLine()))
    }

    private fun notifyTrip(title: String, text: String) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL_TRIPS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis() % 100000).toInt() + 100, n)
    }
}
