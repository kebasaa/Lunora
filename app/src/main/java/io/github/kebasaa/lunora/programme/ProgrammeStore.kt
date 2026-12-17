package io.github.kebasaa.lunora.programme

import android.content.Context
import io.github.kebasaa.lunora.core.programme.Module
import io.github.kebasaa.lunora.core.programme.Pack
import io.github.kebasaa.lunora.core.programme.Programmes
import io.github.kebasaa.lunora.core.programme.Progress
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Bundled and user-added programme packs, and progress per programme (08 §8, Lunora). */
class ProgrammeStore(private val c: Context) {
    data class Loaded(val pack: Pack, val dir: File?, val bundled: Boolean)

    private val prefs = c.getSharedPreferences("programmes", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val userRoot get() = File(c.filesDir, "programmes")

    fun packs(): List<Loaded> {
        val bundled = c.assets.list("programmes").orEmpty().mapNotNull { d ->
            runCatching { Loaded(Programmes.parse(c.assets.open("programmes/$d/pack.json").bufferedReader().readText()), null, true) }.getOrNull()
        }
        val user = userRoot.listFiles().orEmpty().sortedBy { it.name }.mapNotNull { d ->
            runCatching { Loaded(Programmes.parse(File(d, "pack.json").readText()), d, false) }.getOrNull()
        }
        return bundled + user.filter { u -> bundled.none { it.pack.id == u.pack.id } }
    }

    /** Sleep-aid key for a module's media path. */
    fun mediaKey(l: Loaded, path: String): String? = when {
        path.startsWith("builtin:") -> "gen:" + path.removePrefix("builtin:").uppercase()
        l.dir != null -> File(l.dir, path).takeIf { it.canonicalPath.startsWith(l.dir.canonicalPath + File.separator) && it.exists() }?.let { "file:${it.absolutePath}" }
        else -> null // media inside bundled packs would need copying out of assets; the sample uses built-in sounds only
    }

    /** Adds a pack from a zip (pack.json + media/...). Returns the pack's title. */
    fun import(input: InputStream): String {
        val tmp = File(c.cacheDir, "pack-import").apply { deleteRecursively(); mkdirs() }
        var total = 0L
        ZipInputStream(input).use { z ->
            generateSequence { z.nextEntry }.forEach { e ->
                val out = File(tmp, e.name)
                require(out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) { "Unsafe path in archive: ${e.name}" }
                if (e.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { o -> total += z.copyTo(o) }
                    require(total < 500L * 1024 * 1024) { "Pack is larger than 500 MB." }
                }
            }
        }
        val pack = Programmes.parse(File(tmp, "pack.json").takeIf { it.exists() }?.readText() ?: throw IllegalArgumentException("pack.json is missing."))
        val dest = File(userRoot, pack.id)
        dest.deleteRecursively(); userRoot.mkdirs()
        require(tmp.renameTo(dest)) { "Couldn't store the pack." }
        return pack.title
    }

    fun remove(l: Loaded) { l.dir?.deleteRecursively() }

    @Serializable private data class Stored(val completed: Set<String> = emptySet(), val answers: Map<String, String> = emptyMap())

    fun progress(packId: String, programmeId: String): Progress =
        prefs.getString("$packId/$programmeId", null)?.let { runCatching { json.decodeFromString<Stored>(it) }.getOrNull() }
            ?.let { Progress(it.completed, it.answers) } ?: Progress()

    fun save(packId: String, programmeId: String, p: Progress) =
        prefs.edit().putString("$packId/$programmeId", json.encodeToString(Stored.serializer(), Stored(p.completed, p.answers))).apply()

    var inOrder: Boolean
        get() = prefs.getBoolean("inOrder", true)
        set(v) = prefs.edit().putBoolean("inOrder", v).apply()

    companion object {
        fun paragraphs(m: Module) = m.body.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }
    }
}
