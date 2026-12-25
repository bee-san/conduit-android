package app.conduit.android.ui.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureTimeMillis

class MarkdownSplitterTest {
    @Test
    fun inlineMath() {
        val segs = splitMarkdown("a \$x\$ b")
        assertTrue(segs.any { it is MathSegment })
    }

    @Test
    fun inlineMathParensAndFormula() {
        val segs = splitMarkdown("Energy is \$E = mc^2\$ and \\(a + b\\).")
        val math = segs.filterIsInstance<MathSegment>()
        assertEquals(2, math.size)
        assertEquals("E = mc^2", math[0].latex)
        assertEquals(false, math[0].display)
        assertEquals("a + b", math[1].latex)
        assertEquals(false, math[1].display)
    }

    @Test
    fun currencyDoesNotTriggerMathWebView() {
        val cases = listOf(
            "Costs between \$50 and \$100 depending on tier.",
            "Price range: \$10-\$20 per month.",
            "Budget is \$5/day or \$150/month.",
            "Pay \$50.00 today, save \$25.00 tomorrow.",
            "Use \$HOME and \$PATH in your shell.",
            "Path is \$HOME/\$USER/bin.",
            "Escaped \\\$x\\\$ stays literal.",
            "Inline code `\$x + y\$` stays text.",
        )
        for (input in cases) {
            val segs = splitMarkdown(input)
            assertTrue(
                "Currency/prose must not split into MathSegment for: $input -> $segs",
                segs.none { it is MathSegment },
            )
            assertEquals(1, segs.size)
            assertTrue(segs[0] is TextSegment)
        }
    }

