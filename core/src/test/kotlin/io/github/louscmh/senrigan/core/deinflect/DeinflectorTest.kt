package io.github.louscmh.senrigan.core.deinflect

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class DeinflectorTest {
    private val d = Deinflector.japanese

    private fun chainsTo(source: String, target: String, pos: String): List<List<String>> {
        val posFlags = d.partOfSpeechFlags(pos)
        return d.deinflect(source)
            .filter { it.text == target && Deinflector.conditionsMatch(it.conditions, posFlags) }
            .map { it.trace }
    }

    @Test
    fun `loads all exported Yomitan rules`() {
        assertEquals(928, d.ruleCount)
    }

    @Test
    fun `source text is always the first candidate`() {
        val first = d.deinflect("食べる").first()
        assertEquals("食べる", first.text)
        assertEquals(0, first.conditions)
        assertEquals(emptyList<String>(), first.trace)
    }

    @Test
    fun `deep chain - causative passive negative past`() {
        assertEquals(
            listOf(listOf("causative", "potential or passive", "negative", "-た")),
            chainsTo("食べさせられなかった", "食べる", "v1"),
        )
    }

    @Test
    fun `iku irregular te-form with chau contraction`() {
        assertEquals(listOf(listOf("-ちゃう", "-た")), chainsTo("行っちゃった", "行く", "v5"))
    }

    @Test
    fun `progressive polite`() {
        assertEquals(listOf(listOf("-て", "-いる", "-ます")), chainsTo("勉強しています", "勉強する", "vs"))
    }

    @ParameterizedTest(name = "{0} -> {1} ({2})")
    @CsvSource(
        "食べた, 食べる, v1, -た",
        "高くない, 高い, adj-i, negative",
        "来なかった, 来る, vk, negative|-た",
        "した, する, vs, -た",
        "読んでいた, 読む, v5, -て|-いる|-た",
        "見せられる, 見せる, v1, potential or passive",
    )
    fun `common inflections`(source: String, target: String, pos: String, chain: String) {
        assertTrue(chain.split('|') in chainsTo(source, target, pos)) { "chains: ${chainsTo(source, target, pos)}" }
    }

    @Test
    fun `part of speech filters out impossible readings`() {
        // 見せられる → 見せる is also reachable as a godan passive (見す-style), but not for a v1 entry.
        val godan = d.deinflect("見せられる").filter { it.text == "見せる" && it.trace == listOf("passive") }
        assertTrue(godan.isNotEmpty())
        assertTrue(godan.none { Deinflector.conditionsMatch(it.conditions, d.partOfSpeechFlags("v1")) })
    }

    @Test
    fun `parts of speech ignore non-dictionary-form and unknown tags`() {
        assertEquals(d.partOfSpeechFlags("v1"), d.partOfSpeechFlags("v1 vt"))
        assertEquals(0, d.partOfSpeechFlags("n"))
        assertEquals(0, d.partOfSpeechFlags(""))
    }
}
