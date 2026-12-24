package io.github.kebasaa.lunora.core.audio

import io.github.kebasaa.lunora.core.alarm.MovementEvent
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Optional open classifier (e.g. YAMNet): per 10 s chunk, per-class probabilities on the 92.70 ms grid. */
fun interface ChunkClassifier {
    /** [audio] is the chunk at 44.1 kHz mono; returns per-class arrays of [frames] values (missing = 0). */
    fun classify(audio: FloatArray, frames: Int): Map<SoundClass, DoubleArray>
}

/**
 * One minute in numbers: usual [level] (dB), level of high frequencies ([highLevel], dB, only comparable within a night),
 * how clearly [breathing] was heard (0..1) and the seconds with [movement].
 */
data class MinuteStats(val startMs: Long, val level: Double, val highLevel: Double, val breathing: Double, val movement: Double)

interface PipelineListener {
    fun onMovement(e: MovementEvent, sound: SoundEvent) {}
    fun onSoundEvent(e: SoundEvent) {}
    /** Loudest level of the last 93 ms, for the live display. */
    fun onLevel(db: Float) {}
    fun onLevelBlock(b: LevelStats.Block) {}
    /** Once a minute: numbers for later tuning, no audio. */
    fun onMinute(m: MinuteStats) {}
    fun onBreathing(timeMs: Long, estimate: BreathingRate.Estimate) {}
    fun onHealth(state: AudioHealth.State, sinceMs: Long?) {}
    fun onClip(event: SoundEvent, rule: String, audio: FloatArray, onsetOffsetMs: Long) {}
}

/**
 * The night's live audio pipeline (03): 100 ms frames in; levels, sound events, movement, breathing and clips out.
 * Pure Kotlin; the service feeds it from AudioRecord.
 */
