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
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import br.dev.consumoev.LiveState
import br.dev.consumoev.MainActivity
import br.dev.consumoev.Prefs
import br.dev.consumoev.R
import br.dev.consumoev.UiBridge
import br.dev.consumoev.fmt
import br.dev.consumoev.geely.GeelyClient
import br.dev.consumoev.geely.GeelyException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Monitor automático: consulta a nuvem Geely sozinho e registra cada trajeto do carro.
 * O intervalo entre as leituras vem de [ReadPace].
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
        private const val NOTIF_TRIP = 44
        private const val NOTIF_PROBLEM = 45

        @Volatile
        private var running = false

        fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("monitor", Context.MODE_PRIVATE)
        fun isEnabled(ctx: Context) = prefs(ctx).getBoolean("enabled", false)

        fun start(ctx: Context) {
            prefs(ctx).edit().putBoolean("enabled", true).apply()
            // Já rodando: pede só uma leitura, sem publicar a notificação outra vez.
            if (running) ctx.startService(Intent(ctx, TripMonitorService::class.java).setAction(ACTION_TICK))
            else ContextCompat.startForegroundService(ctx, Intent(ctx, TripMonitorService::class.java).setAction(ACTION_START))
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
    private var firstRefusalMs = 0L
    private var inForeground = false
    private var shownText = ""

    @Volatile
    private var lastTickMs = 0L

    @Volatile
    private var dueMs = 0L

    @Volatile
    private var inAndroidAuto = false
    private var carLink: LiveData<Int>? = null
    private val carLinkObserver = Observer<Int> { type ->
        val now = type == CarConnection.CONNECTION_TYPE_PROJECTION
        val arrived = now && !inAndroidAuto
        inAndroidAuto = now
        if (arrived && isEnabled(this)) tick()
    }

    /** O celular começou a se mover: talvez o carro também. O sensor dispara uma vez e se desliga. */
    private val motion = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            setAlarm(ReadPace.onMotion(System.currentTimeMillis(), lastTickMs, dueMs))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        val pm = getSystemService(PowerManager::class.java)
        tickLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "consumoev:leitura").apply { setReferenceCounted(false) }
        driveLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "consumoev:trajeto").apply { setReferenceCounted(false) }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Registro automático", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_TRIPS, "Viagens registradas", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_CHARGES, "Valor das recargas", NotificationManager.IMPORTANCE_DEFAULT))
        runCatching { carLink = CarConnection(this).type.also { it.observeForever(carLinkObserver) } }
            .onFailure { UiBridge.log("Android Auto: ${it.message}") }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !isEnabled(this)) {
            shutdown()
            return START_NOT_STICKY
        }
        if (!inForeground || intent?.action == ACTION_START) try {
            shownText = statusLine()
            ServiceCompat.startForeground(this, NOTIF_ID, notification(shownText), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            inForeground = true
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
        running = false
        carLink?.removeObserver(carLinkObserver)
        watchMotion(false)
        handler.removeCallbacks(tickRunnable)
        releaseLocks()
        io.shutdownNow()
        super.onDestroy()
    }

    private fun shutdown() {
        cancelAlarm()
        watchMotion(false)
        handler.removeCallbacks(tickRunnable)
        releaseLocks()
        inForeground = false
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
        lastTickMs = System.currentTimeMillis()
        tickLock?.acquire(90_000L)
        io.execute {
            try {
                doTick()
            } catch (e: Exception) {
                UiBridge.log("Registro automático: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                if (isEnabled(this)) scheduleNext()
                updateNotification()
                tickLock?.let { if (it.isHeld) it.release() }
                busy.set(false)
            }
        }
    }

    /** Uma leitura + detecção. */
    private fun doTick() {
        val client = GeelyClient.get(this)
        val st0 = loadState()
        if (!client.store.ready) return
        val now = System.currentTimeMillis()
        val c = try {
            client.status()
        } catch (e: Exception) {
            errors++
            val msg = e.message ?: e.javaClass.simpleName
            LiveState.cloudFailed(msg)
            UiBridge.log("Leitura falhou ($errors): $msg")
            // Falta de internet é normal na estrada. Só avisa quando a própria Geely recusa, e uma vez.
            if (e is GeelyException) {
                if (firstRefusalMs == 0L) firstRefusalMs = now
                if (now - firstRefusalMs >= 30 * 60_000L && !prefs(this).getBoolean("problemTold", false)) {
                    prefs(this).edit().putBoolean("problemTold", true).apply()
                    notifyUser(CHANNEL_TRIPS, NOTIF_PROBLEM, "O registro de viagens parou", "A Geely não está respondendo. Abra o app e confira a conta.")
                }
            }
            return
        }
        errors = 0
        firstRefusalMs = 0L
        if (prefs(this).getBoolean("problemTold", false)) {
            prefs(this).edit().remove("problemTold").apply()
            getSystemService(NotificationManager::class.java).cancel(NOTIF_PROBLEM)
        }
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
                            notifyUser(CHANNEL_TRIPS, NOTIF_TRIP, "Viagem de ${sum.km.fmt(1, " km")} registrada",
                                "Bateria de ${sum.socStart.fmt(0)} para ${sum.socEnd.fmt(0, "%")}$use")
                        }
                    }
                }
            }
        }
        saveState(st)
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
        notifyUser(CHANNEL_CHARGES, (System.currentTimeMillis() % 100000).toInt() + 100, "Quanto custou esta recarga?",
            "De ${done.start.soc.fmt(0)} para ${done.end.soc.fmt(0, "%")}, cerca de ${kwh.fmt(1, " kWh")}. Toque para informar o valor.", id)
    }

    // ---------- agendamento ----------

    private fun scheduleNext() {
        val st = loadState()
        val last = st.lastSample ?: st.lastParked
        val silence = (System.currentTimeMillis() - (last?.updateMs ?: st.lastChangeMs)).coerceAtLeast(0L)
        val next = ReadPace.next(
            driving = st.driving, silenceMs = silence, charging = prefs(this).getString("chargeStart", null) != null,
            inCar = inAndroidAuto || LiveState.snapshot.recording,
        )
        if (next.awake) {
            driveLock?.acquire(next.delayMs + 60_000L)
            cancelAlarm()
            handler.postDelayed(tickRunnable, next.delayMs)
        } else {
            driveLock?.let { if (it.isHeld) it.release() }
            setAlarm(System.currentTimeMillis() + next.delayMs)
        }
        watchMotion(!next.awake && next.delayMs > ReadPace.MOTION_MS)
    }

    private fun setAlarm(at: Long) {
        dueMs = at
        val am = getSystemService(AlarmManager::class.java)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent())
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent())
    }

    /** Sensor de movimento do próprio aparelho: não usa GPS nem permissão e quase não gasta. */
    private fun watchMotion(on: Boolean) {
        runCatching {
            val sm = getSystemService(SensorManager::class.java)
            val sensor = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) ?: return
            sm.cancelTriggerSensor(motion, sensor)
            if (on) sm.requestTriggerSensor(motion, sensor)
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
            // Sem número: ele mudaria a notificação a cada leitura.
            p.getBoolean("driving", false) -> return "Em viagem"
            LiveState.snapshot.cloudErrors >= 3 -> return "Sem conseguir ler o carro. Tentando de novo."
            p.getString("chargeStart", null) != null -> return "Carregando"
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
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .build()
    }

    /** Só mexe na notificação quando o texto muda, e não traz de volta a que a pessoa dispensou. */
    private fun updateNotification() {
        val text = statusLine()
        if (text == shownText) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.activeNotifications.none { it.id == NOTIF_ID }) return
        shownText = text
        nm.notify(NOTIF_ID, notification(text))
    }

    private fun notifyUser(channel: String, id: Int, title: String, text: String, chargeId: String? = null) {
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
            .setSilent(id == NOTIF_TRIP) // viagem anotada não precisa de som
            .setContentIntent(open)
            .build()
        getSystemService(NotificationManager::class.java).notify(id, n)
    }
}
