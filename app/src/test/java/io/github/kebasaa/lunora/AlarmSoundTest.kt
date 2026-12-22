package io.github.kebasaa.lunora

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.kebasaa.lunora.alarm.AlarmSound
import io.github.kebasaa.lunora.core.sound.Synth
import io.github.kebasaa.lunora.data.FadeIn
import io.github.kebasaa.lunora.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AlarmSoundTest {
    private val c: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun thePhoneDefaultIsUsedUntilASoundIsChosen() {
        assertEquals(AlarmSound.PHONE_DEFAULT, Settings(c).alarmSound)
        assertEquals(FadeIn.STANDARD, Settings(c).fadeIn)
        assertEquals(60_000L, FadeIn.STANDARD.ms)
    }

    @Test fun everySoundEndsWithAToneThatCannotBeMissing() {
        listOf(AlarmSound.PHONE_DEFAULT, "phone:content://media/internal/audio/media/1", "file:/gone.mp3", "builtin:3", "tone:gone", "nonsense").forEach {
            assertTrue(it, AlarmSound.sources(c, it).last() is AlarmSound.Source.Tone)
        }
    }

    @Test fun aRemovedLunoraToneBecomesThePhoneDefault() {
        val s = Settings(c)
        listOf("builtin:0", "builtin:7", "random", "tone:gone").forEach { s.alarmSound = it; assertEquals(AlarmSound.PHONE_DEFAULT, s.alarmSound) }
        listOf(AlarmSound.tone(Synth.Tone.DAYBREAK), "phone:content://x", "file:/own.mp3").forEach { s.alarmSound = it; assertEquals(it, s.alarmSound) }
    }

    @Test fun theChosenSoundComesFirst() {
        val uri = Uri.parse("content://media/internal/audio/media/1")
        assertEquals(AlarmSound.Source.Content(uri), AlarmSound.sources(c, AlarmSound.phone(uri)).first())
        Synth.Tone.entries.forEach { assertEquals(AlarmSound.Source.Tone(it), AlarmSound.sources(c, AlarmSound.tone(it)).first()) }
        val own = File(c.filesDir, "own.mp3").apply { writeText("x") }
        assertEquals(AlarmSound.Source.LocalFile(own), AlarmSound.sources(c, "file:${own.path}").first())
    }
}
