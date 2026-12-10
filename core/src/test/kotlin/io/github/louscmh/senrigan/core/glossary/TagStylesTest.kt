package io.github.louscmh.senrigan.core.glossary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TagStylesTest {
    private fun argb(rgb: Int) = 0xFF000000.toInt() or rgb

    @Test
    fun `reads the colours of tag rules`() {
        val css = """
            span[data-sc-class="tag"] { border-radius: 0.3em; font-weight: bold; }
            /* usage { color: red } */
            span[data-sc-content="part-of-speech-info"] {
                background-color: #565656;
                color: white;
            }
            span[data-sc-content="misc-info"] { background-color: brown; color: white }
            [data-sc-content='field-info'], span[data-sc-content="dialect-info"] { background: rgb(0, 128, 0) !important; }
            span[data-sc-content="lang-source-wasei"] { background-color: orange; color: black; margin-left: 0.5em; }
            div[data-sc-content="extra-info"] { margin-left: 0.5em; }
            span[data-sc-content="reference-label"] { color: #777; }
            li[data-sc-content="sense"] span[data-sc-content="nested"] { background-color: red; }
        """.trimIndent()
        val styles = TagStyles.parse(css)
        assertEquals(Tag.Style(argb(0x565656), argb(0xFFFFFF)), styles["part-of-speech-info"])
        assertEquals(Tag.Style(argb(0xA52A2A), argb(0xFFFFFF)), styles["misc-info"])
        assertEquals(Tag.Style(argb(0x008000)), styles["field-info"])
        assertEquals(Tag.Style(argb(0x008000)), styles["dialect-info"])
        assertEquals(Tag.Style(argb(0xFFA500), argb(0x000000)), styles["lang-source-wasei"])
        // No background: not a tag colour. Compound selectors and other elements aren't read.
        assertEquals(setOf("part-of-speech-info", "misc-info", "field-info", "dialect-info", "lang-source-wasei"), styles.keys)
    }

    @Test
    fun `no stylesheet, no styles`() {
        assertEquals(emptyMap<String, Tag.Style>(), TagStyles.parse(null))
        assertEquals(emptyMap<String, Tag.Style>(), TagStyles.parse("  "))
    }

    @Test
    fun `colour values`() {
        assertEquals(argb(0xFFAA00), TagStyles.color("#fa0"))
        assertEquals(argb(0x123456), TagStyles.color(" #123456 "))
        assertEquals(argb(0x123456), TagStyles.color("#12345680"))
        assertEquals(argb(0x0A141E), TagStyles.color("rgba(10, 20, 30, 0.5)"))
        assertEquals(argb(0x800080), TagStyles.color("Purple"))
        assertNull(TagStyles.color("var(--tag-color)"))
        assertNull(TagStyles.color("linear-gradient(red, blue)"))
        assertNull(TagStyles.color("#12"))
    }
}
