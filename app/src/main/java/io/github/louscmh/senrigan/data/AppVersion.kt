package io.github.louscmh.senrigan.data

/**
 * Version names as Senrigan uses them ("1.0.0", "1.0.0-beta", "v1.2.10-beta.2"), ordered the
 * way semantic versioning orders them: numbers part by part (1.0.10 is newer than 1.0.9), and a
 * version with a suffix comes before the same version without one (1.0.0-beta < 1.0.0).
 * Suffixes compare dot by dot: numbers as numbers, words alphabetically, a number before a word,
 * and a shorter suffix first when the rest is equal (beta < beta.2 < beta.10 < rc).
 */
object AppVersion {
    class Parsed(val numbers: List<Int>, val suffix: List<String>)

    /** Null for anything that isn't a version name (a tag like "latest", an empty string). */
    fun parse(name: String): Parsed? {
        val text = name.trim().removePrefix("v").removePrefix("V").substringBefore('+') // +build info doesn't count
        val core = text.substringBefore('-')
        val suffix = if ('-' in text) text.substringAfter('-') else null
        val numbers = core.split('.').map { part -> part.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull() ?: return null }
        if (numbers.size > 4) return null
        val ids = suffix?.split('.')?.also { ids -> if (ids.any { it.isEmpty() }) return null }.orEmpty()
        return Parsed(numbers, ids)
    }

    /** Negative, zero or positive as [a] is older than, the same as or newer than [b]; null if either isn't a version. */
    fun compare(a: String, b: String): Int? {
        val x = parse(a) ?: return null
        val y = parse(b) ?: return null
        for (i in 0 until maxOf(x.numbers.size, y.numbers.size)) {
            val c = x.numbers.getOrElse(i) { 0 }.compareTo(y.numbers.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        if (x.suffix.isEmpty() || y.suffix.isEmpty()) return y.suffix.size.coerceAtMost(1) - x.suffix.size.coerceAtMost(1)
        for (i in 0 until minOf(x.suffix.size, y.suffix.size)) {
            val c = compareIds(x.suffix[i], y.suffix[i])
            if (c != 0) return c
        }
        return x.suffix.size.compareTo(y.suffix.size)
    }

    /** A version with a suffix ("1.0.0-beta.2") is a pre-release; false for anything else. */
    fun isPreRelease(name: String): Boolean = parse(name)?.suffix?.isNotEmpty() == true

    /** Whether [candidate] is newer than [installed]; false when either isn't a version. */
    fun isNewer(candidate: String, installed: String): Boolean = (compare(candidate, installed) ?: 0) > 0

    private fun compareIds(a: String, b: String): Int {
        val m = a.toLongOrNull()
        val n = b.toLongOrNull()
        return when {
            m != null && n != null -> m.compareTo(n)
            m != null -> -1
            n != null -> 1
            else -> a.compareTo(b)
        }
    }
}
