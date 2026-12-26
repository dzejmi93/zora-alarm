package rs.zora.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
    private var player: ExoPlayer? = null
    private val sleepRun = Runnable { stopAll() }
    private var tries = 0
    private var alts: List<String> = emptyList()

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
            .setContentText("Daybreak radio")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Ugasi", stop)
            .build()
    }

    private fun start(s: Station, sleepAt: Long) {
        tries = 0; alts = emptyList()
        startUrl(s, sleepAt, s.url)
    }

    private fun startUrl(s: Station, sleepAt: Long, url: String) {
        release()
        _state.value = RadioState(station = s, buffering = true, sleepAt = sleepAt)
        if (url.isBlank()) {
            _state.value = RadioState(station = s, error = "Nema adrese strima za ovu stanicu")
            stopAll(keepState = true); return
        }
        val p = Players.build(this, C.USAGE_MEDIA, true)
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) _state.value = _state.value.copy(playing = true, buffering = false, error = null)
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_BUFFERING && !_state.value.playing) _state.value = _state.value.copy(buffering = true)
                if (state == Player.STATE_ENDED) stopAll()
            }
            override fun onPlayerError(error: PlaybackException) {
                retry(s, sleepAt, error.errorCodeName)
            }
        })
        p.setMediaItem(MediaItem.fromUri(url))
        p.playWhenReady = true
        p.prepare()
        player = p
    }

    /** Ako strim padne: ponovo isti, pa rezervne adrese iste stanice; tek posle 6 pokušaja prijavi grešku. */
    private fun retry(s: Station, sleepAt: Long, code: String) {
        tries++
        if (tries > 6) {
            _state.value = RadioState(station = s, error = "Stanica trenutno ne radi ($code)")
            stopAll(keepState = true); return
        }
        _state.value = RadioState(station = s, buffering = true, sleepAt = sleepAt)
        if (tries == 1) {
            Thread {
                val r = try { kotlinx.coroutines.runBlocking { Net.stations(s.name) } } catch (e: Exception) { null }
                alts = r?.filter { it.name.contains(s.name, true) || s.name.contains(it.name, true) }
                    ?.map { it.url }?.filter { it != s.url }?.distinct()?.take(4) ?: emptyList()
            }.start()
        }
        h.postDelayed({
            val all = listOf(s.url) + alts
            startUrl(s, sleepAt, all[tries % all.size])
        }, 2000L)
    }

    private fun release() {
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
