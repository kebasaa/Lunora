package io.github.kebasaa.lunora.core.audio

/**
 * Maps YAMNet's 521 AudioSet scores to Lunora's [SoundClass] categories (03 §3.5 A).
 *
 * Groups are written by AudioSet display name and resolved against the class map shipped with the
 * model (`yamnet_class_map.csv`), so a renamed or missing class fails loudly instead of silently
 * scoring 0. Each category takes the maximum over its group.
 */
class YamnetMap(classNames: List<String>) {
    /** One entry of a category group: a single class, or an inclusive run of the class map (an AudioSet subtree). */
    sealed interface Selector {
        data class Name(val name: String) : Selector
        data class Span(val first: String, val last: String) : Selector
    }

    val size = classNames.size
    private val groups: Map<SoundClass, IntArray>
    private val otherPool: IntArray

    init {
        val index = HashMap<String, MutableList<Int>>()
        classNames.forEachIndexed { i, n -> index.getOrPut(n) { ArrayList() } += i }
        fun one(n: String): Int = index[n]?.singleOrNull()
            ?: throw IllegalArgumentException("YAMNet class \"$n\" is ${if (index[n] == null) "missing from" else "ambiguous in"} the class map")
        fun resolve(s: Selector): List<Int> = when (s) {
            is Selector.Name -> index[s.name] ?: throw IllegalArgumentException("YAMNet class \"${s.name}\" is missing from the class map")
            is Selector.Span -> {
                val a = one(s.first); val b = one(s.last)
                require(a <= b) { "YAMNet span ${s.first}..${s.last} is reversed" }
                (a..b).toList()
            }
        }
        groups = GROUPS.mapValues { (_, sel) -> sel.flatMap(::resolve).distinct().sorted().toIntArray() }
        val used = groups.values.flatMap { it.asList() }.toHashSet()
        val excluded = NOT_OTHER.flatMap(::resolve).toHashSet()
        otherPool = classNames.indices.filter { it !in used && it !in excluded }.toIntArray()
    }

    /** Class-map indices that feed [c] (empty for categories YAMNet does not produce). */
    fun indicesOf(c: SoundClass): IntArray = if (c == SoundClass.OTHER) otherPool.copyOf() else groups[c]?.copyOf() ?: IntArray(0)

    /**
     * Category scores for one YAMNet window. [scores] has one value per class-map entry.
     * OTHER is the maximum of the unmapped classes, only if it exceeds 0.5 and no category reached 0.5.
     */
    fun map(scores: FloatArray): Map<SoundClass, Double> {
        require(scores.size >= size) { "expected $size scores, got ${scores.size}" }
        val out = LinkedHashMap<SoundClass, Double>()
        var anyFired = false
        for ((c, idx) in groups) {
            var m = 0.0
            for (i in idx) if (scores[i] > m) m = scores[i].toDouble()
            out[c] = m
            if (m >= 0.5) anyFired = true
        }
        var rest = 0.0
        for (i in otherPool) if (scores[i] > rest) rest = scores[i].toDouble()
        out[SoundClass.OTHER] = if (rest > 0.5 && !anyFired) rest else 0.0
        return out
    }

    companion object {
        private fun n(vararg names: String) = names.map { Selector.Name(it) }

        /** 03 §3.5 A, by AudioSet display name. SLEEP_TALKING is derived from TALKING downstream (night state, < 10 s). */
        val GROUPS: Map<SoundClass, List<Selector>> = linkedMapOf(
            SoundClass.SNORING to n("Snoring", "Snort"),
            SoundClass.COUGHING to n("Cough"),
            SoundClass.TALKING to n("Speech", "Conversation", "Narration, monologue", "Whispering"),
            SoundClass.BABY to n("Baby cry, infant cry", "Crying, sobbing", "Whimper"),
            SoundClass.BREATHING to n("Breathing", "Gasp", "Wheeze", "Pant"),
            SoundClass.SNEEZING to n("Sneeze"),
            SoundClass.THROAT_CLEARING to n("Throat clearing"),
            SoundClass.ELECTRIC to n("Hum", "Mains hum", "Static", "Buzz"),
            // "Group max": the whole Music subtree, which is contiguous in the class map.
            SoundClass.MUSIC to listOf(Selector.Span("Music", "Scary music")),
            SoundClass.ANIMALS to listOf(
                Selector.Span("Dog", "Whimper (dog)"),
                Selector.Span("Cat", "Caterwaul"),
                Selector.Span("Bird", "Bird flight, flapping wings"),
            ),
            SoundClass.TRAFFIC to n("Vehicle", "Car", "Traffic noise, roadway noise"),
            SoundClass.WATER_WIND to n("Water", "Rain", "Wind"),
            SoundClass.DIGESTIVE to n("Stomach rumble", "Burping, eructation", "Fart"),
            SoundClass.MOVEMENT to n("Rustle"),
        )

        /**
         * Kept out of OTHER: they describe the room or the recording rather than a sound event, and
         * "Silence" or "Inside, small room" would otherwise fire for most of a quiet night.
         */
        val NOT_OTHER: List<Selector> = n(
            "Silence", "Inside, small room", "Inside, large room or hall", "Inside, public space",
            "Outside, urban or manmade", "Outside, rural or natural", "Reverberation", "Echo",
            "Field recording", "Environmental noise", "Noise",
        )

        /**
         * Parses the class map CSV (`index,mid,display_name`, display names may be quoted).
         * Returns display names ordered by index.
         */
        fun parseClassMap(csv: String): List<String> {
            val rows = csv.lineSequence().filter { it.isNotBlank() }.toList()
            require(rows.isNotEmpty() && rows[0].trim() == "index,mid,display_name") { "not a YAMNet class map" }
            return rows.drop(1).mapIndexed { i, line ->
                val f = splitCsv(line)
                require(f.size == 3 && f[0].toInt() == i) { "bad class map row ${i + 1}: $line" }
                f[2]
            }
        }

        private fun splitCsv(line: String): List<String> {
            val out = ArrayList<String>()
            val sb = StringBuilder()
            var q = false
            var i = 0
            while (i < line.length) {
                val ch = line[i]
                when {
                    q && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                    ch == '"' -> q = !q
                    ch == ',' && !q -> { out += sb.toString(); sb.clear() }
                    else -> sb.append(ch)
                }
                i++
            }
            out += sb.toString().trimEnd('\r')
            return out
        }
    }
}