class NightPipeline(
    private val sessionStartMs: Long,
    levelOffsetDb: Double,
    private val listener: PipelineListener,
    private val classifier: ChunkClassifier? = null,
    /** Whether clips may be recorded now (detection on, delay passed, no sleep aid, space left). */
    private val clipsAllowed: (Long) -> Boolean = { it - sessionStartMs >= RECORDING_DELAY_MS },
    private val isAsleep: (Long) -> Boolean = { false },
    private val sleepAidActive: () -> Boolean = { false },
    private val calibration: Map<SoundClass, Pair<Double, Double>> = emptyMap(),
    random01: () -> Double = Math::random,
) {
    private val front = MelFrontEnd(levelOffsetDb)
    private val dsp = DspDetector()
    val levels = LevelStats()
    val health = AudioHealth()
    val router = EventRouter()
    private val selector = ClipSelector(random01)
    private val movement = MovementSegmenter(detectorOf(SoundClass.MOVEMENT, classifier != null))
    private val trackers = SoundClass.entries.filter { it != SoundClass.MOVEMENT }.associateWith { EventTracker(it, detectorOf(it, classifier != null)) }

    private val frames = MelFrontEnd.EVENT_FRAMES_PER_CHUNK
    private val dspMove = DoubleArray(frames)
    private val dspSnore = DoubleArray(frames)
    private val dspOut = arrayOfNulls<DspDetector.Output>(frames)
    private val snoreGate = SnoreGate()
    /** (time, voice-band rise) of the last minute. */
    private val voiceRise = ArrayDeque<Pair<Long, Double>>()
    private var chunkFrame = 0
    private var eventFrameIndex = 0L
    private val chunkAudio = FloatArray(MelFrontEnd.CHUNK_MEL_FRAMES * MelFrontEnd.HOP + MelFrontEnd.N_FFT)
    private var chunkAudioLen = 0

    // Ring of the last 30 s of audio for clip extraction.
    private val ring = FloatArray(SAMPLE_RATE * 30)
    private var ringTotal = 0L
    private var firstSampleMs = Long.MIN_VALUE

    private val breathEnv = DspDetector.Ring(BREATH_WINDOW)
    private val moveHist = DspDetector.Ring(BREATH_WINDOW)
    private var sinceBreath = 0
    private val minuteLevel = DspDetector.Ring(BREATH_WINDOW)
    private val minuteHigh = DspDetector.Ring(BREATH_WINDOW)
    private val recentSpl = DspDetector.Ring(DspDetector.WINDOW_60S)

    private val pendingClips = ArrayList<Pair<SoundEvent, String>>()
    private var pendingSnore: SoundEvent? = null
    private var snoreAudio: Triple<SoundEvent, FloatArray, Long>? = null
    private var blockStartMs: Long? = null
    private var stopped = false
    private var levelPeak = 0f
    private var levelFrames = 0

    val soundEvents = ArrayList<SoundEvent>()
    val breathing = ArrayList<Pair<Long, BreathingRate.Estimate>>()
    var frameCount = 0L
        private set

    fun eventFrameMs(i: Long) = firstSampleMs + (i * MelFrontEnd.EVENT_FRAME_SECONDS * 1000).roundToLong()

    /** Feed one capture frame (normally 4 410 samples) with its wall-clock start/end. */
    fun frame(x: FloatArray, n: Int, startMs: Long, endMs: Long) {
        if (stopped) return
        if (firstSampleMs == Long.MIN_VALUE) firstSampleMs = startMs
        frameCount++
        health.frame(x, n, startMs, endMs)?.let { listener.onHealth(it, health.unhealthySinceMs) }
        for (i in 0 until n) { ring[(ringTotal % ring.size).toInt()] = x[i]; ringTotal++ }
        val copy = min(n, chunkAudio.size - chunkAudioLen)
        System.arraycopy(x, 0, chunkAudio, chunkAudioLen, copy)
        chunkAudioLen += copy
        front.process(x, n) { mf ->
            recentSpl.add(mf.splDb.toDouble())
            levelPeak = max(levelPeak, mf.splDb)
            if (++levelFrames == MelFrontEnd.MEL_PER_EVENT_FRAME) { listener.onLevel(levelPeak); levelPeak = 0f; levelFrames = 0 }
            levels.push(mf.splDb, startMs)?.let(listener::onLevelBlock)
            dsp.push(mf)?.let { onEventFrame(it) }
        }
    }

    private fun onEventFrame(o: DspDetector.Output) {
        dspMove[chunkFrame] = o.movement
        dspSnore[chunkFrame] = o.snore
        dspOut[chunkFrame] = o
        breathEnv.add(o.breathEnv)
        moveHist.add(o.movement)
        chunkFrame++
        eventFrameIndex++
        sinceBreath++
        if (sinceBreath >= BREATH_WINDOW / 2 && breathEnv.size >= BREATH_WINDOW) {
            sinceBreath = 0
            val mv = moveHist.toArray()
            val half = mv.copyOfRange(mv.size / 2, mv.size)
            val est = BreathingRate.estimate(breathEnv.toArray(), movementFraction = half.count { it > 0.5 }.toDouble() / half.size)
            val t = eventFrameMs(eventFrameIndex)
            breathing += t to est
            listener.onBreathing(t, est)
        }
        minuteLevel.add(o.level)
        minuteHigh.add(o.highLevel)
        if (eventFrameIndex % BREATH_WINDOW == 0L) {
            val start = eventFrameMs(eventFrameIndex - BREATH_WINDOW)
            listener.onMinute(MinuteStats(
                start, minuteLevel.percentile(0.5), minuteHigh.percentile(0.5),
                breathing.takeLast(2).filter { it.first > start }.maxOfOrNull { it.second.confidence } ?: 0.0,
                moveHist.toArray().count { it > 0.5 } * MelFrontEnd.EVENT_FRAME_SECONDS,
            ))
        }
        if (chunkFrame == frames) closeChunk(frames)
    }

    private fun closeChunk(frames: Int) {
        val chunkStartIdx = eventFrameIndex - frames
        // A failing classifier must not end the night: fall back to DSP for this chunk.
        val ml = classifier?.let { runCatching { it.classify(chunkAudio.copyOf(chunkAudioLen), frames) }.getOrNull() }
        val probs = ScoreFusion.fuse(frames, dspMove, dspSnore, ml, calibration)

        val chunkEvents = ArrayList<SoundEvent>()
        for (i in 0 until frames) {
            val t = eventFrameMs(chunkStartIdx + i)
            val o = dspOut[i]!!
            voiceRise.addLast(t to o.voiceRise)
            if (voiceRise.size > DspDetector.WINDOW_60S) voiceRise.removeFirst()
            // The classifier may only call something a movement that also stands out.
            val pm = if (o.rise >= MIN_MOVEMENT_RISE_DB) probs.getValue(SoundClass.MOVEMENT)[i] else 0.0
            movement.push(pm, t, o.rise, o.excess, o.excessHigh, o.jumpFrames)?.let { m -> handleEvent(m)?.let { chunkEvents += it } }
            for ((c, p) in probs) {
                if (c == SoundClass.MOVEMENT) continue
                val e = trackers.getValue(c).push(p[i], t) ?: continue
                // Of a snoring episode only the newest snore can become a clip; the audio of older ones may be gone.
                if (c == SoundClass.SNORING) snore(e)?.let { chunkEvents += it }
                else handleEvent(e)?.let { chunkEvents += it }
            }
        }
        chunkFrame = 0
        chunkAudioLen = 0
        clips(chunkEvents)
    }

    /** Passes snores on once they form an episode. Returns the newest one passed on. */
    private fun snore(e: SoundEvent): SoundEvent? {
        val heard = voiceRise.filter { it.first >= e.startMs && it.first < e.endMs }.map { it.second }.sorted()
        val rise = if (heard.isEmpty()) 0.0 else heard[heard.size * 8 / 10]
        if (rise < MIN_SNORE_RISE_DB) return null
        return snoreGate.push(e.copy(rise = rise)).mapNotNull { handleEvent(it) }.lastOrNull()
    }

    private fun handleEvent(raw: SoundEvent): SoundEvent? {
        var e = raw
        if (e.cls == SoundClass.TALKING && e.durationS < 10 && isAsleep(e.startMs)) e = e.copy(cls = SoundClass.SLEEP_TALKING)
        if (e.cls == SoundClass.MOVEMENT && sleepAidActive()) {
            val med = recentSpl.percentile(0.5)
            if (recentSpl.toArray().max() - med <= 10) return null
        }
        if (!router.route(e)) return null
        soundEvents += e
        listener.onSoundEvent(e)
        if (e.cls == SoundClass.MOVEMENT) {
            listener.onMovement(MovementEvent(e.startMs, e.score, isNew = true), e)
        }
        return e
    }

    private fun clips(events: List<SoundEvent>) {
        // Extract clips picked in the previous batch (now with post-roll available).
        for ((e, rule) in pendingClips) extract(e)?.let { (a, off) -> listener.onClip(e, rule, a, off) }
        pendingClips.clear()
        pendingSnore?.let { s -> extract(s)?.let { snoreAudio = Triple(s, it.first, it.second) } }
        pendingSnore = null

        val now = eventFrameMs(eventFrameIndex)
        if (!clipsAllowed(now)) return
        val bs = blockStartMs ?: now.also { blockStartMs = it }
        if (now - bs >= 3_600_000) { endBlock(); blockStartMs = now }
        val before = selector.currentSnore
        selector.batch(events)?.let { pendingClips += it.event to it.rule }
        if (selector.currentSnore !== before) pendingSnore = selector.currentSnore
    }

    private fun endBlock() {
        val s = selector.endBlock() ?: return
        val a = snoreAudio
        if (a != null && a.first == s.event) listener.onClip(s.event, "random", a.second, a.third)
        snoreAudio = null
    }

    /** Audio around [e] from the ring: 1 s pre-roll, max 10 s. Returns (audio, onset offset ms). */
    private fun extract(e: SoundEvent): Pair<FloatArray, Long>? {
        val avail = min(ringTotal, ring.size.toLong()).toInt()
        val ringStartSample = ringTotal - avail
        val onsetSample = ((e.startMs - firstSampleMs) * SAMPLE_RATE / 1000)
        val rel = (onsetSample - ringStartSample).toInt()
        if (rel < 0 || rel >= avail) return null
        val start = max(0, rel - SAMPLE_RATE * ClipAudio.PRE_ROLL_MS.toInt() / 1000)
        val len = min(ClipAudio.MAX_SAMPLES, avail - start)
        val out = FloatArray(len) { ring[((ringStartSample + start + it) % ring.size).toInt()] }
        return out to (rel - start) * 1000L / SAMPLE_RATE
    }

    /** Alarm started: stop analysing sound (03 §7). */
    fun stopForAlarm() { stopped = true }

    /** Session end: close open events, flush level block and the snore clip. */
    fun finish(endMs: Long) {
        if (chunkFrame > 0) closeChunk(chunkFrame)
        movement.flush()?.let { handleEvent(it) }
        for (t in trackers.values) t.flush(endMs)?.let { if (it.cls == SoundClass.SNORING) snore(it) else handleEvent(it) }
        levels.close(endMs)?.let(listener::onLevelBlock)
        if (blockStartMs != null) endBlock()
        stopped = true
    }

    companion object {
        const val SAMPLE_RATE = 44_100
        const val RECORDING_DELAY_MS = 3_600_000L
        private const val MIN_MOVEMENT_RISE_DB = 3.0
        val BREATH_WINDOW = (60 / MelFrontEnd.EVENT_FRAME_SECONDS).toInt()
        /** How far a snore must stand out from the background between 0.1 and 2 kHz. */
        private const val MIN_SNORE_RISE_DB = 6.0

        /** The `detector` stored with each event: which detector(s) produced the class's frame scores. */
        fun detectorOf(c: SoundClass, hasClassifier: Boolean): String = when {
            !hasClassifier -> "dsp"
            c == SoundClass.MOVEMENT -> "yamnet+dsp"
            c == SoundClass.SNORING -> "yamnet+dsp-v2" // before v2 the scores were raised, see SnoreGate
            else -> "yamnet"
        }
    }
}
