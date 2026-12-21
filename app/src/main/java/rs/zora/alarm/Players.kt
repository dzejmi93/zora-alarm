package rs.zora.alarm

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/** ExoPlayer za internet radio: prati preusmeravanja http↔https, podržava MP3, AAC i HLS strimove. */
object Players {
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    fun build(ctx: Context, usage: Int, handleFocus: Boolean): ExoPlayer {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("Mozilla/5.0 (Linux; Android) Daybreak/1.2")
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(20_000)
        val ds = DefaultDataSource.Factory(ctx, http)
        return ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(ds))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(usage).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                handleFocus,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }
}
