package io.github.kebasaa.lunora

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.kebasaa.lunora.data.Exporter
import io.github.kebasaa.lunora.data.LunoraDb
import io.github.kebasaa.lunora.data.Settings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImportTest {
    private val c: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: LunoraDb
    private lateinit var exporter: Exporter

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(c, LunoraDb::class.java).allowMainThreadQueries().build()
        exporter = Exporter(c, db, Settings(c))
    }

    @After fun close() = db.close()

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            files.forEach { (name, text) -> z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    /** Up to 0.2, Lunora could read steps from Health Connect. Such nights must still come in, steps included. */
    @Test fun oldExportWithHealthConnectFields() {
        val night = """{"id":"old-night-1","startMs":1700000000000,"endMs":1700028800000,"timeZone":"Europe/Zurich","state":"stopped",""" +
            """"healthConnectId":"old-night-1","metrics":{"timeInBed":28800,"timeAsleep":27000,"steps":8421},"stages":[],"events":[]}"""
        val bytes = zip("manifest.json" to """{"format":"lunora-export","formatVersion":1,"appVersion":"0.2.0"}""", "sessions.jsonl" to night + "\n")
        runBlocking {
            assertEquals(Exporter.ImportResult(1, 0), exporter.importArchive(bytes.inputStream(), replace = false))
            val s = db.sessions().get("old-night-1")!!
            assertEquals(8421, s.steps)
            assertEquals(27_000, s.timeAsleep)
            val again = ByteArrayOutputStream()
            exporter.exportArchive(again, includeAudio = false)
            db.sessions().deleteAll()
            assertEquals(Exporter.ImportResult(1, 0), exporter.importArchive(again.toByteArray().inputStream(), replace = false))
            assertEquals(8421, db.sessions().get("old-night-1")!!.steps)
        }
    }

    /**
     * The invented nights for the screenshots, made by tools/make_demo_nights.py. The file isn't in the repository: CI makes
     * it before the tests, elsewhere this test is skipped without it. Unit tests run in the folder of the module.
     */
    @Test fun demoNights() {
        val file = File("../docs/play-store/demo-nights.zip")
        assumeTrue("${file.absolutePath} is missing", file.exists())
        runBlocking {
            val r = file.inputStream().use { exporter.importArchive(it, replace = false) }
            assertEquals(0, r.skipped)
            val nights = db.sessions().allStopped()
            assertEquals(r.imported, nights.size)
            assertTrue(nights.size >= 28)
            nights.forEach { assertTrue(it.id, it.id.startsWith("demo-") && db.sessions().segments(it.id).isNotEmpty()) }
        }
    }
}
