package dev.stride.hud

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.PowerManager
import android.util.Log
import java.nio.ByteBuffer

/**
 * Fork (ernie/stride), EV8: the speaker hiss (owner 2027-01-01, "When the
 * screen is off the speakers make a hissing noise.").
 *
 * Seen on the console with the screen off: no track open, the output in
 * standby (AudioFlinger powers it down after 3 s of silence), the device the
 * speaker. The treadmill's amplifier stays powered and hisses when its input
 * goes dead. So while the display is off during a workout, one track plays
 * digital silence and the output never goes to standby.
 *
 * [SpeakerRule] decides, and is pure (SpeakerRuleTest). [SpeakerKeepAlive]
 * holds the track and the screen state. MainActivity asks the rule on every
 * snapshot and on every screen broadcast.
 */
object SpeakerRule {
    /** Run only with the setting on, the display off and a workout (running or paused). */
    fun shouldRun(enabled: Boolean, screenOff: Boolean, session: Int): Boolean =
        enabled && screenOff && HudState.isWorkout(session)

    /** Why it must not run; logged only when a running track is stopped. */
    fun stopReason(enabled: Boolean, screenOff: Boolean, session: Int): String = when {
        !enabled -> "setting off"
        !screenOff -> "screen on"
        !HudState.isWorkout(session) -> "workout ended"
        else -> "asked"
    }
}

class SpeakerKeepAlive(private val context: Context) {

    /** The display is off, from ACTION_SCREEN_OFF / ACTION_SCREEN_ON. */
    @Volatile var screenOff = false
        private set

    private var track: AudioTrack? = null
    /** A track could not be made; do not try again at 5 Hz until the rule says stop. */
    private var gaveUp = false
    private var receiver: BroadcastReceiver? = null

    /** Follow the display; [onChange] runs on the main thread after each change. */
    fun register(onChange: () -> Unit) {
        if (receiver != null) return
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        screenOff = pm?.isInteractive == false
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> screenOff = true
                    Intent.ACTION_SCREEN_ON -> screenOff = false
                    else -> return
                }
                onChange()
            }
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(r, f)
        receiver = r
    }

    fun unregister() {
        receiver?.let { try { context.unregisterReceiver(it) } catch (_: IllegalArgumentException) {} }
        receiver = null
    }

    /** Idempotent either way: a second start or stop does nothing. */
    @Synchronized fun update(run: Boolean, reason: String) {
        if (run) start() else stop(reason)
    }

    @Synchronized fun start() {
        if (track != null || gaveUp) return
        val t = build()
        if (t == null) {
            gaveUp = true
            Log.w(TAG, "speaker keep-alive: no track could be made")
            return
        }
        try {
            t.play()
        } catch (e: IllegalStateException) {
            t.release()
            gaveUp = true
            Log.w(TAG, "speaker keep-alive: play failed: ${e.message}")
            return
        }
        track = t
        Log.i(TAG, "speaker keep-alive started (${t.sampleRate} Hz, ${encodingName(t.audioFormat)}, stereo)")
    }

    @Synchronized fun stop(reason: String) {
        gaveUp = false
        val t = track ?: return
        track = null
        try { t.stop() } catch (_: IllegalStateException) {}
        t.release()
        Log.i(TAG, "speaker keep-alive stopped ($reason)")
    }

    /**
     * A static track of zeros looping for ever: nothing to feed, no thread.
     * The output's native rate (48000 Hz on the console), 32-bit PCM where the
     * platform has it (API 31+, the console's mixer format), else float, else
     * 16-bit. Stereo, the mixer's own layout. USAGE_MEDIA; no audio focus is
     * asked for and no volume is touched.
     */
    private fun build(): AudioTrack? {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val rate = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
            ?.takeIf { it > 0 } ?: 48000
        val encodings = mutableListOf<Int>()
        if (Build.VERSION.SDK_INT >= 31) encodings.add(AudioFormat.ENCODING_PCM_32BIT)
        encodings.add(AudioFormat.ENCODING_PCM_FLOAT)
        encodings.add(AudioFormat.ENCODING_PCM_16BIT)
        for (enc in encodings) {
            val t = tryBuild(rate, enc)
            if (t != null) return t
        }
        return null
    }

    private fun tryBuild(rate: Int, encoding: Int): AudioTrack? {
        val bytesPerSample = if (encoding == AudioFormat.ENCODING_PCM_16BIT) 2 else 4
        val frames = rate / 10                      // 100 ms, looped
        val bytes = frames * 2 * bytesPerSample     // stereo
        var t: AudioTrack? = null
        return try {
            t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(encoding)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(bytes)
                .build()
            // A direct buffer starts zeroed: this is the silence.
            val zeros = ByteBuffer.allocateDirect(bytes)
            if (t.write(zeros, bytes, AudioTrack.WRITE_BLOCKING) != bytes ||
                t.setLoopPoints(0, frames, -1) != AudioTrack.SUCCESS ||
                t.state != AudioTrack.STATE_INITIALIZED) {
                t.release()
                null
            } else t
        } catch (e: Exception) {
            t?.release()
            null
        }
    }

    private fun encodingName(enc: Int): String = when (enc) {
        AudioFormat.ENCODING_PCM_32BIT -> "PCM 32-bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
        AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
        else -> "encoding $enc"
    }

    private companion object {
        const val TAG = FitProConnection.TAG
    }
}
