package io.github.louscmh.senrigan.ocr

import io.github.louscmh.senrigan.cli.JdbcSqlDriver
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.anki.DefinitionHtml
import io.github.louscmh.senrigan.core.lookup.TermLookup
import io.github.louscmh.senrigan.core.present.EntryPresenter
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Smoke test of the glossary parser and entry presenter on the real dictionaries (the same
 * database the fixture tap tests use; skipped without it). Real Jitendex/JMdict content can't be
 * committed as fixtures, so this checks the parser's output shape over many common words.
 */
class RealGlossaryTest {
    private val words = """
        行く 食べる 見る 学校 先生 綺麗 静か 早く ありがとう 参謀 拝見 戦う 名誉毀損 訴える 言いがかり ただ よ
        として 吟 偉大 認める 献じる 報酬 様になる 千里眼 鬼神 調伏 改心 従う 公開 実験 騒動 学者 能力 遠隔 未来
        出来事 感知 神 道教 名 持つ 遠い 場所 起きる 次 スキップ 立花 一部 共に 巻き起こす 論争 知る 明治 時代 日本
        長い 上手 下手 大丈夫
    """.trim().split(Regex("\\s+"))

    @Test
    fun `every real entry parses into senses with readable glosses`() {
        val file = File(System.getProperty("senrigan.dictsDb").orEmpty())
        assumeTrue(file.isFile, "no dictionary database at $file")
        JdbcSqlDriver.file(file).use { db ->
            val store = SqlDictionaryStore(db)
            val lookup = TermLookup(store)
            val presenter = EntryPresenter(store)
            var senses = 0
            var examples = 0
            var keywordExamples = 0
            for (word in words) {
                val groups = lookup.lookup(word).groups
                assertTrue(groups.isNotEmpty(), "no lookup result for $word")
                for (group in groups) {
                    val entry = presenter.present(group)
                    assertTrue(entry.dictionaries.isNotEmpty(), "${group.term}: no dictionary produced senses")
                    for (d in entry.dictionaries) {
                        for (sense in d.glossary.senses) {
                            senses++
                            assertTrue(sense.hasContent, "${group.term} (${d.shortTitle}): empty sense")
                            for (gloss in sense.glosses) {
                                val text = gloss.plainText
                                assertTrue(text.isNotBlank(), "${group.term} (${d.shortTitle}): blank gloss")
                                assertTrue('{' !in text && "\"tag\"" !in text, "${group.term}: JSON leaked into a gloss: $text")
                            }
                            examples += sense.examples.size
                            keywordExamples += sense.examples.count { ex -> ex.sentence.spans.any { it.keyword } }
                        }
                        val html = DefinitionHtml.render(d)
                        assertTrue(html.startsWith("<div style=\"text-align: left;\" class=\"yomitan-glossary\"><ol><li data-dictionary=") && html.endsWith("</div>"), html)
                        assertTrue('{' !in html.substringBefore("<style>") && "\"tag\":" !in html, "${group.term}: JSON leaked into the card HTML")
                    }
                }
            }
            println("real glossaries: $senses senses, $examples examples ($keywordExamples with a marked keyword)")
            assertTrue(senses > 500, "only $senses senses")
            assertTrue(keywordExamples > 100, "only $keywordExamples examples mark the keyword")
        }
    }
}
