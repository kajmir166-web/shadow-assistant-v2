package com.shadow.assistant.actions

/** Small, dependency-free fuzzy matching used for contact names and app labels (Bengali + Latin). */
object Fuzzy {
    private val punct = Regex("""[\p{P}\p{S}]+""")
    private val spaces = Regex("""\s+""")

    private val zeroWidth = Regex("[\u200B\u200C\u200D\uFEFF]")

    /** NFC + no zero-width joiners, so the same Bengali word typed on different keyboards compares equal. */
    fun norm(s: String): String {
        val n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC)
        return spaces.replace(punct.replace(zeroWidth.replace(n, "").lowercase().trim(), " "), " ").trim()
    }

    fun lev(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    fun sim(a: String, b: String): Double {
        val m = maxOf(a.length, b.length)
        return if (m == 0) 1.0 else 1.0 - lev(a, b).toDouble() / m
    }

    // ---- cross-script matching: "হাসিব" ~ "Hasib", "আসিফ" ~ "Asif", "নিরব" ~ "Nirob", "ইউটিউব" ~ "YouTube" ----
    private val bnConsonants: Map<Char, String> = linkedMapOf<Char, String>().apply {
    put('ক', "K")
    put('খ', "K")
    put('গ', "G")
    put('ঘ', "G")
    put('ঙ', "N")
    put('চ', "C")
    put('ছ', "C")
    put('জ', "J")
    put('ঝ', "J")
    put('ঞ', "N")
    put('ট', "T")
    put('ঠ', "T")
    put('ড', "D")
    put('ঢ', "D")
    put('ণ', "N")
    put('ত', "T")
    put('থ', "T")
    put('দ', "D")
    put('ধ', "D")
    put('ন', "N")
    put('প', "P")
    put('ফ', "F")
    put('ব', "B")
    put('ভ', "B")
    put('ম', "M")
    put('য', "J")
    put('র', "R")
    put('ল', "L")
    put('শ', "S")
    put('ষ', "S")
    put('স', "S")
    put('হ', "H")
    put('ৎ', "T")
    put('ং', "N")
    put('ঃ', "H")
}
    private val digraphs = listOf("sh" to "s", "ch" to "c", "kh" to "k", "gh" to "g", "bh" to "b", "dh" to "d",
        "th" to "t", "jh" to "j", "ph" to "f", "ng" to "n", "ck" to "k", "q" to "k", "x" to "ks", "z" to "j", "v" to "b", "w" to "")

    fun hasBengali(s: String) = s.any { it in '\u0980'..'\u09FF' }

    /** Consonant-only phonetic skeleton shared by Bengali and Latin spellings (vowels are unreliable across scripts). */
    fun skeleton(s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            if (ch in '\u0980'..'\u09FF') bnConsonants[ch]?.let { sb.append(it) }
            else if (ch.isLetter()) sb.append(ch.lowercaseChar())
        }
        var r = sb.toString()
        for ((a, b) in digraphs) r = r.replace(a, b)
        return r.lowercase().filterNot { it in "aeiouy" }
    }

    private fun crossScript(q: String, c: String): Int {
        if (!hasBengali(q) && !hasBengali(c)) return 0
        val sq = skeleton(q)
        if (sq.length < 2) return 0
        val sc = skeleton(c)
        if (sc == sq) return 82
        val words = c.split(Regex("""\s+""")).map { skeleton(it) }
        if (words.any { it == sq }) return 80
        if (sq.length >= 3 && words.any { it.length >= 3 && sim(sq, it) >= 0.8 }) return 66
        return 0
    }

    /** 0..100. Under ~60 should be treated as "no match". */
    fun score(query: String, candidate: String): Int = maxOf(scoreSameScript(query, candidate), crossScript(query, candidate))

    private fun scoreSameScript(query: String, candidate: String): Int {
        val q = norm(query)
        val c = norm(candidate)
        if (q.isEmpty() || c.isEmpty()) return 0
        if (q == c) return 100
        if (c.startsWith(q)) return 92
        val cw = c.split(' ')
        if (cw.any { it.startsWith(q) }) return 85
        if (q.length >= 3 && c.contains(q)) return 72
        val qw = q.split(' ')
        var total = 0.0
        for (t in qw) {
            val best = cw.maxOf { w -> if (t.length >= 2 && w.startsWith(t)) 0.95 else sim(t, w) }
            if (best < 0.72) return 0
            total += best
        }
        return (45 + total / qw.size * 40).toInt()
    }

    /** Bengali case suffixes that speech recognition glues onto names: রহিমকে, রহিমের, রহিমরে ... */
    fun bengaliVariants(q: String): List<String> {
        val out = linkedSetOf(q)
        for (suffix in listOf("কে", "রে", "েরে", "ের", "র", "ে", "এর", "-কে")) {
            if (q.length > suffix.length + 1 && q.endsWith(suffix)) out += q.removeSuffix(suffix)
        }
        return out.toList()
    }

    fun toLatinDigits(s: String): String = buildString {
        for (ch in s) append(if (ch in '\u09E6'..'\u09EF') ('0' + (ch - '\u09E6')) else ch)
    }
}
