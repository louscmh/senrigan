package io.github.louscmh.senrigan.core.glossary

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The structured-content → HTML port: what Yomitan writes into an Anki field. */
class StructuredContentHtmlTest {
    private fun html(json: String) = StructuredContentHtml.glossaryItem(Json.parseToJsonElement(json))

    @Test
    fun `classes become inline styles or go, data-sc attributes stay, Japanese text marks lang`() {
        val out = html("""{"type": "structured-content", "content": [
            {"tag": "span", "title": "adverb", "data": {"class": "tag", "code": "adv", "content": "part-of-speech-info"}, "content": "adverb"},
            {"tag": "div", "style": {"fontSize": "0.8em", "marginTop": 0.5}, "content": "東芝"}
        ]}""")
        assertEquals(
            "<span><span data-sc-class=\"tag\" data-sc-code=\"adv\" data-sc-content=\"part-of-speech-info\" title=\"adverb\">adverb</span>" +
                "<div style=\"font-size: 0.8em; margin-top: 0.5em;\" lang=\"ja\">東芝</div></span>",
            out,
        )
    }

    @Test
    fun `ruby, lang from content, newlines, escaping`() {
        val out = html("""{"type": "structured-content", "content": {"tag": "span", "lang": "ja", "content": [
            {"tag": "ruby", "content": ["東芝", {"tag": "rt", "content": "とうしば"}]}, "は<b>\nです"
        ]}}""")
        assertEquals("<span><span lang=\"ja\"><ruby>東芝<rt>とうしば</rt></ruby>は&lt;b&gt;<br>です</span></span>", out)
    }

    @Test
    fun `links and tables as Yomitan exports them`() {
        val internal = html("""{"type": "structured-content", "content": {"tag": "a", "href": "?query=今&wildcards=off", "content": "今ひとつ"}}""")
        assertEquals("<span><a href=\"#\"><span lang=\"ja\">今ひとつ</span></a></span>", internal)
        val external = html("""{"type": "structured-content", "content": {"tag": "a", "href": "https://example.org/?a=1&b=2", "content": "JMdict"}}""")
        assertEquals("<span><a href=\"https://example.org/?a=1&amp;b=2\"><span>JMdict</span><span style=\"display:none;\"></span></a></span>", external)
        val table = html("""{"type": "structured-content", "content": {"tag": "table", "content": {"tag": "tr", "content": [
            {"tag": "th", "content": "a"}, {"tag": "td", "colSpan": 2, "content": "b"}]}}}""")
        assertEquals(
            "<span><div style=\"display:block;\"><table style=\"table-layout:auto;border-collapse:collapse;\"><tr>" +
                "<th style=\"font-weight:bold;border-style:solid;padding:0.25em;vertical-align:top;border-width:1px;border-color:currentColor;\">a</th>" +
                "<td colspan=\"2\" style=\"border-style:solid;padding:0.25em;vertical-align:top;border-width:1px;border-color:currentColor;\">b</td>" +
                "</tr></table></div></span>",
            table,
        )
    }

    @Test
    fun `plain strings and images`() {
        assertEquals("to go<br>to leave", StructuredContentHtml.glossaryItem(JsonPrimitive("to go\nto leave")))
        assertEquals("a &amp; b", html("""{"type": "text", "text": "a & b"}"""))
        assertEquals("", html("""{"type": "image", "path": "x.png"}"""))
    }

    @Test
    fun `the Jitendex-style fixture renders without leaking JSON or classes`() {
        val items = Json.parseToJsonElement(javaClass.getResource("/glossary/jitendex-style.json")!!.readText()) as JsonArray
        val out = items.joinToString("") { StructuredContentHtml.glossaryItem(it) }
        assertTrue("data-sc-content=\"sense-group\"" in out, out)
        assertTrue("style=\"list-style-type: &quot;①&quot;;\"" in out, out)
        assertTrue("<ruby>駅<rt>えき</rt></ruby>" in out, out)
        assertFalse(Regex("\\sclass=").containsMatchIn(out), out)
        assertFalse("\"tag\":" in out, out)
    }
}
