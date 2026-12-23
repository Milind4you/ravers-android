package com.ravers.app.features.planner

/**
 * Turns a reply into the sounds Rave Bunny's own voice speaks. The words come from `assets/bunny/bunny_words.bin`
 * (hexgrad/misaki, Apache 2.0); names that are not in it are read by simple letter rules. The iPhone app has the same
 * file and the same rules (`BunnyWords.swift`), and `bunny_speech.tsv` in both test folders keeps them equal.
 *
 * @param list sorted lines of "word, tab, sounds" in UTF-8, searched in place because it has 170,000 words.
 */
internal class BunnyWords(private val list: ByteArray) {

    /** The sounds of [text], or an empty string when there is nothing it can read. */
    fun sounds(text: String): String {
        val tokens = TOKEN.findAll(spoken(text)).map { it.value }.toList()
        val out = StringBuilder()
        tokens.forEachIndexed { i, t ->
            if (t[0] in STOPS) {
                while (out.endsWith(" ")) out.setLength(out.length - 1)
                out.append(t).append(' ')
                return@forEachIndexed
            }
            var p = word(t)
            val next = tokens.getOrNull(i + 1)?.takeIf { it[0] !in STOPS }?.let(::word).orEmpty()
            if (next.trimStart('ˈ', 'ˌ').firstOrNull()?.let { it in VOWELS } == true) when (t.lowercase()) {
                "the" -> p = "ði"
                "to" -> p = "tʊ"
            }
            if (p.isNotEmpty()) out.append(p).append(' ')
        }
        return out.toString().trim()
    }

    /** Dates, prices and times written out the way people say them. */
    private fun spoken(text: String): String {
        var t = text.replace('’', '\'').replace("&", " and ").replace("%", " percent").replace("+", " plus ").replace('·', ',')
        t = t.replace(Regex("(?<=[0-9]),(?=[0-9])"), "")
        t = t.replace(Regex("₹\\s*([0-9]{1,9})(?![0-9])")) { m -> number(m.groupValues[1].toInt()) + if (m.groupValues[1] == "1") " rupee" else " rupees" }
        t = t.replace(Regex("\\b([0-9]{1,2}):([0-9]{2})\\b")) { m ->
            val minutes = m.groupValues[2]
            number(m.groupValues[1].toInt()) + when {
                minutes == "00" -> ""
                minutes[0] == '0' -> " oh " + number(minutes.toInt())
                else -> " " + number(minutes.toInt())
            }
        }
        t = t.replace(Regex("\\b112\\b"), "one one two")
        t = t.replace(Regex("[0-9]+")) { m -> " " + (if (m.value.length < 10) number(m.value.toInt()) else m.value.map { ONES[it - '0'] }.joinToString(" ")) + " " }
        // "Wed, 23 Dec": the day and month in full, with no pause between them.
        t = t.replace(Regex("\\b(Mon|Tue|Wed|Thu|Fri|Sat|Sun),"), "$1")
        return t.replace(Regex("\\b(Mon|Tue|Wed|Thu|Fri|Sat|Sun|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)\\b")) { FULL.getValue(it.value) }
    }

    private fun word(raw: String): String {
        val w = raw.lowercase().trim('\'')
        if (w.isEmpty()) return ""
        if (raw == "AM") return "ˌAˈɛm"
        find(w)?.let { return it }
        if (w.length == 1 || raw == raw.uppercase() && w.length <= 3 || w.none { it in "aeiouy" }) return w.mapNotNull { LETTERS[it] }.joinToString("")
        if (w.endsWith("'s")) return plural(word(raw.dropLast(2)))
        if (w.length > 3 && w.endsWith("es") && w[w.length - 3] in "sxzh") find(w.dropLast(2))?.let { return plural(it) }
        if (w.length > 3 && w.endsWith("s")) find(w.dropLast(1))?.let { return plural(it) }
        if (w.length > 4 && w.endsWith("ed")) listOf(w.dropLast(2), w.dropLast(1), w.dropLast(3)).firstNotNullOfOrNull(::find)?.let {
            return it + when (it.last()) { in "td" -> "ᵻd"; in "pkfθʃsʧ" -> "t"; else -> "d" }
        }
        if (w.length > 5 && w.endsWith("ing")) listOf(w.dropLast(3), w.dropLast(3) + "e", w.dropLast(4)).firstNotNullOfOrNull(::find)?.let { return it + "ɪŋ" }
        for (i in w.length - 3 - 1 downTo 3) {
            val a = find(w.take(i)) ?: continue
            val b = find(w.drop(i)) ?: continue
            return a + b.replace('ˈ', 'ˌ')
        }
        return byLetters(w)
    }

    private fun plural(p: String) = p + when (p.lastOrNull() ?: ' ') { in "szʃʒʧʤ" -> "ᵻz"; in "ptkfθ" -> "s"; else -> "z" }

    /** A name the list does not have: Kohra, Anyasa. */
    private fun byLetters(name: String): String {
        val w = if (name.length > 3 && name.endsWith("e") && name[name.length - 2] !in "aeiou") name.dropLast(1) else name
        val out = StringBuilder()
        var i = 0
        while (i < w.length) {
            if (i > 0 && w[i] == w[i - 1] && w[i] !in "aeiou") { i++; continue }
            if (i == w.length - 1 && w.length > 1 && w[i] in "aiyu") {
                out.append(when (w[i]) { 'a' -> "ə"; 'u' -> "u"; else -> "i" })
                break
            }
            val rule = RULES.firstOrNull { w.startsWith(it.first, i) }
            if (rule == null) { i++; continue }
            out.append(rule.second)
            i += rule.first.length
        }
        val vowel = out.indexOfFirst { it in VOWELS }
        return if (vowel < 0) out.toString() else out.insert(vowel, 'ˈ').toString()
    }

