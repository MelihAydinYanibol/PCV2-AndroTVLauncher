package tv.pcv2.launcher

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import tv.pcv2.launcher.core.Tones

/** Two short, quiet sounds, made when the app starts. Every user can turn them off. */
class Sounds(app: App) {
    /** Follows whoever is signed in or signing in. */
    var enabled = true
    private var click: AudioTrack? = null
    private var open: AudioTrack? = null

    init {
        app.io.execute {
            val c = load(Tones.click())
            val o = load(Tones.open())
            app.main.post { click = c; open = o }
        }
    }

    fun click() = play(click)
    fun open() = play(open)

    private fun play(t: AudioTrack?) {
        if (!enabled || t == null) return
        runCatching {
            if (t.playState != AudioTrack.PLAYSTATE_STOPPED) t.stop()
            t.reloadStaticData()
            t.play()
        }
    }

    /** Null if the TV has no usable sound output: then it stays silent. */
    private fun load(samples: ShortArray): AudioTrack? = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(Tones.RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build().also { it.write(samples, 0, samples.size) }
    }.getOrNull()
}
