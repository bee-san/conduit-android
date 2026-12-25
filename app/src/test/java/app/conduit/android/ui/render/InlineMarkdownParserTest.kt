package app.conduit.android.ui.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import app.conduit.android.ui.katexHtml
import app.conduit.android.ui.mermaidHtml
import app.conduit.android.ui.wrapHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineMarkdownParserTest {

    private val darkPalette = InlineMarkdownPalette.create(
        textColor = Color(0xFFF5F5F7),
        accentColor = Color(0xFFE0AA47),
        attentionColor = Color(0xFFF5A63D),
        isDark = true,
        usesAccentSurface = false,
    )

    private val lightPalette = InlineMarkdownPalette.create(
        textColor = Color(0xFF000000),
        accentColor = Color(0xFF8C5E21),
        attentionColor = Color(0xFFBD6B0A),
        isDark = false,
        usesAccentSurface = false,
    )

    private val userBubblePalette = InlineMarkdownPalette.create(
        textColor = Color.White,
        accentColor = Color(0xFF8C5E21),
        attentionColor = Color(0xFFF5A63D),
        isDark = true,
        usesAccentSurface = true,
    )

    @Test
    fun boldItalicBoldItalicStrikethroughAndUnderline() {
        val s = InlineMarkdownParser.parse(
            "**bold**, *italic*, ***bold italic***, ~~struck~~, and <u>underlined</u>",
            darkPalette,
        )
        assertEquals("bold, italic, bold italic, struck, and underlined", s.text)

        fun hasSpan(word: String, pred: (androidx.compose.ui.text.SpanStyle) -> Boolean): Boolean {
            val start = s.text.indexOf(word)
            val end = start + word.length
            return s.spanStyles.any { it.start <= start && it.end >= end && pred(it.item) }
        }

        assertTrue("bold", hasSpan("bold") { it.fontWeight == FontWeight.Bold })
        assertTrue("italic", hasSpan("italic") { it.fontStyle == FontStyle.Italic })
        assertTrue(
            "bold italic",
            hasSpan("bold italic") { it.fontWeight == FontWeight.Bold && it.fontStyle == FontStyle.Italic },
        )
        assertTrue("struck", hasSpan("struck") { it.textDecoration == TextDecoration.LineThrough })
        assertTrue("underlined", hasSpan("underlined") { it.textDecoration == TextDecoration.Underline })
    }

    @Test
    fun underscoreEmphasisRespectsWordBoundaries() {
        val s = InlineMarkdownParser.parse(
            "Keep snake_case_name and my__dunder__var untouched, but _italic_ and __bold__ work.",
            darkPalette,
        )
        assertEquals("Keep snake_case_name and my__dunder__var untouched, but italic and bold work.", s.text)
        val italicStart = s.text.indexOf("italic")
        assertTrue(s.spanStyles.any { it.item.fontStyle == FontStyle.Italic && it.start == italicStart })
        val boldStart = s.text.indexOf("bold")
        assertTrue(s.spanStyles.any { it.item.fontWeight == FontWeight.Bold && it.start == boldStart })
    }

    @Test
    fun nestedEmphasisAndInlineCodeInsideBold() {
        val s = InlineMarkdownParser.parse(
            "**Updated `deliver: \"discord\"` with *nested italic* and <u>underline</u>**",
            darkPalette,
        )
        assertEquals("Updated deliver: \"discord\" with nested italic and underline", s.text)
        val codeStart = s.text.indexOf("deliver")
        assertTrue(s.spanStyles.any { it.item.fontFamily == FontFamily.Monospace && it.start == codeStart })
        val italicStart = s.text.indexOf("nested italic")
        assertTrue(s.spanStyles.any { it.item.fontStyle == FontStyle.Italic && it.start == italicStart })
        val ulStart = s.text.indexOf("underline")
        assertTrue(s.spanStyles.any { it.item.textDecoration == TextDecoration.Underline && it.start == ulStart })
        assertTrue(s.spanStyles.any { it.item.fontWeight == FontWeight.Bold && it.start == 0 && it.end == s.text.length })
    }

    @Test
    fun nestedTripleAsteriskCombinations() {
        val a = InlineMarkdownParser.parse("**bold *italic***", darkPalette)
        assertEquals("bold italic", a.text)
        assertTrue(a.spanStyles.any { it.item.fontWeight == FontWeight.Bold && it.start == 0 && it.end == a.text.length })
        assertTrue(a.spanStyles.any { it.item.fontStyle == FontStyle.Italic && it.start == 5 && it.end == a.text.length })

        val b = InlineMarkdownParser.parse("***bold** italic*", darkPalette)
        assertEquals("bold italic", b.text)
        assertTrue(b.spanStyles.any { it.item.fontWeight == FontWeight.Bold && it.start == 0 && it.end == 4 })
        assertTrue(b.spanStyles.any { it.item.fontStyle == FontStyle.Italic && it.start == 0 && it.end == b.text.length })
    }

    @Test
    fun combinedStrikethroughAndUnderline() {
        val s = InlineMarkdownParser.parse("~~<u>both</u>~~", darkPalette)
        assertEquals("both", s.text)
        val combined = TextDecoration.combine(listOf(TextDecoration.LineThrough, TextDecoration.Underline))
        assertTrue(s.spanStyles.any { it.item.textDecoration == combined })
    }

    @Test
    fun inlineHtmlFormattingTagsAndBr() {
        val s = InlineMarkdownParser.parse(
            "<b>B</b> <i>I</i> <ins>U</ins> <del>S</del> <kbd>Ctrl+C</kbd><br/>Next",
            darkPalette,
        )
        assertEquals("B I U S Ctrl+C\nNext", s.text)
        assertTrue(s.spanStyles.any { it.item.fontWeight == FontWeight.Bold && it.start == 0 && it.end == 1 })
        assertTrue(s.spanStyles.any { it.item.fontStyle == FontStyle.Italic && it.start == 2 && it.end == 3 })
        assertTrue(s.spanStyles.any { it.item.textDecoration == TextDecoration.Underline && it.start == 4 && it.end == 5 })
        assertTrue(s.spanStyles.any { it.item.textDecoration == TextDecoration.LineThrough && it.start == 6 && it.end == 7 })
        assertTrue(s.spanStyles.any { it.item.fontFamily == FontFamily.Monospace && it.start == 8 && it.end == 14 })
    }

    @Test
    fun inlineCodeStaysLiteralAndNeverHasOpaqueWhiteBackground() {
        for (palette in listOf(darkPalette, lightPalette, userBubblePalette)) {
            val s = InlineMarkdownParser.parse("Run `**not bold** <u>raw</u>` now", palette)
            assertEquals("Run **not bold** <u>raw</u> now", s.text)
            val codeSpan = s.spanStyles.first { it.item.fontFamily == FontFamily.Monospace }
            assertNotEquals("Inline code must not use opaque white fill", Color.White, codeSpan.item.background)
            assertTrue("Inline code background should be subtle translucent", codeSpan.item.background.alpha <= 0.25f)
            assertFalse(s.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        }
    }

    @Test
    fun linksAutolinksAndUnsafeSchemeRejection() {
        val s = InlineMarkdownParser.parse(
            "See [**docs**](https://en.wikipedia.org/wiki/Rust_(lang)), https://example.com/a. and [bad](javascript:alert(1))",
            darkPalette,
        )
        assertEquals("See docs, https://example.com/a. and bad", s.text)
        val links = s.getLinkAnnotations(0, s.length)
        assertEquals(2, links.size)
        assertEquals("https://en.wikipedia.org/wiki/Rust_(lang)", (links[0].item as LinkAnnotation.Url).url)
        assertEquals("https://example.com/a", (links[1].item as LinkAnnotation.Url).url)
    }

    @Test
    fun userBubblePaletteUsesHighContrastLinksAndTranslucentCodeFill() {
        assertEquals(Color.White, userBubblePalette.linkColor)
        assertEquals(Color.White, userBubblePalette.inlineCodeColor)
        assertTrue(userBubblePalette.inlineCodeBackground.alpha < 0.25f)
    }

    @Test
    fun multiplicationAsterisksAndGenericsStayPlainText() {
        val s = InlineMarkdownParser.parse("2 * 3 * 4 and List<String>", darkPalette)
        assertEquals("2 * 3 * 4 and List<String>", s.text)
        assertTrue(s.spanStyles.isEmpty())
    }

    @Test
    fun webRenderTemplatesAreTransparentAndThemeAware() {
        val darkKatex = katexHtml("x^2", display = false, textColor = Color(0xFFF5F5F7), isDark = true)
        assertTrue(darkKatex.contains("background:transparent!important"))
        assertTrue(darkKatex.contains("color-scheme\" content=\"dark\""))
        assertTrue(darkKatex.contains("rgba(245,245,247,1.000)"))

        val lightKatex = katexHtml("x^2", display = true, textColor = Color.Black, isDark = false)
        assertTrue(lightKatex.contains("background:transparent!important"))
        assertTrue(lightKatex.contains("color-scheme\" content=\"light\""))
        assertTrue(lightKatex.contains("rgba(0,0,0,1.000)"))

        val darkMermaid = mermaidHtml("graph TD; A-->B;", textColor = Color(0xFFF5F5F7), isDark = true)
        assertTrue(darkMermaid.contains("theme:'dark'"))
        assertTrue(darkMermaid.contains("background:transparent!important"))

        val lightMermaid = mermaidHtml("graph TD; A-->B;", textColor = Color.Black, isDark = false)
        assertTrue(lightMermaid.contains("theme:'default'"))

        val wrappedDark = wrapHtml("<div>Hello</div>", textColor = Color(0xFFF5F5F7), isDark = true)
        assertTrue(wrappedDark.contains("background:transparent"))
        assertTrue(wrappedDark.contains("color-scheme\" content=\"dark\""))
    }

    private fun urls(s: androidx.compose.ui.text.AnnotatedString) =
        s.getStringAnnotations("URL", 0, s.length).map { it.item }

    @Test
    fun sessionLinkIsTappableAndOtherConduitLinksAreNot() {
        val session = "conduit://session/20261009_160855_d213a4?profile=bot"
        assertEquals(listOf(session), urls(InlineMarkdownParser.parse("[Open W3]($session)", darkPalette)))
        listOf(
            "conduit://connect?url=https%3A%2F%2Fexample.invalid",
            "conduit://pair?v=1&m=https%3A%2F%2Fexample.invalid",
            "conduit://signin?v=1&m=https%3A%2F%2Fexample.invalid",
            "conduit://widget/v1/open",
            "javascript:alert(1)",
        ).forEach { url ->
            val s = InlineMarkdownParser.parse("[Open]($url)", darkPalette)
            assertEquals(url, emptyList<String>(), urls(s))
            assertEquals("Open", s.text)
        }
    }

    /** Hermes gives this one when it may not change settings; other pages have no route from a chat. */
    @Test
    fun voiceSettingsIsTheOnlySettingsLink() {
        val voice = "conduit://settings/voice"
        assertEquals(listOf(voice), urls(InlineMarkdownParser.parse("[Voice settings]($voice)", darkPalette)))
        assertEquals(emptyList<String>(), urls(InlineMarkdownParser.parse("[Open](conduit://settings/calls)", darkPalette)))
    }

    @Test
    fun desktopSessionRefAfterASessionLinkIsHidden() {
        val s = InlineMarkdownParser.parse(
            "Started. [Open W3](conduit://session/20261009_160855_d213a4?profile=bot) @session:bot/20261009_160855_d213a4 now.",
            darkPalette,
        )
        assertEquals("Started. Open W3 now.", s.text)

        val nextLine = InlineMarkdownParser.parse(
            "Started. [Open W3](conduit://session/20261009_160855_d213a4?profile=bot)\n@session:bot/20261009_160855_d213a4",
            darkPalette,
        )
        assertEquals("Started. Open W3", nextLine.text)

        val crlfNextLine = InlineMarkdownParser.parse(
            "Started. [Open W3](conduit://session/20261009_160855_d213a4?profile=bot)\r\n@session:bot/20261009_160855_d213a4   \r\nDone.",
            darkPalette,
        )
        assertEquals("Started. Open W3\r\nDone.", crlfNextLine.text)

        // Next-line prose or an unrelated session ref stays intact.
        val nextLineProse = InlineMarkdownParser.parse(
            "Started [Open W3](conduit://session/20261009_160855_d213a4?profile=bot)\n@session:bot/20261009_160855_d213a4 has the logs.",
            darkPalette,
        )
        assertEquals("Started Open W3\n@session:bot/20261009_160855_d213a4 has the logs.", nextLineProse.text)

        val unrelatedNextLine = InlineMarkdownParser.parse(
            "See [Open W3](conduit://session/20261009_160855_d213a4)\n@session:20261009_160855_f99999",
            darkPalette,
        )
        assertEquals("See Open W3\n@session:20261009_160855_f99999", unrelatedNextLine.text)
    }

    @Test
    fun aLooseDesktopSessionRefStays() {
        val prose = "See @session:bot/20261009_160855_d213a4 in Desktop."
        assertEquals(prose, InlineMarkdownParser.parse(prose, darkPalette).text)
        val afterWebLink = "[Docs](https://example.invalid) @session:bot/20261009_160855_d213a4"
        assertEquals("Docs @session:bot/20261009_160855_d213a4", InlineMarkdownParser.parse(afterWebLink, darkPalette).text)
    }
}