    /** Binary search over the lines of [list]. */
    private fun find(word: String): String? {
        val key = word.toByteArray()
        var low = 0
        var high = list.size
        while (low < high) {
            var start = (low + high) / 2
            while (start > low && list[start - 1] != NEWLINE) start--
            var tab = start
            while (list[tab] != TAB) tab++
            var end = tab
            while (end < list.size && list[end] != NEWLINE) end++
            val order = compare(key, start, tab)
            when {
                order == 0 -> return String(list, tab + 1, end - tab - 1, Charsets.UTF_8)
                order < 0 -> high = start
                else -> low = end + 1
            }
        }
        return null
    }

    private fun compare(key: ByteArray, start: Int, end: Int): Int {
        for (i in 0 until minOf(key.size, end - start)) (key[i] - list[start + i]).let { if (it != 0) return it }
        return key.size - (end - start)
    }

    companion object {
        /** Sentences short enough to speak one by one, so the first is heard while the rest are being made. */
        fun sentences(sounds: String): List<String> {
            val out = mutableListOf<String>()
            for (s in sounds.split(Regex("(?<=[.!?]) "))) {
                if (s.isBlank()) continue
                // Very short ones sound better with their neighbour.
                if (out.isNotEmpty() && (out.last().length < 30 || s.length < 30) && out.last().length + s.length < MAX) out[out.lastIndex] += " $s" else out += s
            }
            return out.flatMap { s ->
                if (s.length <= MAX) return@flatMap listOf(s)
                val parts = mutableListOf("")
                for (w in s.split(' ')) if (parts.last().length + w.length < MAX) parts[parts.lastIndex] = "${parts.last()} $w".trim() else parts += w.take(MAX)
                parts
            }
        }

        /** The numbers the voice file uses for each sound. */
        fun ids(sounds: String): LongArray = longArrayOf(0) + sounds.mapNotNull { c -> SOUNDS.indexOf(c).takeIf { it >= 0 }?.let { SOUND_IDS[it].toLong() } } + 0L

        fun number(n: Int): String = when {
            n < 20 -> ONES[n]
            n < 100 -> TENS[n / 10] + if (n % 10 > 0) " " + ONES[n % 10] else ""
            else -> {
                val (size, name) = SIZES.first { n >= it.first }
                number(n / size) + " " + name + if (n % size > 0) " " + number(n % size) else ""
            }
        }

        private const val MAX = 300
        private const val NEWLINE = '\n'.code.toByte()
        private const val TAB = '\t'.code.toByte()
        private const val STOPS = ".,!?;:"
        private const val VOWELS = "AIOQWYaeiouæɑɐɔəɚɛɜɪʊʌᵻ"
        private val TOKEN = Regex("[A-Za-z']+|[.,!?;:]")
        private val SIZES = listOf(10_000_000 to "crore", 100_000 to "lakh", 1000 to "thousand", 100 to "hundred")
        private val ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(' ')
        private val TENS = "_ _ twenty thirty forty fifty sixty seventy eighty ninety".split(' ')
        private val FULL = ("Mon Monday Tue Tuesday Wed Wednesday Thu Thursday Fri Friday Sat Saturday Sun Sunday Jan January Feb February Mar March Apr April " +
            "Jun June Jul July Aug August Sep September Sept September Oct October Nov November Dec December").split(' ').chunked(2).associate { it[0] to it[1] }
        private val LETTERS = ('a'..'z').zip("ˈA bˈi sˈi dˈi ˈi ˈɛf ʤˈi ˈAʧ ˈI ʤˈA kˈA ˈɛl ˈɛm ˈɛn ˈO pˈi kjˈu ˈɑɹ ˈɛs tˈi jˈu vˈi dˈʌbᵊlju ˈɛks wˈI zˈi".split(' ')).toMap()
        private val RULES = "tion=ʃən sch=ʃ tch=ʧ igh=I sh=ʃ ch=ʧ ph=f th=θ dh=d bh=b kh=k gh=ɡ jh=ʤ ck=k qu=kw ng=ŋ aa=ɑ ee=i oo=u ai=I ay=A au=W ou=u ow=O ea=i ei=A ey=A oa=O oy=Y oi=Y ie=i ar=ɑɹ er=əɹ ir=ɪɹ or=ɔɹ ur=ɜɹ a=ɑ b=b c=k d=d e=ɛ f=f g=ɡ h=h i=ɪ j=ʤ k=k l=l m=m n=n o=O p=p q=k r=ɹ s=s t=t u=ʊ v=v w=w x=ks y=j z=z".split(' ').map { it.substringBefore('=') to it.substringAfter('=') }
        private const val SOUNDS = ";:,.!? AIOSTWYᵊabcdefhijklmnopqrstuvwxyzɑɐæɔðʤəɛɜɡɪŋθɹɾʃʧʊʌʒʔˈˌᵻ"
        private val SOUND_IDS = intArrayOf(1, 2, 3, 4, 5, 6, 16, 24, 25, 31, 35, 36, 39, 41, 42, 43, 44, 45, 46, 47, 48, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 72, 76, 81, 82, 83, 86, 87, 92, 102, 112, 119, 123, 125, 131, 133, 135, 138, 147, 148, 156, 157, 177)
    }
}
