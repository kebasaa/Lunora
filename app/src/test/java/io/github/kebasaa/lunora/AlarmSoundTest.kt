package io.github.kebasaa.lunora

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.kebasaa.lunora.alarm.AlarmSound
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
        listOf(AlarmSound.PHONE_DEFAULT, "phone:content://media/internal/audio/media/1", "file:/gone.mp3", "builtin:99", AlarmSound.RANDOM, "nonsense").forEach {
            assertTrue(it, AlarmSound.sources(c, it).last() is AlarmSound.Source.Tone)
        }
    }

    @Test fun theChosenSoundComesFirst() {
        val uri = Uri.parse("content://media/internal/audio/media/1")
        assertEquals(AlarmSound.Source.Content(uri), AlarmSound.sources(c, AlarmSound.phone(uri)).first())
        assertEquals(AlarmSound.Source.Tone(3), AlarmSound.sources(c, AlarmSound.builtin(3)).first())
        val own = File(c.filesDir, "own.mp3").apply { writeText("x") }
        assertEquals(AlarmSound.Source.LocalFile(own), AlarmSound.sources(c, "file:${own.path}").first())
    }
}
