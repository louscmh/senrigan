package io.github.louscmh.senrigan.core.glossary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CssScopeTest {
    @Test
    fun `prefixes each top-level selector, keeps bodies and nesting, drops at-rules and comments`() {
        val css = """
            /* comment, with { braces } */
            @import url("x.css");
            span[title] { cursor: help; }
            li[data-sc-content="a,b"],
            div[data-sc-content="forms"] {
                margin-top: 0.5em;
                & ul { list-style-type: "＊"; }
            }
            @media (max-width: 10px) { span { color: red; } }
            :is(ol, ul) > li { content: "}"; }
        """.trimIndent()
        assertEquals(
            """
            S span[title] { cursor: help;
            }
            S li[data-sc-content="a,b"], S div[data-sc-content="forms"] {
                margin-top: 0.5em;
                & ul { list-style-type: "＊"; }
            }
            S :is(ol, ul) > li { content: "}";
            }
            """.trimIndent(),
            CssScope.scope(css, "S"),
        )
    }
}
