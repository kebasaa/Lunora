package io.github.kebasaa.lunora.sleepaid

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.Notifications
import io.github.kebasaa.lunora.R
import io.github.kebasaa.lunora.core.sound.Synth
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Sleep-aid sounds: generated noises (in code) plus the user's own files (08 §7). */
object SleepAid {
    /** Key of the sound that is playing, or null. */
    val now = MutableStateFlow<String?>(null)
    /** The last chosen sound could not be played. */
    val failed = MutableStateFlow(false)
    val playing: Boolean get() = now.value != null
    @Volatile var stopAtMs: Long? = null
        internal set

    data class Sound(val key: String, val titleRes: Int?, val title: String? = null)

    val BUILTIN = listOf(
        Sound("gen:RAIN", R.string.aid_rain), Sound("gen:OCEAN", R.string.aid_ocean), Sound("gen:FAN", R.string.aid_fan),
        Sound("gen:WHITE", R.string.aid_white), Sound("gen:PINK", R.string.aid_pink), Sound("gen:BROWN", R.string.aid_brown),
    )

    fun userDir(c: Context) = File(c.filesDir, "sleepaid")

    fun all(c: Context): List<Sound> = BUILTIN + (userDir(c).listFiles()?.sortedBy { it.name }?.map { Sound("file:${it.absolutePath}", null, it.nameWithoutExtension) } ?: emptyList())

    /** [timerMinutes]: > 0 minutes, 0 = intelligent, -1 = all night. */
    fun start(c: Context, key: String, timerMinutes: Int) {
        ContextCompat.startForegroundService(c, Intent(c, SleepAidService::class.java).setAction("play").putExtra("key", key).putExtra("timer", timerMinutes))
    }

    fun stop(c: Context) {
        if (!playing) return
        runCatching { c.startService(Intent(c, SleepAidService::class.java).setAction("stop")) }
    }

    /**
     * Intelligent stop (08 §7.4, Lunora): asleep when fewer than [limit] movements in the last 10 min;
     * never in the first 10 min, always after 60 min.
     */
    fun intelligentShouldStop(elapsedMs: Long, movesLast10Min: Int, limit: Double = 14.0): Boolean = when {
        elapsedMs < 10 * 60_000 -> false
        elapsedMs >= 60 * 60_000 -> true
        else -> movesLast10Min < limit
    }
}

class SleepAidService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var gain = 0f
    private var startedAt = 0L
    private var timer = 30

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = NotificationCompat.Builder(this, Notifications.CH_SLEEP_AID)
            .setSmallIcon(R.drawable.ic_stat_moon).setContentTitle(getString(R.string.sleep_aid))
            .setContentText(getString(R.string.sleep_aid_playing)).setOngoing(true).setSilent(true)
            .setContentIntent(Notifications.openApp(this, "sleepaid"))
            .addAction(0, getString(R.string.action_stop), android.app.PendingIntent.getService(this, 30,
                Intent(this, SleepAidService::class.java).setAction("stop"), android.app.PendingIntent.FLAG_IMMUTABLE))
            .build()
        ServiceCompat.startForeground(this, Notifications.ID_SLEEP_AID, n,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        when (intent?.action) {
            "play" -> play(intent.getStringExtra("key") ?: return START_NOT_STICKY, intent.getIntExtra("timer", 30))
            else -> fadeOutAndStop()
        }
        return START_NOT_STICKY
    }

    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private fun play(key: String, timerMinutes: Int) {
        release()
        SleepAid.failed.value = false
        moveHistory.clear()
        timer = timerMinutes
        val am = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS) fadeOutAndStop() }.build()
        am.requestAudioFocus(focus!!)
        if (key.startsWith("file:")) {
            player = runCatching {
                val p = MediaPlayer()
                runCatching { p.apply { setAudioAttributes(attrs); setDataSource(key.removePrefix("file:")); isLooping = true; setVolume(0f, 0f); prepare(); start() } }
                    .onFailure { p.release() }.getOrThrow()
            }.getOrNull()
            if (player == null) {
                // The file is gone or not playable: say so instead of pretending to play.
                release()
                SleepAid.failed.value = true
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
        } else {
            val kind = runCatching { Synth.Noise.valueOf(key.removePrefix("gen:")) }.getOrDefault(Synth.Noise.PINK)
            val pcm = Synth.noise(kind)
            track = AudioTrack.Builder().setAudioAttributes(attrs)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(Synth.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 4).build().apply {
                    write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING); setLoopPoints(0, pcm.size, -1); setVolume(0f); play()
                }
        }
        SleepAid.now.value = key
        startedAt = System.currentTimeMillis()
        SleepAid.stopAtMs = if (timerMinutes > 0) startedAt + timerMinutes * 60_000L else null
        fadeIn()
        main.postDelayed(::tick, 60_000)
    }

    private fun setGain(g: Float) {
        gain = g
        val v = g * g
        track?.setVolume(v); player?.setVolume(v, v)
    }

    private fun fadeIn() {
        val start = System.currentTimeMillis()
        fun step() {
            val k = ((System.currentTimeMillis() - start) / 150f).coerceAtMost(1f)
            setGain(k)
            if (k < 1f) main.postDelayed(::step, 15)
        }
        step()
    }

    private fun tick() {
        if (!SleepAid.playing) return
        val now = System.currentTimeMillis()
        val stop = when {
            timer > 0 -> now >= startedAt + timer * 60_000L
            timer == 0 -> {
                val live = (application as LunoraApp).tracking.live.value?.takeIf { !it.alarmOnly }
                // Without tracking nobody knows when sleep begins: stop after half an hour.
                if (live == null) now - startedAt >= 30 * 60_000L
                else SleepAid.intelligentShouldStop(now - startedAt, recentMoves(live.movements))
            }
            else -> false
        }
        if (stop) fadeOutAndStop() else main.postDelayed(::tick, 60_000)
    }

    private val moveHistory = ArrayDeque<Pair<Long, Int>>()
    private fun recentMoves(total: Int): Int {
        val now = System.currentTimeMillis()
        moveHistory.addLast(now to total)
        while (moveHistory.size > 1 && now - moveHistory.first().first > 10 * 60_000) moveHistory.removeFirst()
        return total - moveHistory.first().second + if (moveHistory.size == 1) 100 else 0
    }

    private fun fadeOutAndStop() {
        val from = gain
        val start = System.currentTimeMillis()
        fun step() {
            val k = 1f - (System.currentTimeMillis() - start) / 1000f
            if (k <= 0f || (track == null && player == null)) { release(); stopSelf(); return }
            setGain(from * k)
            main.postDelayed(::step, 20)
        }
        step()
    }

    private fun release() {
        main.removeCallbacksAndMessages(null)
        track?.let { runCatching { it.stop() }; it.release() }; track = null
        player?.let { runCatching { it.stop() }; it.release() }; player = null
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }; focus = null
        SleepAid.now.value = null
        SleepAid.stopAtMs = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) { if ((application as LunoraApp).tracking.live.value == null) { release(); stopSelf() } }

    override fun onDestroy() { release(); ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); super.onDestroy() }
}
