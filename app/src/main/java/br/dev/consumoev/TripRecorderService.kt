package br.dev.consumoev

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import br.dev.consumoev.geely.GeelyClient
import br.dev.consumoev.monitor.TripMonitorService
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Serviço em primeiro plano que grava a viagem: uma linha no CSV a cada ~2 s
 * com GPS (posição, velocidade, altitude) + o que o carro informar + % manual.
 */
class TripRecorderService : Service() {

    companion object {
        private const val ACTION_START = "br.dev.consumoev.START"
        private const val ACTION_STOP = "br.dev.consumoev.STOP"
        private const val ACTION_MARK = "br.dev.consumoev.MARK"
        private const val CHANNEL_ID = "viagem"
        private const val NOTIF_ID = 42
        private const val GPS_INTERVAL_MS = 2000L
        private const val MAX_ACCURACY_M = 25f
        private const val MIN_STEP_M = 3f
        private const val ALT_SMOOTHING = 0.25
        private const val ALT_THRESHOLD_M = 3.0
        private const val MIN_MOVING_KMH = 5f
        private const val CLOUD_INTERVAL_S = 60L

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, TripRecorderService::class.java).setAction(ACTION_START)
            )
        }

        fun stop(ctx: Context) {
            if (!LiveState.snapshot.recording) return
            ctx.startService(Intent(ctx, TripRecorderService::class.java).setAction(ACTION_STOP))
        }

        /** Registra uma leitura manual do % (ex.: lida no painel do carro). */
        fun markBattery(ctx: Context, pct: Float) {
            LiveState.update {
                it.copy(
                    manualBatteryPct = pct,
                    startBatteryPct = it.startBatteryPct ?: if (it.recording) pct else null,
                )
            }
            if (LiveState.snapshot.recording) {
                ctx.startService(Intent(ctx, TripRecorderService::class.java).setAction(ACTION_MARK))
            }
        }
    }

    private lateinit var locationManager: LocationManager
    private var writer: BufferedWriter? = null
    private var lastCounted: Location? = null
    private var lastFix: Location? = null
    private var smoothAlt: Double? = null
    private var refAlt: Double? = null
    private var cloudExec: ScheduledExecutorService? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            onLocation(location)
        }

        override fun onProviderEnabled(provider: String) {}

        override fun onProviderDisabled(provider: String) {
            LiveState.update { it.copy(message = "GPS desligado") }
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_STOP -> {
                stopRecording()
                stopSelf()
            }
            ACTION_MARK -> writeRow("bateria_manual")
            else -> if (writer == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopRecording()
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        createChannel()
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: Exception) {
            LiveState.update { it.copy(message = "Não foi possível iniciar: ${e.message}") }
            stopSelf()
            return
        }
        if (writer != null) return // já está gravando

        val name = "viagem_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(TripFiles.dir(this), "$name.csv")
        try {
            val w = BufferedWriter(FileWriter(file))
            w.write(TripFiles.HEADER)
            w.newLine()
            w.flush()
            writer = w
        } catch (e: Exception) {
            LiveState.update { it.copy(message = "Erro ao criar arquivo: ${e.message}") }
            stopSelf()
            return
        }

        lastCounted = null
        lastFix = null
        smoothAlt = null
        refAlt = null
        val now = System.currentTimeMillis()
        LiveState.update {
            it.copy(
                recording = true,
                tripName = name,
                tripStartMs = now,
                samples = 0,
                distanceKm = 0.0,
                elevGainM = 0.0,
                elevLossM = 0.0,
                gpsSpeedKmh = null,
                // a leitura da nuvem de antes pode ser velha: espera a primeira desta viagem
                cloudSocPct = null,
                cloudRangeKm = null,
                cloudOdometerKm = null,
                cloudUpdateMs = null,
                startBatteryPct = it.carBatteryPct ?: it.manualBatteryPct,
                message = null,
            )
        }
        startCloudPolling()

        val hasPermission = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            try {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, GPS_INTERVAL_MS, 0f,
                    locationListener, Looper.getMainLooper()
                )
            } catch (e: Exception) {
                LiveState.update { it.copy(message = "GPS indisponível: ${e.message}") }
            }
        } else {
            LiveState.update { it.copy(message = "Sem permissão de localização") }
        }
        writeRow("inicio")
    }

    private fun stopRecording() {
        val w = writer
        if (w != null) {
            writeRow("fim")
            try {
                w.close()
            } catch (e: Exception) {
                // ignora
            }
            writer = null
            cloudExec?.shutdownNow()
            cloudExec = null
            try {
                locationManager.removeUpdates(locationListener)
            } catch (e: Exception) {
                // ignora
            }
            LiveState.update {
                it.copy(
                    recording = false,
                    manualBatteryPct = null, // evita reaproveitar leitura antiga na próxima viagem
                    startBatteryPct = null,
                    gpsSpeedKmh = null,
                )
            }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    /** Lê a nuvem Geely a cada minuto enquanto grava (se a conta estiver conectada). */
    private fun startCloudPolling() {
        val client = GeelyClient.get(this)
        if (!client.store.ready) {
            LiveState.update { it.copy(cloudStatus = "conta Geely não conectada") }
            return
        }
        // Com o percurso gravando, o registro automático também passa a ler no ritmo de viagem.
        if (TripMonitorService.isEnabled(this)) runCatching { TripMonitorService.start(this) }
        cloudExec?.shutdownNow()
        val exec = Executors.newSingleThreadScheduledExecutor()
        cloudExec = exec
        exec.scheduleWithFixedDelay({ pollCloud(client) }, 0L, CLOUD_INTERVAL_S, TimeUnit.SECONDS)
    }

    private fun pollCloud(client: GeelyClient) {
        val now = System.currentTimeMillis()
        val seen = LiveState.snapshot
        if (TripMonitorService.isEnabled(this) && seen.cloudErrors == 0 && seen.cloudSocPct != null && now - (seen.cloudReadMs ?: 0L) < 150_000L) {
            // O registro automático acabou de ler o carro: aproveita, em vez de perguntar outra vez.
            LiveState.update { it.copy(startBatteryPct = it.startBatteryPct ?: it.carBatteryPct ?: it.cloudSocPct) }
            return
        }
        try {
            val c = client.status()
            LiveState.update {
                val soc = c.socPct?.toFloat()
                it.copy(
                    cloudSocPct = soc,
                    cloudRangeKm = c.rangeKm?.toFloat(),
                    cloudOdometerKm = c.odometerKm,
                    cloudUpdateMs = c.updateTimeMs,
                    cloudLat = c.lat,
                    cloudLon = c.lon,
                    cloudAltitudeM = c.altitudeM,
                    cloudReadMs = now,
                    cloudStatus = "ok",
                    startBatteryPct = it.startBatteryPct ?: it.carBatteryPct ?: soc,
                )
            }
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            LiveState.update { it.copy(cloudReadMs = now, cloudStatus = "erro: $msg") }
        }
        mainHandler.post { writeRow("nuvem") }
    }

    private fun onLocation(loc: Location) {
        lastFix = loc
        val goodFix = loc.accuracy <= MAX_ACCURACY_M

        // Distância: só soma passos com boa precisão, para não acumular "tremedeira" parado.
        var addKm = 0.0
        val prev = lastCounted
        if (prev == null) {
            if (goodFix) lastCounted = loc
        } else if (goodFix) {
            val d = prev.distanceTo(loc)
            if (d >= MIN_STEP_M) {
                addKm = d / 1000.0
                lastCounted = loc
            }
        }

        // Altitude: suavização + limiar, porque a altitude do GPS é ruidosa.
        // Parado, o GPS "deriva" alguns metros: nesse caso só move a referência, sem somar.
        var gain = 0.0
        var loss = 0.0
        val speed: Float? = if (loc.hasSpeed()) loc.speed * 3.6f else null
        val moving = speed != null && speed >= MIN_MOVING_KMH
        val altitude: Double? = if (loc.hasAltitude()) loc.altitude else null
        if (altitude != null && goodFix) {
            val prevSmooth = smoothAlt
            val sm = if (prevSmooth == null) altitude else prevSmooth + ALT_SMOOTHING * (altitude - prevSmooth)
            smoothAlt = sm
            val ref = refAlt
            if (ref == null || !moving) {
                refAlt = sm
            } else if (sm - ref >= ALT_THRESHOLD_M) {
                gain = sm - ref
                refAlt = sm
            } else if (ref - sm >= ALT_THRESHOLD_M) {
                loss = ref - sm
                refAlt = sm
            }
        }

        LiveState.update { s ->
            s.copy(
                samples = s.samples + 1,
                gpsSpeedKmh = speed,
                altitudeM = altitude,
                gpsAccuracyM = loc.accuracy,
                distanceKm = s.distanceKm + addKm,
                elevGainM = s.elevGainM + gain,
                elevLossM = s.elevLossM + loss,
                startBatteryPct = s.startBatteryPct ?: s.bestBatteryPct,
            )
        }
        writeRow("")
    }

    private fun writeRow(event: String) {
        val w = writer ?: return
        val s = LiveState.snapshot
        val loc = lastFix
        val lat: Double? = loc?.latitude
        val lon: Double? = loc?.longitude
        val acc: Float? = loc?.accuracy
        val now = System.currentTimeMillis()
        val cols = listOf(
            isoFormat.format(Date(now)),
            ((now - s.tripStartMs) / 1000.0).csv(1),
            lat.csv(6),
            lon.csv(6),
            acc.csv(1),
            s.gpsSpeedKmh.csv(1),
            s.altitudeM.csv(1),
            smoothAlt.csv(1),
            s.distanceKm.csv(3),
            s.elevGainM.csv(1),
            s.elevLossM.csv(1),
            s.carBatteryPct.csv(1),
            s.carRangeKm.csv(1),
            s.carSpeedKmh.csv(1),
            s.carOdometerKm.csv(1),
            s.manualBatteryPct.csv(1),
            event,
            // diagnóstico do Android Auto
            if (s.carConnected) "1" else "0",
            s.carApiLevel?.toString() ?: "",
            clean(s.carBatteryStatus),
            clean(s.carMessage ?: ""),
            // nuvem Geely
            s.cloudSocPct.csv(1),
            s.cloudRangeKm.csv(0),
            s.cloudOdometerKm.csv(1),
            s.cloudUpdateMs?.let { isoFormat.format(Date(it)) } ?: "",
            s.cloudLat.csv(6),
            s.cloudLon.csv(6),
            s.cloudAltitudeM.csv(0),
            clean(s.cloudStatus),
        )
        try {
            w.write(cols.joinToString(","))
            w.newLine()
            w.flush()
        } catch (e: Exception) {
            LiveState.update { it.copy(message = "Erro ao gravar: ${e.message}") }
        }
    }

    /** Tira vírgulas e quebras de linha para não quebrar o CSV. */
    private fun clean(text: String): String =
        text.replace(',', ';').replace('\n', ' ').replace('\r', ' ')

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Gravação de viagem", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TripRecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Consumo EV")
            .setContentText("Gravando viagem (GPS + bateria)")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Parar", stop)
            .build()
    }
}
