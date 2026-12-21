package rs.zora.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.core.app.ServiceCompat
import java.util.Calendar

/** Radi samo dok alarm zvoni: pušta radio ili ugrađeni zvuk, vibrira i posle 10 min se sam gasi. */
class AlarmService : Service() {
    companion object {
        const val ACTION_STOP = "rs.zora.alarm.STOP"
        const val ACTION_SNOOZE = "rs.zora.alarm.SNOOZE"
        private const val CH = "zora_ring"
        private const val NOTIF_ID = 7
        var onStopped: (() -> Unit)? = null
    }

    private val h = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var exo: ExoPlayer? = null
    private var vibrator: Vibrator? = null
    private var wake: PowerManager.WakeLock? = null
    private var alarmId = 0
    private var vol = 1f
    private var step = 0f
    private var stepMs = 1000L
    private var savedAlarmVol = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopAll(); return START_NOT_STICKY }
            ACTION_SNOOZE -> { Scheduler.snooze(this, alarmId); stopAll(); return START_NOT_STICKY }
        }
        releaseMedia()
        alarmId = intent?.getIntExtra(Scheduler.EXTRA_ID, 0) ?: 0
        val a = if (alarmId == Scheduler.TIMER_ID) null else Store.get(this, alarmId)
        val label = if (alarmId == Scheduler.TIMER_ID) "Tajmer je završen" else a?.label?.ifBlank { "Alarm" } ?: "Alarm"
        val canSnooze = alarmId != Scheduler.TIMER_ID && a?.snooze != false

        createChannel()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification(label, canSnooze), type)

        stopService(Intent(this, RadioService::class.java))
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zora:ring").apply { acquire(11 * 60_000L) }

        play(a)
        if (a?.vibrate != false) vibrate()
        h.postDelayed({ stopAll() }, 10 * 60_000L)
        return START_NOT_STICKY
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CH, "Alarm koji zvoni", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ch)
    }

    private fun svcPi(action: String, req: Int): PendingIntent = PendingIntent.getService(
        this, req, Intent(this, AlarmService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun notification(label: String, canSnooze: Boolean): Notification {
        val full = PendingIntent.getActivity(
            this, 0,
            Intent(this, RingActivity::class.java)
                .putExtra(Scheduler.EXTRA_ID, alarmId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val c = Calendar.getInstance()
        val b = NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setContentTitle(String.format("%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)))
            .setContentText(label)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
        if (canSnooze) b.addAction(0, "Odloži ${Scheduler.SNOOZE_MIN} min", svcPi(ACTION_SNOOZE, 2))
        b.addAction(0, "Isključi", svcPi(ACTION_STOP, 1))
        return b.build()
    }

    private fun online(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun play(a: Alarm?) {
        maxAlarmVolume()
        when (a?.rampMode ?: 1) {
            0 -> { vol = 1f; step = 0f }
            2 -> { vol = 0.1f; step = 0.05f; stepMs = 3000L }
            else -> { vol = 0.25f; step = 0.1f; stepMs = 1000L }
        }
        val url = a?.stationUrl
        if (url != null && online()) {
            startStream(url)
            h.postDelayed(fallbackCheck, 20_000L)
        } else {
            startFallback()
        }
        if (step > 0f) h.postDelayed(ramp, stepMs)
    }

    private val fallbackCheck = Runnable { if (exo?.isPlaying != true && player?.isPlaying != true) startFallback() }

    private fun startStream(url: String) {
        releasePlayer()
        val p = Players.build(this, C.USAGE_ALARM, false)
        p.volume = vol
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { h.post { startFallback() } }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) h.post { startFallback() } }
        })
        p.setMediaItem(MediaItem.fromUri(url))
        p.playWhenReady = true
        p.prepare()
        exo = p
    }

    private val ramp = object : Runnable {
        override fun run() {
            vol = (vol + step).coerceAtMost(1f)
            try { player?.setVolume(vol, vol) } catch (e: Exception) { }
            exo?.volume = vol
            if (vol < 1f) h.postDelayed(this, stepMs)
        }
    }

    private fun startFallback() {
        h.removeCallbacks(fallbackCheck)
        val u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return
        startPlayer(u, false)
    }

    private fun startPlayer(uri: Uri, stream: Boolean) {
        releasePlayer()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(if (stream) AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(this, uri)
            mp.isLooping = !stream
            mp.setVolume(vol, vol)
            mp.setOnPreparedListener { it.start() }
            mp.setOnErrorListener { _, _, _ -> if (stream) h.post { startFallback() }; true }
            if (stream) mp.setOnCompletionListener { h.post { startFallback() } }
            mp.prepareAsync()
            player = mp
        } catch (e: Exception) {
            if (stream) startFallback()
        }
    }

    private fun vibrate() {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator = v
        v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 800), 0))
    }

    private fun releasePlayer() {
        exo?.release()
        exo = null
        try { player?.stop() } catch (e: Exception) { }
        player?.release()
        player = null
    }

    /** Dok alarm zvoni, jačina alarma na telefonu ide na maksimum; posle se vraća kako je bila. */
    private fun maxAlarmVolume() {
        try {
            val am = getSystemService(AudioManager::class.java)
            if (savedAlarmVol < 0) savedAlarmVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        } catch (e: Exception) { }
    }

    private fun restoreAlarmVolume() {
        if (savedAlarmVol < 0) return
        try { getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, savedAlarmVol, 0) } catch (e: Exception) { }
        savedAlarmVol = -1
    }

    private fun releaseMedia() {
        h.removeCallbacksAndMessages(null)
        restoreAlarmVolume()
        releasePlayer()
        vibrator?.cancel()
        vibrator = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
    }

    private fun stopAll() {
        releaseMedia()
        onStopped?.invoke()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseMedia()
        super.onDestroy()
    }
}
