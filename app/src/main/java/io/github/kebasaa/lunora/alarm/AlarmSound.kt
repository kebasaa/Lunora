package io.github.kebasaa.lunora.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.kebasaa.lunora.core.sound.Synth
import io.github.kebasaa.lunora.data.DirectBoot
import io.github.kebasaa.lunora.data.Settings
import java.io.File
import java.io.InputStream

/**
 * Alarm sounds (05 §5.1). One place resolves and plays them, for the ringing alarm and for the preview.
 *
 * Keys: [PHONE_DEFAULT], `phone:<uri>` (a sound of the phone), `tone:<name>` (a tone Lunora generates) and
 * `file:<path>` (the user's own file). Any other key, such as a tone of an earlier version, means [PHONE_DEFAULT].
 * Phone sounds are copied to device-protected storage, so they also ring after a reboot, before the phone is unlocked.
 */
object AlarmSound {
    const val PHONE_DEFAULT = "system:default"
    private const val PHONE = "phone:"
    private const val FILE = "file:"
    private const val TONE = "tone:"

    data class Item(val key: String, val title: String)

    /** Something that can be played; tried in order until one works. */
    sealed interface Source {
        data class LocalFile(val file: File) : Source
        data class Content(val uri: Uri) : Source
        data class Tone(val tone: Synth.Tone) : Source
    }

    /** Whether [key] can still be chosen; Lunora's earlier tones can't. */
    fun known(key: String) = key == PHONE_DEFAULT || toneOf(key) != null || key.startsWith(PHONE) || key.startsWith(FILE)

    fun tone(t: Synth.Tone) = TONE + t.key
    fun toneOf(key: String): Synth.Tone? = Synth.Tone.entries.firstOrNull { tone(it) == key }
    fun phone(uri: Uri) = "$PHONE$uri"

    private fun dir(c: Context) = File(c.createDeviceProtectedStorageContext().filesDir, "alarm")
    private fun defaultCopy(c: Context) = File(dir(c), "default")
    private fun chosenCopy(c: Context) = File(dir(c), "chosen")

    /** The phone's own default alarm; null when it is set to "none". */
    fun phoneDefaultUri(c: Context): Uri? =
        runCatching { RingtoneManager.getActualDefaultRingtoneUri(c, RingtoneManager.TYPE_ALARM) }.getOrNull()

    /** What to play for [key], best first. Always ends with a tone Lunora generates itself, which can't be missing. */
    fun sources(c: Context, key: String): List<Source> = buildList {
        val unlocked = DirectBoot.unlocked(c)
        when {
            key.startsWith(TONE) -> toneOf(key)?.let { add(Source.Tone(it)) }
            key.startsWith(FILE) -> File(key.removePrefix(FILE)).takeIf { it.canRead() }?.let { add(Source.LocalFile(it)) }
            key.startsWith(PHONE) -> {
                val uri = key.removePrefix(PHONE)
                if (unlocked) add(Source.Content(Uri.parse(uri)))
                // The copy is only used when it is a copy of this very sound.
                if (copiedFrom(c, "chosen") == uri) chosenCopy(c).takeIf { it.canRead() }?.let { add(Source.LocalFile(it)) }
            }
        }
        if (unlocked) phoneDefaultUri(c)?.let { add(Source.Content(it)) }
        defaultCopy(c).takeIf { it.canRead() }?.let { add(Source.LocalFile(it)) }
        add(Source.Tone(Synth.Tone.FIRST_LIGHT))
    }.distinct()

    private fun copies(c: Context) = DirectBoot.prefs(c, "alarm_copies")
    private fun copiedFrom(c: Context, name: String) = copies(c).getString(name, null)

    /** Refreshes the device-protected copies for [key]. Blocking; call off the main thread, with the phone unlocked. */
    @Synchronized
    fun prepare(c: Context, key: String) {
        if (!DirectBoot.unlocked(c)) return
        phoneDefaultUri(c)?.let { copy(c, it.toString(), defaultCopy(c), "default") }
        if (key.startsWith(PHONE)) copy(c, key.removePrefix(PHONE), chosenCopy(c), "chosen")
    }

    private fun copy(c: Context, uri: String, to: File, name: String) {
        if (copiedFrom(c, name) == uri && to.canRead()) return
        runCatching {
            c.contentResolver.openInputStream(Uri.parse(uri))!!.use { writeTo(it, to) }
            copies(c).edit().putString(name, uri).commit()
        }.onFailure { Log.w("AlarmSound", "Could not copy $uri: ${it.message}") }
    }

    /** Written beside the target and renamed, so a sound that is playing or half written is never read. */
    private fun writeTo(input: InputStream, to: File) {
        to.parentFile?.mkdirs()
        val tmp = File(to.path + ".tmp")
        tmp.outputStream().use { input.copyTo(it) }
        if (!tmp.renameTo(to)) { tmp.copyTo(to, overwrite = true); tmp.delete() }
    }

