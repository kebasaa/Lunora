package io.github.kebasaa.lunora.tracking

import android.Manifest
import android.app.Notification
import androidx.core.app.NotificationManagerCompat
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.Notifications
import io.github.kebasaa.lunora.R
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.alarm.AlarmRingActivity
import io.github.kebasaa.lunora.alarm.AlarmRinger
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.alarm.LockedAlarm
import io.github.kebasaa.lunora.alarm.LockedAlarmService
import io.github.kebasaa.lunora.core.alarm.AlarmData
import io.github.kebasaa.lunora.core.alarm.AlarmEffect
import io.github.kebasaa.lunora.core.alarm.AlarmMachine
import io.github.kebasaa.lunora.core.alarm.AlarmState
import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.AutoStopPolicy
import io.github.kebasaa.lunora.core.alarm.FireReason
import io.github.kebasaa.lunora.core.alarm.MovementEvent
import io.github.kebasaa.lunora.core.alarm.SmartWakeRule
import io.github.kebasaa.lunora.core.alarm.WallClock
import io.github.kebasaa.lunora.core.analysis.AccelMovementDetector
import io.github.kebasaa.lunora.core.analysis.LegacyTimeline
import io.github.kebasaa.lunora.core.audio.AudioHealth
import io.github.kebasaa.lunora.core.audio.BreathingRate
import io.github.kebasaa.lunora.core.audio.ClipAudio
import io.github.kebasaa.lunora.core.audio.ClipFilter
import io.github.kebasaa.lunora.core.audio.LevelStats
import io.github.kebasaa.lunora.core.audio.MinuteStats
import io.github.kebasaa.lunora.core.audio.NightPipeline
import io.github.kebasaa.lunora.core.audio.PipelineListener
import io.github.kebasaa.lunora.core.audio.SoundClass
import io.github.kebasaa.lunora.core.audio.SoundEvent
import io.github.kebasaa.lunora.data.ClipEntity
import io.github.kebasaa.lunora.data.ClipRetention
import io.github.kebasaa.lunora.data.EventEntity
import io.github.kebasaa.lunora.data.MovementSourceSetting
import io.github.kebasaa.lunora.core.analysis.Movement
import io.github.kebasaa.lunora.core.analysis.MovementSource
import io.github.kebasaa.lunora.core.analysis.TwoSleepers
import io.github.kebasaa.lunora.data.SessionEntity
import io.github.kebasaa.lunora.data.SessionNoteEntity
import io.github.kebasaa.lunora.data.SoundEventEntity
import io.github.kebasaa.lunora.sleepaid.SleepAid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/**
 * The overnight foreground service (02 §4): records audio and motion, runs the analysis and owns the alarm.
 * All session state is touched only on [worker], a single thread.
 */
class TrackingService : Service() {
    companion object {
        const val ACTION_START = "start"
        const val ACTION_MAINTAIN = "maintain"
        const val ACTION_ALARM = "alarm"
        const val ACTION_SNOOZE = "snooze"
        const val ACTION_STOP = "stop"
        const val ACTION_STOP_SOUND = "stop_sound"
        const val ACTION_RESTORE = "restore"
        const val ACTION_TIME_CHANGED = "time_changed"
        const val ACTION_RESCHEDULE = "reschedule"
        const val EXTRA_ARG = "arg"
        const val EXTRA_ALARM_MS = "alarm_ms"
        const val EXTRA_METHOD = "method"
        const val EXTRA_NOTES = "notes"
        const val EXTRA_MOOD = "mood"
        const val MIN_FREE_BYTES = 50L * 1024 * 1024

        const val EXTRA_FROM_UI = "from_ui"

        /** The running service in this process, if it is in the foreground and not shutting down. */
        @Volatile private var live: TrackingService? = null
        val running: Boolean get() = live != null
        private var handlerInstalled = false

        /**
         * Delivers a command. A running service gets it directly, without another `startForeground` call: from the
         * background, Android 14+ refuses a microphone-type `startForeground`, and a fallback type would cut the
         * microphone off mid-night. Only a service that isn't running is started with `startForegroundService`.
         * [fromUi] marks commands sent while an activity of ours is visible; only those may (re)enable the microphone.
         */
        fun send(c: Context, action: String, arg: Int = 0, fromUi: Boolean = false) =
            deliver(c, Intent(c, TrackingService::class.java).setAction(action).putExtra(EXTRA_ARG, arg).putExtra(EXTRA_FROM_UI, fromUi))

        /** Start a night from the foreground (required for the microphone). [alarmAtMs] null = no alarm. */
        fun start(c: Context, alarmAtMs: Long?, method: String, notes: LongArray) = deliver(
            c,
            Intent(c, TrackingService::class.java).setAction(ACTION_START).putExtra(EXTRA_FROM_UI, true)
                .putExtra(EXTRA_ALARM_MS, alarmAtMs ?: -1L).putExtra(EXTRA_METHOD, method).putExtra(EXTRA_NOTES, notes),
        )

        fun reschedule(c: Context, alarmAtMs: Long) = deliver(
            c, Intent(c, TrackingService::class.java).setAction(ACTION_RESCHEDULE).putExtra(EXTRA_ALARM_MS, alarmAtMs).putExtra(EXTRA_FROM_UI, true),
        )

        /** Ends the night from the ringing screen, with the answer to the mood question if there was one. */
        fun stop(c: Context, mood: String?) = deliver(
            c, Intent(c, TrackingService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_FROM_UI, true).putExtra(EXTRA_MOOD, mood),
        )

        private fun deliver(c: Context, i: Intent) {
            val s = live
            if (s != null) { ContextCompat.getMainExecutor(c).execute { s.command(i) }; return }
            runCatching { ContextCompat.startForegroundService(c, i) }.onFailure { notStarted(c, i) }
        }

        /** Android refused to start the service. The alarm must ring all the same. */
        private fun notStarted(c: Context, i: Intent?) {
            val purpose = i?.getIntExtra(EXTRA_ARG, -1)
            when (i?.action) {
                ACTION_ALARM -> if (purpose == AlarmScheduler.DEADLINE || purpose == AlarmScheduler.SNOOZE_END) Notifications.backupAlarm(c)
                // After a reboot, an update or a restart by Android the service would have set the alarm again, or gone on ringing.
                null, ACTION_RESTORE -> LockedAlarm.rearm(c)
            }
        }
    }

