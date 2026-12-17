package io.github.kebasaa.lunora.core.programme

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Sleep-programme content packs (08 §8, Lunora): JSON plus media files, structured as
 * collections → programmes → modules. The only lock is the optional "complete in order".
 *
 * ```
 * pack.json                 { "format": 1, "id": ..., "title": ..., "licence": ..., "collections": [...] }
 * media/<file>              audio/video referenced by modules as "media/<file>"; "builtin:<NOISE>" uses Lunora's own sounds
 * ```
 */
@Serializable
data class Pack(
    val format: Int = 1,
    val id: String,
    val title: String,
    val author: String = "",
    val licence: String = "",
    val language: String = "en",
    val collections: List<Collection>,
)

@Serializable
data class Collection(val id: String, val title: String, val description: String = "", val programmes: List<Programme>)

@Serializable
data class Programme(val id: String, val title: String, val description: String = "", val modules: List<Module>)

@Serializable
enum class ModuleType {
    @SerialName("text") TEXT,
    @SerialName("audio") AUDIO,
    @SerialName("audioGroup") AUDIO_GROUP,
    @SerialName("video") VIDEO,
    @SerialName("question") QUESTION,
}

@Serializable
data class Module(
    val id: String,
    val type: ModuleType,
    val title: String,
    /** Text body (paragraphs separated by blank lines). For questions: the question. */
    val body: String = "",
    /** Media paths: "media/<file>" inside the pack, or "builtin:<NOISE>". */
    val media: List<String> = emptyList(),
    /** Answers for a question module; any answer completes it. */
    val options: List<String> = emptyList(),
    val minutes: Int? = null,
)

object Programmes {
    const val FORMAT = 1
    private val json = Json { ignoreUnknownKeys = true }

    /** Parses and validates a pack; throws [IllegalArgumentException] with a readable reason. */
    fun parse(text: String): Pack {
        val p = runCatching { json.decodeFromString<Pack>(text) }.getOrElse { throw IllegalArgumentException("Not a programme pack: ${it.message}") }
        validate(p).firstOrNull()?.let { throw IllegalArgumentException(it) }
        return p
    }

    fun validate(p: Pack): List<String> = buildList {
        if (p.format > FORMAT) add("Pack format ${p.format} is newer than this app supports ($FORMAT).")
        if (!p.id.matches(Regex("[a-z0-9][a-z0-9._-]{0,63}"))) add("Pack id must be lower-case letters, digits, '.', '_' or '-'.")
        val programmes = p.collections.flatMap { it.programmes }
        if (programmes.isEmpty()) add("The pack has no programmes.")
        programmes.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { add("Programme id '$it' is used twice.") }
        for (pr in programmes) {
            if (pr.modules.isEmpty()) add("Programme '${pr.id}' has no modules.")
            pr.modules.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { add("Module id '$it' is used twice in '${pr.id}'.") }
            for (m in pr.modules) {
                m.media.forEach { path ->
                    val ok = path.startsWith("builtin:") ||
                        (path.startsWith("media/") && ".." !in path.split('/') && !path.contains('\\') && path.length > 6)
                    if (!ok) add("Module '${m.id}': media path '$path' must be media/<file> or builtin:<name>.")
                }
                when (m.type) {
                    ModuleType.TEXT -> if (m.body.isBlank()) add("Text module '${m.id}' is empty.")
                    ModuleType.AUDIO, ModuleType.VIDEO -> if (m.media.size != 1) add("Module '${m.id}' needs exactly one media file.")
                    ModuleType.AUDIO_GROUP -> if (m.media.isEmpty()) add("Audio group '${m.id}' has no media.")
                    ModuleType.QUESTION -> if (m.options.size < 2) add("Question '${m.id}' needs at least two answers.")
                }
            }
        }
    }
}

/** Progress through one programme. Completion is kept per module id. */
data class Progress(val completed: Set<String> = emptySet(), val answers: Map<String, String> = emptyMap()) {
    fun isUnlocked(p: Programme, moduleId: String, inOrder: Boolean): Boolean {
        if (!inOrder) return true
        val i = p.modules.indexOfFirst { it.id == moduleId }
        if (i < 0) return false
        return p.modules.take(i).all { it.id in completed }
    }

    /** The first module not yet done, or null when the programme is finished. */
    fun next(p: Programme): Module? = p.modules.firstOrNull { it.id !in completed }

    fun fraction(p: Programme): Double = if (p.modules.isEmpty()) 0.0 else p.modules.count { it.id in completed }.toDouble() / p.modules.size

    fun complete(p: Programme, moduleId: String, inOrder: Boolean, answer: String? = null): Progress {
        if (!isUnlocked(p, moduleId, inOrder)) return this
        return copy(completed = completed + moduleId, answers = if (answer != null) answers + (moduleId to answer) else answers)
    }

    fun reset() = Progress()
}
