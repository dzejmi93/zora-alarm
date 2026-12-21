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
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class RadioState(
    val station: Station? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val sleepAt: Long = 0L,
    val error: String? = null,
)

/** Radi samo dok slušaš radio. Tajmer za spavanje ga sam gasi. */
class RadioService : Service() {
    companion object {
        const val ACTION_PLAY = "rs.zora.alarm.RADIO_PLAY"
        const val ACTION_STOP = "rs.zora.alarm.RADIO_STOP"
        private const val CH = "zora_radio"
        private const val NOTIF_ID = 8
        private val _state = MutableStateFlow(RadioState())
        val state: StateFlow<RadioState> = _state

        fun play(ctx: Context, s: Station, sleepMin: Int = 0) {
            Store.setLastStation(ctx, s)
            val i = Intent(ctx, RadioService::class.java).setAction(ACTION_PLAY)
                .putExtra("n", s.name).putExtra("u", s.url).putExtra("t", s.tags).putExtra("sleep", sleepMin)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun stop(ctx: Context) {
            if (_state.value.playing || _state.value.buffering) {
                ctx.startService(Intent(ctx, RadioService::class.java).setAction(ACTION_STOP))
            }
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private val sleepRun = Runnable { stopAll() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_PLAY) { stopAll(); return START_NOT_STICKY }
        val s = Station(intent.getStringExtra("n") ?: "Radio", intent.getStringExtra("u") ?: "", intent.getStringExtra("t") ?: "")
        val sleepMin = intent.getIntExtra("sleep", 0)

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Radio", NotificationManager.IMPORTANCE_LOW))
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification(s.name), type)

        h.removeCallbacks(sleepRun)
        val sleepAt = if (sleepMin > 0) System.currentTimeMillis() + sleepMin * 60_000L else 0L
        if (sleepMin > 0) h.postDelayed(sleepRun, sleepMin * 60_000L)

        val cur = _state.value
        if (cur.station?.url == s.url && (cur.playing || cur.buffering)) {
            _state.value = cur.copy(sleepAt = sleepAt)
            return START_NOT_STICKY
        }
        start(s, sleepAt)
        return START_NOT_STICKY
    }

    private fun notification(name: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 3, Intent(this, RadioService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setContentTitle(name)
            .setContentText("Zora radio")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Ugasi", stop)
            .build()
    }

    private fun start(s: Station, sleepAt: Long) {
        release()
        _state.value = RadioState(station = s, buffering = true, sleepAt = sleepAt)
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setDataSource(s.url)
            mp.setOnPreparedListener {
                it.start()
                _state.value = _state.value.copy(playing = true, buffering = false)
            }
            mp.setOnErrorListener { _, _, _ ->
                h.post {
                    _state.value = RadioState(station = s, error = "Stanica trenutno ne radi")
                    stopAll(keepState = true)
                }
                true
            }
            mp.prepareAsync()
            player = mp
        } catch (e: Exception) {
            _state.value = RadioState(station = s, error = "Stanica trenutno ne radi")
            stopAll(keepState = true)
        }
    }

    private fun release() {
        try { player?.stop() } catch (e: Exception) { }
        player?.release()
        player = null
    }

    private fun stopAll(keepState: Boolean = false) {
        h.removeCallbacksAndMessages(null)
        release()
        if (!keepState) _state.value = RadioState(station = _state.value.station)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        release()
        val s = _state.value
        if (s.playing || s.buffering) _state.value = RadioState(station = s.station)
        super.onDestroy()
    }
}
