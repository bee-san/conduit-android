package app.conduit.android.data

import app.conduit.android.voice.SpokenText
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownPlainTextTest {

    @Test
    fun `forCopy strips emphasis, headings, nested quotes, and list markers while keeping blank lines`() {
        assertEquals(
            "bold italic strike code",
            MarkdownPlainText.forCopy("**bold** *italic* ~~strike~~ `code`"),
        )
        assertEquals(
            "bold italic and nested code",
            MarkdownPlainText.forCopy("***bold italic*** and **nested `code`**"),
        )
        val md = "Intro\n\n# Title\n\n> > ## Nested\n> - item one\n* item two\n+ item three"
        assertEquals(
            "Intro\n\nTitle\n\nNested\nitem one\nitem two\nitem three",
            MarkdownPlainText.forCopy(md),
        )
    }

    @Test
    fun `forCopy handles links, balanced parens, dedup, and malformed links without backtracking`() {
        assertEquals(
            "See the docs (https://example.com/a__b*c) now",
            MarkdownPlainText.forCopy("See [**the docs**](https://example.com/a__b*c \"Title\") now"),
        )
        assertEquals(
            "Kotlin (https://en.wikipedia.org/wiki/Kotlin_(programming_language))",
            MarkdownPlainText.forCopy("[Kotlin](https://en.wikipedia.org/wiki/Kotlin_(programming_language))"),
        )
        assertEquals("https://example.com", MarkdownPlainText.forCopy("[https://example.com](https://example.com)"))
        assertEquals("https://example.com", MarkdownPlainText.forCopy("[](https://example.com)"))
        assertEquals("label only", MarkdownPlainText.forCopy("[label only]()"))
        assertEquals("[https://example.com]", MarkdownPlainText.forCopy("[https://example.com]"))

        val evil = "[a](" + "a".repeat(20_000)
        assertEquals(evil, MarkdownPlainText.forCopy(evil))
    }

    @Test
    fun `forCopy preserves fenced code indentation and syntax across backtick and tilde fences`() {
        val py = "before\n```python\n# keep comment\ndef __init__(self):\n    return 2 * 3\n```\nafter"
        assertEquals(
            "before\n# keep comment\ndef __init__(self):\n    return 2 * 3\nafter",
            MarkdownPlainText.forCopy(py),
        )
        val tilde = "~~~sh\n  -v --flag\n~~~"
        assertEquals("  -v --flag", MarkdownPlainText.forCopy(tilde))
        val fourTicks = "````md\n```\ninside\n```\n````"
        assertEquals("```\ninside\n```", MarkdownPlainText.forCopy(fourTicks))
        // Inline triple-backtick code span on a prose line is not a fence opener.
        assertEquals("foo bar", MarkdownPlainText.forCopy("```foo``` bar"))
    }

    @Test
    fun `forCopy keeps code inside quotes and drops only the quote's own marks`() {
        val nested = "> > ```text\n> > **literal**\n> >\n> >   > $ run\n> > ```\n> > **after**"
        val copied = "**literal**\n\n  > $ run\nafter"
        assertEquals(copied, MarkdownPlainText.forCopy(nested))
        // What the outer quote's Copy button passes on.
        assertEquals(copied, MarkdownPlainText.forCopy(nested.lines().joinToString("\n") { it.removePrefix("> ") }))
        // Code without a closing fence ends with its quote.
        assertEquals("a*b*\nbold", MarkdownPlainText.forCopy("> > ```\n> > a*b*\n> **bold**"))
        assertEquals("> **a**", MarkdownPlainText.forCopy("```\n> **a**\n```"))
    }

    @Test
    fun `forCopy leaves plain text and empty strings clean`() {
        assertEquals("plain text", MarkdownPlainText.forCopy("plain text"))
        assertEquals("", MarkdownPlainText.forCopy(""))
        assertEquals("", MarkdownPlainText.forCopy("   \n\n  "))
    }

    @Test
    fun `forSpeech skips the line that draws a page, but not one in code`() {
        val md = "Here it is:\n\n::page{id=\"habit-1a2b3c\" v=\"2\"}\n::preview{file=\"/a/b.html\"}\n::conduit-board{id=\"cb-1\"}\n\nEnjoy"
        assertEquals("Here it is:\n\nEnjoy", MarkdownPlainText.forSpeech(md))
        assertEquals("::page{id=\"x\"}", MarkdownPlainText.forSpeech("```\n::page{id=\"x\"}\n```"))
    }

    @Test
    fun `forSpeech and SpokenText plainMarkdown still drop link URLs`() {
        val md = "See [the docs](https://example.com/a_b) and **bold** text"
        assertEquals("See the docs and bold text", MarkdownPlainText.forSpeech(md))
        assertEquals("See the docs and bold text", SpokenText.plainMarkdown(md))
        assertEquals("See the docs and bold text", SpokenText.forDevice(md))
    }
}