    /** Copies the user's own file into the app and returns its key. Blocking. */
    fun importFile(c: Context, uri: Uri): String {
        val to = File(dir(c), "own-${System.currentTimeMillis()}")
        c.contentResolver.openInputStream(uri)!!.use { writeTo(it, to) }
        dir(c).listFiles()?.filter { it.name.startsWith("own-") && it != to }?.forEach { it.delete() }
        return FILE + to.absolutePath
    }

    /** Sounds installed on the phone, by title. Blocking. */
    fun phoneSounds(c: Context, type: Int): List<Item> = runCatching {
        val m = RingtoneManager(c).apply { setType(type) }
        val cursor = m.cursor
        buildList {
            for (i in 0 until cursor.count) {
                cursor.moveToPosition(i)
                val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: continue
                val uri = m.getRingtoneUri(i) ?: continue
                add(Item(phone(uri), title))
            }
        }.distinctBy { it.key }
    }.getOrElse { Log.w("AlarmSound", "Could not list phone sounds", it); emptyList() }
}

/** Plays an alarm sound in a loop on the alarm stream. Use from the main thread. */
class AlarmPlayer(private val c: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private var player: MediaPlayer? = null
    private var queue: List<AlarmSound.Source> = emptyList()
    private var volume = 1f

    companion object {
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    }

    /** Starts [key] at [volume] (0..1), falling back to the phone's default alarm and then to a Lunora tone. */
    fun play(key: String, volume: Float): Boolean {
        stop()
        this.volume = volume
        queue = AlarmSound.sources(c, key)
        return next()
    }

    private fun next(): Boolean {
        while (queue.isNotEmpty()) {
            val s = queue.first()
            queue = queue.drop(1)
            val ok = runCatching { start(s) }.onFailure { Log.w("AlarmPlayer", "Could not play $s", it) }.isSuccess
            if (ok) return true
            release()
        }
        return false
    }

    private fun start(s: AlarmSound.Source) = when (s) {
        is AlarmSound.Source.LocalFile -> media { setDataSource(s.file.absolutePath) }
        is AlarmSound.Source.Content -> media { setDataSource(c, s.uri) }
        is AlarmSound.Source.Tone -> tone(s.tone)
    }

    private fun media(source: MediaPlayer.() -> Unit) {
        val p = MediaPlayer()
        player = p
        p.setAudioAttributes(ATTRIBUTES)
        p.source()
        p.isLooping = true
        p.setVolume(volume, volume)
        // An error while ringing must not end in silence: carry on with the next source.
        p.setOnErrorListener { failed, _, _ ->
            main.post { if (player === failed) { release(); next() } }
            true
        }
        p.prepare()
        p.start()
    }

    private fun tone(tone: Synth.Tone) {
        // 16-bit: half the memory of float, which a static track of this length could otherwise be refused.
        val pcm = Synth.alarm(tone).let { f -> ShortArray(f.size) { (f[it] * Short.MAX_VALUE).toInt().toShort() } }
        val t = AudioTrack.Builder().setAudioAttributes(ATTRIBUTES)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(Synth.RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
        track = t
        check(t.write(pcm, 0, pcm.size) == pcm.size) { "tone not written" }
        t.setLoopPoints(0, pcm.size, -1)
        t.setVolume(volume)
        t.play()
    }

    fun setVolume(v: Float) {
        volume = v
        runCatching { track?.setVolume(v) }
        runCatching { player?.setVolume(v, v) }
    }

    private fun release() {
        track?.let { runCatching { it.stop() }; it.release() }; track = null
        player?.let { runCatching { it.stop() }; it.release() }; player = null
    }

    fun stop() {
        queue = emptyList()
        release()
    }
}

/** Sets the phone's alarm volume for as long as an alarm plays, and puts it back afterwards. */
class AlarmVolume(c: Context, private val settings: Settings) {
    private val am = c.getSystemService(AudioManager::class.java)
    private var saved: Int? = null

    fun raise() {
        val current = am.getStreamVolume(AudioManager.STREAM_ALARM)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val pct = settings.alarmVolume
        val target = when {
            pct != null -> (max * pct / 100).coerceAtLeast(1)
            current == 0 -> (max / 2).coerceAtLeast(1) // muted: an alarm nobody hears is no alarm
            else -> return
        }
        if (saved == null) saved = current
        // Some phones refuse this in Do Not Disturb. The alarm must still play.
        runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, target, 0) }
    }

    fun restore() {
        saved?.let { v -> runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, v, 0) } }
        saved = null
    }
}

/** Plays one sound at alarm volume, without the fade, to try it out. */
class SoundPreview(private val c: Context, settings: Settings) {
    private val player = AlarmPlayer(c)
    private val volume = AlarmVolume(c, settings)

    fun play(key: String) {
        stop()
        volume.raise()
        if (!player.play(key, 1f)) volume.restore()
    }

    fun stop() {
        player.stop()
        volume.restore()
    }
}