    private val app get() = application as LunoraApp
    private val settings get() = app.settings
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "lunora-session") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var store: RecoveryStore
    private lateinit var ringer: AlarmRinger

    private var rec: Recovery? = null
    private var alarm: AlarmData? = null
    private var rule: SmartWakeRule? = null
    /** Set in the wake window if two people were heard in bed. */
    private var twoSleepers: TwoSleepers.Groups? = null
    private var pipeline: NightPipeline? = null
    private var audio: AudioCapture? = null
    private var accel: AccelCapture? = null
    private var accelDetector: AccelMovementDetector? = null
    private var lightListener: SensorEventListener? = null
    private var micActive = false
    private val pending = ArrayList<EventEntity>()
    private val soundPending = ArrayList<SoundEventEntity>()
    private var lastMovementMs = 0L
    private val liveMerger = io.github.kebasaa.lunora.core.analysis.LiveMovementMerger()
    private val saving = ConcurrentLinkedQueue<Job>()
    /** This night has no tracking: only its alarm is handled. */
    private var alarmOnly = false
    /** The night is being saved. Commands that arrive meanwhile must not start the capture again. */
    private var ending = false
    private var ringingSince = 0L
    /** "I'm up" was pressed and the mood question is open: nothing may ring, vibrate or snooze any more. */
    private var gotUp = false
    private var lightPeak = -1f
    private var freeSpaceOk = true
    private var loops: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = RecoveryStore(this)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lunora:tracking")
        wakeLock.acquire(54_000_000L)
        ringer = AlarmRinger(this, settings) { send(this, ACTION_SNOOZE) }
        if (!handlerInstalled) {
            handlerInstalled = true
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            val crashStore = RecoveryStore(applicationContext)
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                runCatching { crashStore.load()?.let { crashStore.save(it.copy(crashMs = System.currentTimeMillis(), crashed = true)) } }
                prev?.uncaughtException(t, e)
            }
        }
    }

    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private var micAllowedThisStart = false
    private var foreground = false
    private var fgType = 0
    private var fgNotification: Notification? = null

    /**
     * The types to try, best first: the microphone if it may be used, then motion for a tracked night, or alarm for a
     * night without tracking. Each of the last two also stands in for the other, so that the alarm rings in any case.
     */
    private fun types(wantMic: Boolean, action: String?): List<Int> {
        val source = (rec ?: store.load())?.source
        val tracked = action == ACTION_START || (source != null && source != AlarmOnly.SOURCE)
        val rest = if (tracked) listOf(Notifications.TYPE_MOTION, Notifications.TYPE_ALARM) else listOf(Notifications.TYPE_ALARM, Notifications.TYPE_MOTION)
        return ((if (wantMic) listOf(Notifications.TYPE_MICROPHONE) else emptyList()) + rest).distinct()
    }

    /** First `startForeground` of this service instance (01 §3). False if Android refused every type. */
    private fun goForeground(wantMic: Boolean, action: String?): Boolean {
        val n = fgNotification ?: Notifications.tracking(this,
            getString(if (AlarmOnly.pending(this) != null) R.string.alarm_ringing else R.string.tracking_in_progress))
        fgNotification = n
        for (type in types(wantMic, action)) {
            // The microphone is refused from the background; then the night goes on with motion only (02 §6.1).
            if (runCatching { ServiceCompat.startForeground(this, Notifications.ID_TRACKING, n, type) }.isFailure) continue
            fgType = type
            // Before Android 11 there is no microphone type, and no rule either.
            micAllowedThisStart = wantMic && (Build.VERSION.SDK_INT < 30 || type == Notifications.TYPE_MICROPHONE)
            foreground = true
            live = this
            return true
        }
        return false
    }

    /** While an activity of ours is visible, the service may add the microphone type (02 §6.1 step 4). */
    private fun upgradeToMic(): Boolean {
        if (micAllowedThisStart) return true
        return try {
            ServiceCompat.startForeground(this, Notifications.ID_TRACKING, fgNotification!!, Notifications.TYPE_MICROPHONE)
            fgType = Notifications.TYPE_MICROPHONE; micAllowedThisStart = true; true
        } catch (e: Exception) { false }
    }

    private fun micWanted() = hasMic() && settings.movementSource != MovementSourceSetting.ACCELEROMETER &&
        (rec?.source ?: store.load()?.source ?: sourceName()) !in setOf("accelerometer", AlarmOnly.SOURCE)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val fromUi = intent?.getBooleanExtra(EXTRA_FROM_UI, false) == true
        // On API 29 there is no while-in-use rule, so a restart may record again.
        val wantMic = micWanted() && (fromUi || micActive || Build.VERSION.SDK_INT < 30)
        if (!foreground) {
            if (!goForeground(wantMic, intent?.action)) {
                // Android's own alarms stay set, and the watchdog tries again within 10 minutes.
                notStarted(this, intent)
                stopSelf()
                return START_NOT_STICKY
            }
        } else {
            // A startForegroundService() call still needs a startForeground() reply: repeat the current type.
            runCatching { ServiceCompat.startForeground(this, Notifications.ID_TRACKING, fgNotification!!, fgType) }
        }
        command(intent)
        return START_STICKY
    }

    /** Runs one command on the session thread. Called on the main thread. */
    private fun command(intent: Intent?) {
        val action = intent?.action ?: ACTION_MAINTAIN
        val fromUi = intent?.getBooleanExtra(EXTRA_FROM_UI, false) == true
        if (fromUi && micWanted()) upgradeToMic()
        scope.launch {
            if (ending) return@launch
            when (action) {
                ACTION_START -> startSession(
                    intent!!.getLongExtra(EXTRA_ALARM_MS, -1L).takeIf { it > 0 },
                    intent.getStringExtra(EXTRA_METHOD) ?: "button",
                    intent.getLongArrayExtra(EXTRA_NOTES) ?: LongArray(0),
                )
                ACTION_ALARM -> { ensureRestored(); onAlarm(intent!!.getIntExtra(EXTRA_ARG, -1)) }
                ACTION_SNOOZE -> { ensureRestored(); snooze() }
                ACTION_STOP -> { ensureRestored(); stopFromUser(mood = intent?.getStringExtra(EXTRA_MOOD)) }
                ACTION_STOP_SOUND -> { ensureRestored(); silence() }
                ACTION_TIME_CHANGED -> { ensureRestored(); timeChanged() }
                ACTION_RESCHEDULE -> { ensureRestored(); reschedule(intent!!.getLongExtra(EXTRA_ALARM_MS, -1)) }
                ACTION_RESTORE -> ensureRestored(updated = intent?.getIntExtra(EXTRA_ARG, 0) == 1)
                else -> ensureRestored()
            }
            if (rec == null) shutdown()
        }
    }

    // ---------------------------------------------------------------- session start / restore

    private suspend fun startSession(alarmAt: Long?, method: String, notes: LongArray) {
        if (rec != null) return
        if (store.load() != null) { ensureRestored(); return }
        alarmOnly = false
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val src = sourceName()
        val a = alarmAt?.let {
            AlarmData.create(it, now, windowSetting(),
                settings.snoozeMode, settings.regularSnoozeSeconds)
        }
        val id = UUID.randomUUID().toString()
        val r = Recovery(
            id, now, zone.id, src, a, a?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.setTime), zone).toString() },
            lastAliveMs = now, notes = notes.toList(),
        )
        withContext(Dispatchers.IO) {
            app.db.sessions().upsert(
                SessionEntity(
                    id = id, startMs = now, timeZone = zone.id, startMethod = method, movementSource = src,
                    alarmMode = if (a == null) "none" else if (a.plan.hasWindow) "smart" else "regular",
                    alarmTimeMs = a?.setTime, windowStartMs = a?.windowStart?.takeIf { a.plan.hasWindow }, windowEndMs = a?.windowEnd?.takeIf { a.plan.hasWindow },
                    levelOffsetDb = 7.19f + settings.micGainDb, calibrated = settings.micGainDb != 0f,
                    snoreDetection = settings.soundDetection && src != "accelerometer", deviceId = settings.deviceId,
                    audioSource = if (src == "accelerometer") null else "voice_recognition",
                ),
            )
            if (notes.isNotEmpty()) app.db.notes().link(notes.map { SessionNoteEntity(id, it) })
        }
        rec = r
        store.save(r)
        event(now, "sessionStart", meta = "{\"method\":\"$method\",\"device\":\"${Build.MANUFACTURER} ${Build.MODEL}\"}")
        if (a != null) setupAlarm(a, now, fresh = true)
        startAnalysis(now)
        if (settings.sleepAidWithSession && settings.sleepAidSound != null) SleepAid.start(this, settings.sleepAidSound!!, settings.sleepAidTimer)
        publish()
        io.github.kebasaa.lunora.widget.WidgetState.refresh(this)
    }

    /** Seconds of wake window for a new alarm; 0 = ring at the exact time. */
    private fun windowSetting() = if (settings.alarmType == AlarmType.SMART) settings.windowSeconds else 0

    private fun sourceName(): String = when {
        !hasMic() -> "accelerometer"
        settings.movementSource == MovementSourceSetting.ACCELEROMETER -> "accelerometer"
        settings.movementSource == MovementSourceSetting.HYBRID -> "hybrid"
        else -> "microphone"
    }

    /** Rebuild the session after process death (02 §6.2). */
    private suspend fun ensureRestored(updated: Boolean = false) {
        if (rec != null) { maintain(); return }
        val r = store.load() ?: return
        val now = System.currentTimeMillis()
        if (r.source == AlarmOnly.SOURCE) { restoreAlarmOnly(r, now); return }
        when {
            r.crashMs != null -> {
                event(r.crashMs, "processKilled", value = if (r.crashed) 1f else 0f)
                event(now, "sessionRestored", value = ((now - r.crashMs) / 1000).toFloat())
            }
            r.lastAliveMs != 0L -> {
                event(r.lastAliveMs, "processKilled", value = 0f)
                event(now, "sessionRestored", value = ((now - r.lastAliveMs) / 1000).toFloat())
            }
            else -> { event(now, "processKilled", value = 0f); event(now, "sessionRestored", value = 0f) }
        }
        if (updated) event(now, "appUpdated")
        settings.killedSessions = settings.killedSessions + 1
        rec = r.copy(crashMs = null, crashed = false, lastAliveMs = now)
        store.save(rec!!)
        AlarmScheduler.cancel(this, AlarmScheduler.LOCKED_RING)
        LockedAlarmService.handOver(this)
        r.endRequestedMs?.let { end ->
            // The alarm was stopped on the lock screen after a reboot: end the night there.
            alarm = r.alarm
            stopFromUser(endAt = end)
            return
        }
        r.alarm?.let { a -> if (!resumeRinging(a, now)) setupAlarm(a, now, fresh = false) }
        startAnalysis(r.startMs)
        if (r.source != "accelerometer" && !micActive) {
            Notifications.simple(this, Notifications.CH_WARNING, Notifications.ID_INTERRUPTED,
                getString(R.string.interrupted_title), getString(R.string.interrupted_text), route = "night")
        }
        publish()
    }

    /** A night without tracking: only the alarm is brought back, nothing is recorded or measured. */
    private suspend fun restoreAlarmOnly(r: Recovery, now: Long) {
        alarmOnly = true
        rec = r.copy(crashMs = null, crashed = false)
        AlarmScheduler.cancel(this, AlarmScheduler.LOCKED_RING)
        LockedAlarmService.handOver(this)
        val a = r.alarm
        if (a == null || a.state == AlarmState.STOPPED || r.endRequestedMs != null) { stopFromUser(); return }
        if (!resumeRinging(a, now)) {
            alarm = a
            if (now >= a.deadline) fire(FireReason.DEADLINE) else AlarmScheduler.setClock(this, AlarmScheduler.DEADLINE, a.deadline)
        }
        loops?.cancel()
        loops = scope.launch { periodic() }
        publish()
    }

    /** Continues an alarm that was ringing or snoozing when the process died. False if it had not rung yet. */
    private fun resumeRinging(a: AlarmData, now: Long): Boolean {
        when (a.state) {
            AlarmState.FIRED -> { alarm = a.copy(state = AlarmState.SNOOZED); fire(FireReason.DEADLINE) }
            AlarmState.SNOOZED -> {
                alarm = a
                val end = a.snoozeEndTime ?: now
                if (end <= now) fire(FireReason.SNOOZE_END) else effects(listOf(AlarmEffect.ScheduleSnoozeEnd(end)))
            }
            else -> return false
        }
        return true
    }

    private fun maintain() {
        if (alarmOnly) return
        val r = rec ?: return
        val hadMic = micActive
        startAnalysis(r.startMs)
        if (!hadMic && micActive) {
            event(System.currentTimeMillis(), "micResumed")
            NotificationManagerCompat.from(this).cancel(Notifications.ID_INTERRUPTED)
            if (r.source == "microphone") stopAccel()
        }
        AlarmScheduler.keepAlive(this)
    }

    /** Stops the motion fallback and keeps the movements it found. */
    private fun stopAccel() {
        val sid = rec?.sessionId ?: return
        accel?.stop(); accel = null
        accelDetector?.finish()?.forEach { m ->
            pending += EventEntity(0, sid, m.timeMs, if (m.delayed) "movementDelayed" else "movement", m.intensity.toFloat(), "\"accel\"")
        }
        accelDetector = null
    }

    private fun startAnalysis(sessionStart: Long) {
        val r = rec ?: return
        val sm = getSystemService(SensorManager::class.java)
        if (r.source != "accelerometer" && hasMic() && micAllowedThisStart && pipeline == null) {
            val p = NightPipeline(
                sessionStart, 7.19 + settings.micGainDb, listener,
                classifier = app.classifier,
                clipsAllowed = { t -> clipsAllowed(t, sessionStart) },
                isAsleep = { t -> t - sessionStart > 20 * 60_000 && t - lastMovementMs > 5 * 60_000 },
                sleepAidActive = { SleepAid.playing },
            )
            val cap = AudioCapture { x, n, s, e -> p.frame(x, n, s, e) }
            if (cap.start()) { p.health.begin(System.currentTimeMillis()); pipeline = p; audio = cap; micActive = true }
        }
        val needAccel = r.source == "accelerometer" || r.source == "hybrid" || !micActive
        if (needAccel && accel == null && sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null) {
            val det = AccelMovementDetector(settings.accelCalibration?.toDouble())
            accelDetector = det
            accel = AccelCapture(sm, { x, y, z, t ->
                det.push(x, y, z, t)?.let { ev -> scope.launch { onLiveMovement(ev, "accel") } }
            }, { msg -> scope.launch { event(System.currentTimeMillis(), "sensorError", meta = "\"$msg\"") } }).also { it.start() }
        }
        startLight(sm)
        loops?.cancel()
        loops = scope.launch { periodic() }
        AlarmScheduler.keepAlive(this)
    }

    private fun startLight(sm: SensorManager) {
        if (lightListener != null) return
        val s = sm.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { if (e.values[0] > lightPeak) lightPeak = e.values[0] }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL)
        lightListener = l
    }

    private fun clipsAllowed(t: Long, start: Long): Boolean =
        settings.soundDetection && settings.clipRetention != ClipRetention.NEVER &&
            t - start >= settings.clipDelayMinutes * 60_000L && !SleepAid.playing && freeSpaceOk

    /** Heartbeat, event flush, keep-alive, battery, light and free-space checks. */
    private suspend fun periodic() {
        var tick = 0L
        while (scope.isActive && rec != null) {
            delay(5_000)
            tick++
            flush()
            val now = System.currentTimeMillis()
            if (tick % 6 == 0L) rec?.let { r -> rec = r.copy(lastAliveMs = now, alarm = alarm); store.save(rec!!) }
            if (!alarmOnly && tick % 6 == 0L) checkMicrophone(now)
            if (!alarmOnly && tick % 60 == 0L) {
                AlarmScheduler.keepAlive(this)
                Power.level(this)?.let { event(now, "battery", value = it.toFloat(), meta = if (Power.plugged(this)) "\"charging\"" else null) }
                if (Power.low(this) && notRungYet()) { scope.launch { stopForBattery() }; return }
                freeSpaceOk = StatFs(filesDir.absolutePath).availableBytes >= MIN_FREE_BYTES
                pipeline?.health?.let { h ->
                    val since = h.unhealthySinceMs
                    if (since != null && now - since > 5 * 60_000) {
                        Notifications.simple(this, Notifications.CH_WARNING, Notifications.ID_MIC,
                            getString(R.string.mic_problem_title), getString(R.string.mic_problem_text), route = "night")
                    }
                }
            }
            if (!alarmOnly && tick % 180 == 0L && lightPeak >= 0) { event(now, "light15min", value = lightPeak); lightPeak = -1f }
            val limit = settings.autoSnoozeMinutes * 60_000L
            val action = when {
                // Already up, but the mood question was never answered.
                gotUp -> if (now - ringingSince >= limit) AutoStopPolicy.Action.STOP else AutoStopPolicy.Action.NONE
                alarm?.state == AlarmState.FIRED -> AutoStopPolicy(limit).check(ringingSince, now, alarm!!.autoSnoozeCount)
                else -> AutoStopPolicy.Action.NONE
            }
            when (action) {
                AutoStopPolicy.Action.AUTO_SNOOZE -> apply(AlarmMachine.snooze(alarm!!, now, auto = true))
                // Ending the night cancels this loop, so it can't run inside it: the night would never be saved.
                AutoStopPolicy.Action.STOP -> { scope.launch { stopFromUser() }; return }
                AutoStopPolicy.Action.NONE -> Unit
            }
            publish()
        }
    }

    private fun notRungYet() = alarm?.state.let { it == null || it == AlarmState.INITIALIZED || it == AlarmState.TRACKED }

    /** Without sound there are no sleep phases: after 5 min of silence from the microphone, ring at the set time. */
    private fun checkMicrophone(now: Long) {
        val health = pipeline?.health ?: return
        if (!notRungYet()) return // the microphone is switched off on purpose once the alarm rings
        health.noFrames(now)?.let { listener.onHealth(it, health.unhealthySinceMs) }
        val since = health.unhealthySinceMs ?: return
        if (now - since > 5 * 60_000 && rec?.source != "hybrid") dropWindow(now)
    }

    private fun dropWindow(now: Long) {
        val a = alarm ?: return
        if (!a.plan.hasWindow || now >= a.setTime) return
        val exact = a.copy(state = AlarmState.INITIALIZED, deadline = a.setTime, windowStart = a.setTime, windowEnd = a.setTime)
        rule = null
        AlarmScheduler.cancel(this, AlarmScheduler.ARM)
        event(now, "windowDropped", meta = "\"microphone\"")
        apply(AlarmMachine.start(exact, now))
    }

    /** Below 20 % and not charging: save the night, and keep what is left of the battery for the alarm. */
    private suspend fun stopForBattery() {
        if (rec == null || !notRungYet()) return
        val at = alarm?.setTime?.takeIf { it > System.currentTimeMillis() }
        stopFromUser(alarmOnlyAt = at)
        val time = at?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)) }
        Notifications.simple(this, Notifications.CH_WARNING, Notifications.ID_INTERRUPTED, getString(R.string.battery_stop_title),
            if (time != null) getString(R.string.battery_stop_alarm, time) else getString(R.string.battery_stop_no_alarm))
    }

    // ---------------------------------------------------------------- live analysis

    private val listener = object : PipelineListener {
        override fun onMovement(e: MovementEvent, sound: SoundEvent) { scope.launch { onLiveMovement(e, "mic", sound) } }
        override fun onSoundEvent(e: SoundEvent) {
            scope.launch {
                if (e.cls == SoundClass.MOVEMENT) return@launch
                soundPending += SoundEventEntity(0, rec?.sessionId ?: return@launch, e.startMs, e.endMs, e.cls.name, e.meanConf.toFloat(), e.score.toFloat(), e.detector)
                if (e.cls == SoundClass.SNORING) app.tracking.update { it.copy(snores = it.snores + 1) }
            }
        }
        override fun onLevel(db: Float) { app.tracking.heard(db) }
        override fun onLevelBlock(b: LevelStats.Block) {
            scope.launch { event(b.endMs, "noise5min", value = b.median.toFloat(), meta = b.loud.toString()) }
        }
        override fun onMinute(m: MinuteStats) {
            scope.launch {
                val meta = String.format(Locale.ROOT, "{\"high\":%.1f,\"breath\":%.2f,\"move\":%.1f,\"plugged\":%b,\"uA\":%s}",
                    m.highLevel, m.breathing, m.movement, Power.plugged(this@TrackingService), Power.current(this@TrackingService)?.toString() ?: "null")
                event(m.startMs, "minute", value = m.level.toFloat(), meta = meta)
            }
        }
        override fun onBreathing(timeMs: Long, estimate: BreathingRate.Estimate) {
            scope.launch { event(timeMs, "breathing", value = estimate.bpm?.toFloat(), meta = estimate.confidence.toString()) }
        }
        override fun onHealth(state: AudioHealth.State, sinceMs: Long?) {
            scope.launch {
                event(sinceMs ?: System.currentTimeMillis(), "micHealth", meta = "\"${state.name.lowercase()}\"")
                app.tracking.update { it.copy(micOk = state == AudioHealth.State.HEALTHY) }
            }
        }
        override fun onClip(event: SoundEvent, rule: String, audio: FloatArray, onsetOffsetMs: Long) {
            val sid = rec?.sessionId ?: return
            if (event.cls.name !in settings.clipClasses && !(event.cls == SoundClass.SLEEP_TALKING && "TALKING" in settings.clipClasses)) return
            saving += scope.launch(Dispatchers.IO) { saveClip(sid, event, rule, audio, onsetOffsetMs) }
        }
    }

    private suspend fun saveClip(sid: String, e: SoundEvent, rule: String, recorded: FloatArray, onsetOffsetMs: Long) {
        if (!ClipFilter.standsOut(recorded)) return // nothing but background to hear
        val audio = ClipFilter.clean(recorded)
        val id = UUID.randomUUID().toString()
        val dir = File(filesDir, "clips/$sid")
        val m4a = File(dir, "$id.m4a")
        val wave = File(dir, "$id.wave")
        runCatching { ClipWriter.write(audio, m4a, wave) }.onFailure { return }
        val start = e.startMs - onsetOffsetMs
        app.db.clips().upsert(
            ClipEntity(id, sid, start, start + audio.size * 1000L / 44_100, e.cls.name, e.score.toFloat(), e.meanConf.toFloat(), rule,
                ClipAudio.playbackGain(audio), m4a.name, wave.name),
        )
    }

    private fun onLiveMovement(e: MovementEvent, source: String, sound: SoundEvent? = null) {
        val r = rec ?: return
        lastMovementMs = e.time
        if (source == "mic") event(e.time, "movement", value = e.intensity.toFloat(), meta = heardMeta(sound))
        app.tracking.update { it.copy(movements = it.movements + 1) }
        // In hybrid mode both sources feed the rule; in microphone mode only sound, in accelerometer mode only motion.
        val feeds = r.source == "hybrid" || (r.source == "accelerometer") == (source == "accel") || !micActive
        // Short, faint sounds are no reason to wake anybody.
        if (!feeds || !LegacyTimeline.isStrong(e.intensity, if (source == "accel") MovementSource.ACCEL else MovementSource.MIC)) return
        // Hybrid: a movement both heard and felt counts once for the smart-wake rule.
        if (r.source == "hybrid" && micActive &&
            !liveMerger.accept(e.time, if (source == "accel") MovementSource.ACCEL else MovementSource.MIC)) return
        val ru = rule ?: return
        val a = alarm ?: return
        if (a.state != AlarmState.TRACKED && a.state != AlarmState.INITIALIZED) return
        val heard = Movement(e.time, e.intensity, rise = sound?.rise, highShare = sound?.highShare)
        ru.onMovement(e.copy(weight = twoSleepers?.weight(heard) ?: 1.0))?.let { reason -> fire(reason) }
    }

    /** With loudness and brightness, which tell two people in bed apart. */
    private fun heardMeta(sound: SoundEvent?): String {
        val rise = sound?.rise ?: return "\"mic\""
        return String.format(Locale.ROOT, "{\"src\":\"mic\",\"rise\":%.1f,\"high\":%.3f}", rise, sound.highShare ?: 0.0)
    }

    /** At the start of the wake window: if two people were heard tonight, the quieter one's movements count less. */
    private fun weighMovements() {
        val ru = rule ?: return
        val stored = runBlocking(Dispatchers.IO) { app.repo.storedMovements(rec!!.sessionId) }
        val two = TwoSleepers.find(stored) ?: return
        twoSleepers = two
        val far = stored.filter(two::isFar).mapTo(HashSet()) { it.timeMs }
        ru.weigh { if (it.time in far) TwoSleepers.FAR_WEIGHT else 1.0 }
    }

    // ---------------------------------------------------------------- alarm

    private fun setupAlarm(a: AlarmData, now: Long, fresh: Boolean) {
        val res = AlarmMachine.start(a, now)
        alarm = res.alarm
        rule = SmartWakeRule(rec!!.startMs, res.alarm.plan, res.alarm.windowSettingSeconds / 60.0)
        if (!fresh) {
            // Replay stored movements so the rule's movements-per-hour is right after a restart.
            runBlocking(Dispatchers.IO) { app.repo.storedMovements(rec!!.sessionId) }
                .forEach { rule!!.record(MovementEvent(it.timeMs, it.intensity, true, isDelayed = it.delayed)) }
        }
        effects(res.effects)
        if (a.plan.hasWindow && a.windowStart <= now) onAlarm(AlarmScheduler.ARM)
        if (now >= a.deadline) fire(FireReason.DEADLINE)
        if (fresh) event(now, "alarmArmed", meta = "{\"set\":${a.setTime},\"deadline\":${a.deadline},\"windowStart\":${a.windowStart}}")
    }

    private fun onAlarm(purpose: Int) {
        val a = alarm ?: return
        val now = System.currentTimeMillis()
        when (purpose) {
            AlarmScheduler.ARM -> {
                apply(AlarmMachine.arm(a))
                weighMovements()
                rule?.arm(now)
                event(now, "movementMonitorStarted", value = if (rule?.verySensitive == true) 1f else 0f)
            }
            AlarmScheduler.DEADLINE -> fire(FireReason.DEADLINE)
            AlarmScheduler.NO_SNOOZE -> apply(AlarmMachine.noSnooze(a))
            AlarmScheduler.SNOOZE_END -> fire(FireReason.SNOOZE_END)
            AlarmScheduler.KEEP_ALIVE -> AlarmScheduler.keepAlive(this)
        }
        publish()
    }

    private fun fire(reason: FireReason) {
        if (gotUp) return
        val a = alarm ?: return
        val now = System.currentTimeMillis()
        val res = AlarmMachine.fire(a, now, reason)
        if (res.effects.isEmpty()) return
        ringingSince = now
        event(now, "alarmFired", meta = "\"${reason.name}\"")
        apply(res)
    }

    private fun snooze() {
        if (gotUp) return
        val a = alarm ?: return
        val res = AlarmMachine.snooze(a, System.currentTimeMillis())
        if (res.alarm.state == AlarmState.SNOOZED && a.state != AlarmState.SNOOZED) event(System.currentTimeMillis(), "alarmSnoozed")
        apply(res)
        publish()
    }

    /** "I'm up": the alarm is over, but the night stays open until the mood question is answered. */
    private fun silence() {
        val state = alarm?.state
        if (state != AlarmState.FIRED && state != AlarmState.SNOOZED) return
        gotUp = true
        ringingSince = System.currentTimeMillis()
        AlarmScheduler.cancel(this, AlarmScheduler.SNOOZE_END)
        main { ringer.stopNow() }
        notifyRinging(null)
    }

    private fun apply(res: AlarmMachine.Result) {
        alarm = res.alarm
        rec = rec?.copy(alarm = res.alarm)?.also { store.save(it) }
        io.github.kebasaa.lunora.widget.WidgetState.refresh(this)
        effects(res.effects)
    }

    private fun effects(list: List<AlarmEffect>) {
        val main = ContextCompat.getMainExecutor(this)
        for (e in list) when (e) {
            is AlarmEffect.ScheduleArm -> AlarmScheduler.setClock(this, AlarmScheduler.ARM, e.at)
            is AlarmEffect.ScheduleDeadline -> AlarmScheduler.setClock(this, AlarmScheduler.DEADLINE, e.at)
            is AlarmEffect.ScheduleNoSnooze -> AlarmScheduler.setClock(this, AlarmScheduler.NO_SNOOZE, e.at)
            is AlarmEffect.ScheduleSnoozeEnd -> {
                AlarmScheduler.setClock(this, AlarmScheduler.SNOOZE_END, e.at)
                val t = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(e.at))
                notifyRinging(snoozedUntil = t)
            }
            is AlarmEffect.StartRinging -> {
                pipeline?.stopForAlarm()
                Notifications.cancel(this, Notifications.ID_BACKUP_ALARM)
                SleepAid.stop(this) // an all-night sleep sound would go on under the alarm
                main.execute { ringer.start() }
                notifyRinging(null)
                runCatching {
                    startActivity(Intent(this, AlarmRingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
            }
            AlarmEffect.StopRinging -> main.execute { ringer.stop() }
            AlarmEffect.NotPossibleFeedback -> main.execute { ringer.notPossible() }
            AlarmEffect.CancelAll -> listOf(AlarmScheduler.ARM, AlarmScheduler.DEADLINE, AlarmScheduler.NO_SNOOZE, AlarmScheduler.SNOOZE_END)
                .forEach { AlarmScheduler.cancel(this, it) }
            AlarmEffect.EndSession -> Unit
        }
    }

    private fun notifyRinging(snoozedUntil: String?) {
        val a = alarm ?: return
        val n = Notifications.ringing(this, !gotUp && a.canSnooze && a.strategy().canSnooze(System.currentTimeMillis()), snoozedUntil)
        fgNotification = n
        Notifications.post(this, Notifications.ID_TRACKING, n)
    }

    private fun timeChanged() {
        val r = rec ?: return
        val a = alarm ?: return
        if (a.state == AlarmState.FIRED || a.state == AlarmState.SNOOZED) return
        val local = r.alarmLocal?.let(LocalDateTime::parse) ?: return
        val newSet = WallClock.reanchor(local.toLocalDate(), local.toLocalTime(), ZoneId.systemDefault()).toEpochMilli()
        shiftAlarm(newSet)
    }

    private fun reschedule(newSetMs: Long) {
        if (newSetMs <= 0) return
        val a = alarm
        if (a == null) {
            val now = System.currentTimeMillis()
            setupAlarm(AlarmData.create(newSetMs, now, windowSetting(), settings.snoozeMode, settings.regularSnoozeSeconds), now, fresh = true)
        } else if (a.setTime != newSetMs) shiftAlarm(newSetMs)
        rec = rec?.copy(alarmLocal = LocalDateTime.ofInstant(Instant.ofEpochMilli(newSetMs), ZoneId.systemDefault()).toString(), alarm = alarm)
            ?.also { store.save(it) }
        publish()
    }

    private fun shiftAlarm(newSet: Long) {
        val a = alarm ?: return
        val now = System.currentTimeMillis()
        val re = AlarmData.create(newSet, now, a.windowSettingSeconds, a.snoozeMode, a.regularSnoozeSeconds)
        // Also the snooze alarms: a snooze of the old alarm must not ring after the change.
        listOf(AlarmScheduler.ARM, AlarmScheduler.DEADLINE, AlarmScheduler.NO_SNOOZE, AlarmScheduler.SNOOZE_END).forEach { AlarmScheduler.cancel(this, it) }
        if (a.state == AlarmState.FIRED) main { ringer.stopNow() }
        gotUp = false
        rule = null
        setupAlarm(re, now, fresh = false)
        scope.launch(Dispatchers.IO) {
            app.db.sessions().get(rec!!.sessionId)?.let {
                app.db.sessions().upsert(it.copy(alarmTimeMs = newSet, windowStartMs = re.windowStart.takeIf { re.plan.hasWindow }, windowEndMs = re.windowEnd.takeIf { re.plan.hasWindow }))
            }
        }
    }

    // ---------------------------------------------------------------- stop

    /** Ends the night. [alarmOnlyAt]: tracking ends, but the alarm stays set for this time. */
    private suspend fun stopFromUser(endAt: Long? = null, mood: String? = null, alarmOnlyAt: Long? = null) {
        val r = rec ?: return
        if (alarmOnly) { stopAlarmOnly(); return }
        ending = true
        val now = endAt ?: System.currentTimeMillis()
        if (alarmOnlyAt == null) alarm?.let { apply(AlarmMachine.stop(it)); event(now, "alarmStopped") }
        val ended = alarm
        val failed = alarmOnlyAt == null && ended?.let { AlarmMachine.failed(it, now) } ?: false
        // Stopping the capture clears these, and their results are needed below.
        val capture = audio
        val analysis = pipeline
        val motion = accelDetector
        stopCapture(now)
        event(now, "sessionStop")
        yield() // the last sound events were just handed to this thread; let them in before writing
        flush()
        while (true) (saving.poll() ?: break).join()
        SleepAid.stop(this)
        AlarmScheduler.cancelSessionAlarms(this)
        if (alarmOnlyAt != null) AlarmOnly.arm(this, alarmOnlyAt)
        val keep = settings.keepShortSessions || now - r.startMs >= 15 * 60_000
        val calibration = if (r.source != "microphone") motion?.quietestMinuteMax else null
        withContext(Dispatchers.IO) {
            app.db.sessions().get(r.sessionId)?.let { s ->
                app.db.sessions().upsert(
                    s.copy(
                        endMs = now, state = "stopped", firedAtMs = ended?.firstFireTime, firedReason = ended?.fireReason?.name,
                        mood = mood ?: s.mood, alarmFailed = failed, dropoutRatio = capture?.let { if (it.frames > 0) it.dropouts.toFloat() / it.frames else 0f } ?: 0f,
                        soundStats = analysis?.router?.let { ro ->
                            ro.counts.entries.joinToString(",", "{", "}") { (k, v) -> "\"${k.name}\":{\"count\":$v,\"durationSeconds\":${ro.durations[k]?.toInt() ?: 0}}" }
                        },
                    ),
                )
            }
            AccelMovementDetector.updatedCalibration(settings.accelCalibration?.toDouble(), calibration, now - r.startMs)
                ?.let { settings.accelCalibration = it.toFloat() }
            app.repo.finishSession(r.sessionId, keep)
        }
        if (alarmOnlyAt == null) store.clear()
        rec = null
        alarm = null
        gotUp = false
        app.tracking.set(null)
        ending = false
        if (keep) app.tracking.ended.value = r.sessionId
        if (failed) Notifications.simple(this, Notifications.CH_WARNING, Notifications.ID_ALARM_FAILED,
            getString(R.string.alarm_failed_title), getString(R.string.alarm_failed_text))
        shutdown()
        // Shows the alarm that stays set, and rings it if it came due while the night was being saved.
        if (alarmOnlyAt != null) AlarmOnly.restore(this, ringLate = true)
    }

    private fun stopAlarmOnly() {
        alarm?.let { apply(AlarmMachine.stop(it)) }
        loops?.cancel()
        SleepAid.stop(this)
        AlarmScheduler.cancelSessionAlarms(this)
        store.clear()
        rec = null
        alarm = null
        gotUp = false
        app.tracking.set(null)
        shutdown()
    }

    private fun stopCapture(now: Long) {
        audio?.stop(); audio = null
        pipeline?.finish(now)
        stopAccel()
        lightListener?.let { getSystemService(SensorManager::class.java).unregisterListener(it) }; lightListener = null
        if (lightPeak >= 0) event(now, "light15min", value = lightPeak)
        pipeline = null
        micActive = false
        loops?.cancel()
    }

    private fun shutdown() {
        live = null; foreground = false
        io.github.kebasaa.lunora.widget.WidgetState.refresh(this)
        main { ringer.stopNow() }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun main(f: () -> Unit) = ContextCompat.getMainExecutor(this).execute(f)

    // ---------------------------------------------------------------- persistence

    private fun event(t: Long, type: String, value: Float? = null, meta: String? = null) {
        if (alarmOnly) return
        val id = rec?.sessionId ?: return
        pending += EventEntity(0, id, t, type, value, meta)
    }

    private suspend fun flush() {
        if (pending.isEmpty() && soundPending.isEmpty()) return
        val e = ArrayList(pending); pending.clear()
        val s = ArrayList(soundPending); soundPending.clear()
        withContext(Dispatchers.IO) {
            if (e.isNotEmpty()) app.db.sessions().insertEvents(e)
            if (s.isNotEmpty()) app.db.sessions().insertSoundEvents(s)
        }
    }

    /** False also when the microphone could not be started at all. */
    private fun micWorks() = micActive && (pipeline?.health?.state ?: AudioHealth.State.HEALTHY) == AudioHealth.State.HEALTHY

    private fun publish() {
        val r = rec ?: return
        val prev = app.tracking.live.value
        app.tracking.set(
            TrackingState.Live(
                r.sessionId, r.startMs, alarm, r.source, micOk = micWorks(),
                movements = prev?.movements ?: 0, snores = prev?.snores ?: 0,
            ),
        )
    }

    override fun onDestroy() {
        if (live === this) live = null
        rec?.let { r -> if (alarm != null) store.save(r.copy(crashMs = System.currentTimeMillis(), crashed = false, alarm = alarm)) }
        audio?.stop()
        accel?.stop()
        ringer.stopNow()
        if (wakeLock.isHeld) wakeLock.release()
        scope.cancel()
        worker.close()
        super.onDestroy()
    }
}
