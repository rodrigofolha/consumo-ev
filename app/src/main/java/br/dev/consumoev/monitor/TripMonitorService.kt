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
import br.dev.consumoev.UiBridge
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
        private const val CHANNEL_CHARGES = "recargas"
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
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Registro automático", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_TRIPS, "Viagens registradas", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_CHARGES, "Valor das recargas", NotificationManager.IMPORTANCE_DEFAULT))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !isEnabled(this)) {
            shutdown()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notification(statusLine()), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {
            UiBridge.log("O registro automático não pôde iniciar: ${e.message}")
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
                UiBridge.log("Registro automático: ${e.message ?: e.javaClass.simpleName}")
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
        if (!client.store.ready) return st0.driving
        val now = System.currentTimeMillis()
        val c = try {
            client.status()
        } catch (e: Exception) {
            errors++
            val msg = e.message ?: e.javaClass.simpleName
            LiveState.cloudFailed(msg)
            UiBridge.log("Leitura falhou ($errors): $msg")
            if (errors == 6) notifyUser(CHANNEL_TRIPS, "O registro de viagens parou", "Não consigo ler o carro. Abra o app e confira a conta Geely.")
            return st0.driving
        }
        errors = 0
        val s = Sample(now, c.updateTimeMs, c.socPct, c.rangeKm, c.odometerKm, c.lat, c.lon, c.altitudeM,
            c.engineOn, c.speedKmh, c.trip1Km, c.trip2Km, c.avgConsumption, c.tripConsumption, c.charging, c.plugged)
        LiveState.cloudOk(c, now)
        checkCharge(s)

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
                            val use = sum.kwhPer100?.let { ", ${it.fmt(1, " kWh/100 km")}" } ?: ""
                            notifyUser(CHANNEL_TRIPS, "Viagem de ${sum.km.fmt(1, " km")} registrada",
                                "Bateria de ${sum.socStart.fmt(0)} para ${sum.socEnd.fmt(0, "%")}$use")
                        }
                    }
                }
            }
        }
        saveState(st)
        return st.driving
    }

    /** Recarga: bateria subindo com o carro parado. No fim, registra e pergunta o valor. */
    private fun checkCharge(s: Sample) {
        val p = prefs(this)
        val before = ChargeState(
            prev = SampleJson.read(p.getString("chargePrev", null)),
            start = SampleJson.read(p.getString("chargeStart", null)),
            top = SampleJson.read(p.getString("chargeTop", null)),
            lastRiseMs = p.getLong("chargeRiseMs", 0L),
        )
        val (after, done) = ChargeDetector.step(before, s)
        p.edit()
            .putString("chargePrev", SampleJson.write(after.prev))
            .putString("chargeStart", SampleJson.write(after.start))
            .putString("chargeTop", SampleJson.write(after.top))
            .putLong("chargeRiseMs", after.lastRiseMs)
            .apply()
        if (done == null) return
        val id = Charges.save(this, Charges.fromDetection(done))
        val kwh = ((done.end.soc ?: 0.0) - (done.start.soc ?: 0.0)) / 100.0 * Prefs.capacity(this)
        notifyUser(CHANNEL_CHARGES, "Quanto custou esta recarga?",
            "De ${done.start.soc.fmt(0)} para ${done.end.soc.fmt(0, "%")}, cerca de ${kwh.fmt(1, " kWh")}. Toque para informar o valor.", id)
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
        val soc = LiveState.snapshot.cloudSocPct
        val p = prefs(this)
        val what = when {
            !GeelyClient.get(this).store.ready -> return "Conecte a conta Geely para registrar as viagens"
            LiveState.snapshot.cloudErrors >= 3 -> return "Sem conseguir ler o carro. Tentando de novo."
            p.getBoolean("driving", false) -> "Em viagem"
            p.getString("chargeStart", null) != null -> "Carregando"
            else -> "Carro parado"
        }
        return if (soc == null) what else "$what, bateria em ${soc.fmt(0, "%")}"
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Registro automático")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(statusLine()))
    }

    private fun notifyUser(channel: String, title: String, text: String, chargeId: String? = null) {
        val id = (System.currentTimeMillis() % 100000).toInt() + 100
        val target = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (chargeId != null) target.putExtra(MainActivity.EXTRA_CHARGE, chargeId)
        val open = PendingIntent.getActivity(this, if (chargeId != null) id else 0, target,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        getSystemService(NotificationManager::class.java).notify(id, n)
    }
}