    @Test
    fun blockMath() {
        val segs = splitMarkdown("$$\nx^2\n$$")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is MathSegment)
        assertEquals(true, (segs[0] as MathSegment).display)
    }

    @Test
    fun fencedMathBlock() {
        val segs = splitMarkdown("```math\n\\int_0^1 x^2 dx\n```")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is MathSegment)
        assertEquals("\\int_0^1 x^2 dx", (segs[0] as MathSegment).latex)
        assertEquals(true, (segs[0] as MathSegment).display)
    }

    @Test
    fun mermaid() {
        val segs = splitMarkdown("```mermaid\ngraph TD; A-->B;\n```")
        assertTrue(segs.any { it is MermaidSegment })
    }

    @Test
    fun preview() {
        val segs = splitMarkdown("::preview{file=\"x.html\"}")
        assertTrue(segs.any { it is PreviewSegment })
        assertEquals("x.html", (segs.first { it is PreviewSegment } as PreviewSegment).path)
    }

    @Test
    fun previewSingleQuotes() {
        val segs = splitMarkdown("::preview{file='x.html'}")
        assertEquals("x.html", (segs.first { it is PreviewSegment } as PreviewSegment).path)
    }

    @Test
    fun previewWithoutAFileStaysText() {
        val segs = splitMarkdown("::preview{}")
        assertTrue(segs.none { it is PreviewSegment })
    }

    @Test
    fun aPublishedPageIsItsOwnSegment() {
        val segs = splitMarkdown("Here:\n\n::page{id=\"habit-tracker-1a2b3c\"}\n\nDone.")
        assertEquals(PageSegment("habit-tracker-1a2b3c"), segs[1])
        assertEquals(listOf(PageSegment("habit-1a2b3c", 2)), splitMarkdown("::page{id=\"habit-1a2b3c\" v=\"2\"}"))
    }

    @Test
    fun aBarePageLineReadsToo() {
        assertEquals(listOf(PageSegment("habit-1a2b3c", 2)), splitMarkdown("::page{id=habit-1a2b3c v=2}"))
        assertEquals(listOf(PageSegment("habit-1a2b3c", 2)), splitMarkdown("::page{id='habit-1a2b3c', v='2'}"))
        assertEquals(listOf(PageSegment("habit-1a2b3c")), splitMarkdown("::page{data-v=\"x\" id=\"habit-1a2b3c\"}"))
    }

    @Test
    fun aPageLineWhoseVersionIsNoWholeNumberStaysText() {
        for (version in listOf("\"latest\"", "\"1.5\"", "\"0\"", "\"\"", "latest", "1.5")) {
            assertTrue(version, splitMarkdown("::page{id=\"habit-1a2b3c\" v=$version}").none { it is PageSegment })
        }
    }

    @Test
    fun aPageLineWithoutAValidIdStaysText() {
        for (line in listOf("::page{}", "::page{id=\"../x\"}", "::page{id=\"habit", "see ::page{id=\"habit-1a2b3c\"}")) {
            assertTrue(line, splitMarkdown(line).none { it is PageSegment })
        }
        assertTrue(splitMarkdown("```\n::page{id=\"habit-1a2b3c\"}\n```").none { it is PageSegment })
    }

    @Test
    fun mediaVideoTagBecomesVideoSegment() {
        val segs = splitMarkdown("Watch this:\n\nMEDIA:/home/redna/clips/demo.mp4\n\nDone.")
        val videos = segs.filterIsInstance<VideoSegment>()
        assertEquals(1, videos.size)
        assertEquals("/home/redna/clips/demo.mp4", videos[0].path)
        assertEquals("video", videos[0].kind)
    }

    @Test
    fun mediaVideoTagAcceptsLinkAndAngleBrackets() {
        val segs = splitMarkdown("MEDIA:<https://example.com/clips/demo.webm>")
        val videos = segs.filterIsInstance<VideoSegment>()
        assertEquals(listOf("https://example.com/clips/demo.webm"), videos.map { it.path })
    }

    @Test
    fun mediaVideoTagWithQueryOrFragmentStillBecomesVideoSegment() {
        // Signed/expiring links carry ?sig=…; the extension check must look
        // past the query while the path itself stays byte-for-byte.
        val signed = splitMarkdown("MEDIA:https://example.com/clips/demo.mp4?sig=abc123")
        assertEquals(
            listOf("https://example.com/clips/demo.mp4?sig=abc123"),
            signed.filterIsInstance<VideoSegment>().map { it.path },
        )
        val frag = splitMarkdown("MEDIA:https://example.com/clips/demo.webm#t=3")
        assertEquals(1, frag.filterIsInstance<VideoSegment>().size)
    }

    @Test
    fun mediaTagNamingSomethingElseBecomesAFilePicture() {
        // Documents and audio become the `MEDIA:` picture the chat draws as a card.
        for (path in listOf("/home/redna/report.pdf", "/home/redna/voice.mp3")) {
            assertEquals(listOf(TextSegment("![](<MEDIA:$path>)")), splitMarkdown("MEDIA:$path"))
        }
    }

    @Test
    fun aLabelledVideoKeepsItsLabel() {
        val written = "![Demo](<x.mp4>)"
        assertEquals(listOf(TextSegment(written)), splitMarkdown(written))
        assertEquals(listOf(TextSegment("![Demo](</x.mp4>)")), splitMarkdown("[Demo](MEDIA:/x.mp4)"))
    }

    @Test
    fun aReplyOfOnlyADirectiveShowsNothing() {
        assertEquals(listOf(TextSegment("")), splitMarkdown("[[audio_as_voice]]"))
    }

    @Test
    fun mediaVideoTagInsideCodeFenceStaysCode() {
        val segs = splitMarkdown("```\nMEDIA:/home/redna/clips/demo.mp4\n```")
        assertTrue(segs.none { it is VideoSegment })
    }

    @Test
    fun mediaVideoTagInProseSplitsTheSentence() {
        assertEquals(
            listOf(TextSegment("Send it with"), VideoSegment("/home/redna/clips/demo.mp4"), TextSegment("please")),
            splitMarkdown("Send it with MEDIA:/home/redna/clips/demo.mp4 please"),
        )
    }

    @Test
    fun inlineProseHtmlTagsNeverBecomeHtmlWebView() {
        val input = """
            <u>Underlined heading</u>
            <p>A paragraph with <b>bold</b>, <i>italic</i>, and <u>underline</u>.</p>
            <ul><li>item 1</li></ul>
            <br>
            - **Bullet** with *italics* and <u>underline</u>
            - Second bullet costing $50 to $100
        """.trimIndent()
        val segs = splitMarkdown(input)
        assertTrue("Prose HTML must never produce HtmlSegment: $segs", segs.none { it is HtmlSegment })
        assertTrue("Currency must never produce MathSegment: $segs", segs.none { it is MathSegment })
        assertEquals(1, segs.size)
        assertTrue(segs[0] is TextSegment)
    }

    @Test
    fun unclosedContainerHtmlDoesNotSwallowFollowingMarkdown() {
        val input = """
            <div>Unclosed tag in prose
            - Bullet 1
            - **Bullet 2**
        """.trimIndent()
        val segs = splitMarkdown(input)
        assertTrue("Unclosed bare <div> must stay TextSegment: $segs", segs.none { it is HtmlSegment })
    }

    @Test
    fun standaloneHtmlPageWithVoidTagsClosesCleanly() {
        val input = """
            Intro text

            <!DOCTYPE html>
            <html>
            <body>
            <img src="chart.png">
            <br>
            <p>Chart</p>
            </body>
            </html>

            - Bullet after HTML page
        """.trimIndent()
        val segs = splitMarkdown(input)
        assertEquals(3, segs.size)
        assertTrue(segs[0] is TextSegment)
        assertTrue(segs[1] is HtmlSegment)
        assertTrue(segs[2] is TextSegment)
        assertTrue((segs[2] as TextSegment).text.contains("- Bullet after HTML page"))
    }

    @Test
    fun mixedRealWorldLlmAnswerSplitsCleanly() {
        val input = """
            # Release Summary

            Here are the highlights (budget \$50 to \$100):
            - **Bold item** with *italic* and <u>underlined</u> text
                - Nested 4-space bullet with `inline_code`
            - Formula: ${'$'}x^2 + y^2 = z^2${'$'}

            > Quoted **note** with <u>emphasis</u>

            ```kotlin
            val price = "${'$'}50 and ${'$'}100"
            ```
        """.trimIndent()
        val segs = splitMarkdown(input)
        assertTrue(segs.none { it is HtmlSegment })
        val mathSegs = segs.filterIsInstance<MathSegment>()
        assertEquals(1, mathSegs.size)
        assertEquals("x^2 + y^2 = z^2", mathSegs[0].latex)
    }

    @Test
    fun malformedUnclosedDollar() {
        val input = "hello $$\nno close"
        val segs = splitMarkdown(input)
        assertTrue(segs.none { it is MathSegment })
    }

    @Test
    fun malformedUnclosedMermaid() {
        val input = "```mermaid\ngraph TD\nno close"
        val segs = splitMarkdown(input)
        assertTrue(segs.none { it is MermaidSegment })
    }

    @Test
    fun hugeCodeBlockFast() {
        val code = "```\n" + "line\n".repeat(2000) + "```"
        val ms = measureTimeMillis { splitMarkdown(code) }
        assertTrue("took ${ms}ms", ms < 200)
    }

    @Test
    fun hugeTableFast() {
        val table = (1..200).joinToString("\n") { "| a | b |\n|---|---|\n| 1 | 2 |" }
        val ms = measureTimeMillis { splitMarkdown(table) }
        assertTrue("took ${ms}ms", ms < 200)
    }

    @Test
    fun `the line that places a board never shows, but one in code or without an id does`() {
        val text = splitMarkdown("Here:\n::conduit-board{id=\"cb-433058cf4204\"}\nDone.").joinToString { (it as TextSegment).text }
        assertTrue(text, "Here:" in text && "Done." in text && "conduit-board" !in text)
        assertEquals(listOf(TextSegment("")), splitMarkdown("::conduit-board{id='cb-1'}"))
        for (kept in listOf("```\n::conduit-board{id=\"cb-1\"}\n```", "::conduit-board{color:red}")) {
            assertTrue(kept, splitMarkdown(kept).toString().contains("conduit-board"))
        }
    }
}
