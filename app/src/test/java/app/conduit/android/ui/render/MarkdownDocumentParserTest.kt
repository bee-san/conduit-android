package app.conduit.android.ui.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownDocumentParserTest {

    @Test
    fun unorderedBulletStylesAllParseAsListBlock() {
        val md = """
            - Dash item
            * Star item
            + Plus item
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(1, blocks.size)
        val list = blocks[0] as MarkdownBlock.ListBlock
        assertEquals(3, list.items.size)
        assertEquals(listOf("Dash item", "Star item", "Plus item"), list.items.map { it.text })
        assertTrue(list.items.all { !it.ordered && it.indentLevel == 0 })
    }

    @Test
    fun nestedIndentedBulletsUpToThreeLevelsNeverBecomeCodeBlock() {
        val md = """
            - Level zero
                - Level one (4 spaces)
                    - Level two (8 spaces)
                        * Level three (12 spaces)
            - Back to zero
              - Two-space nested one
                + Four-space nested two
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertTrue("Indented bullets must NEVER become CodeBlock: $blocks", blocks.none { it is MarkdownBlock.CodeBlock })
        assertEquals(1, blocks.size)
        val items = (blocks[0] as MarkdownBlock.ListBlock).items
        assertEquals(7, items.size)
        assertEquals(listOf(0, 1, 2, 3, 0, 1, 2), items.map { it.indentLevel })
        assertEquals("Level three (12 spaces)", items[3].text)
    }

    @Test
    fun standaloneFourSpaceIndentedBulletStaysListNotCodeBlock() {
        val md = """
            Intro paragraph

                - Indented bullet after blank line
                - Second indented bullet
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertTrue("Must not become CodeBlock: $blocks", blocks.none { it is MarkdownBlock.CodeBlock })
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        val list = blocks[1] as MarkdownBlock.ListBlock
        assertEquals(2, list.items.size)
        assertEquals("Indented bullet after blank line", list.items[0].text)
    }

    @Test
    fun orderedListsPreserveMarkersAndParentheses() {
        val md = """
            1. Call foo(bar) now
            2) Run it (twice). Done
            10. Tenth step
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(1, blocks.size)
        val items = (blocks[0] as MarkdownBlock.ListBlock).items
        assertEquals(listOf("1.", "2)", "10."), items.map { it.marker })
        assertEquals(listOf("Call foo(bar) now", "Run it (twice). Done", "Tenth step"), items.map { it.text })
        assertTrue(items.all { it.ordered })
    }

    @Test
    fun mixedNestedOrderedAndUnorderedAndTaskLists() {
        val md = """
            1. Main step
               - [x] Done subtask
               - [ ] Pending subtask
            2. Next step
               - Detail bullet
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(1, blocks.size)
        val items = (blocks[0] as MarkdownBlock.ListBlock).items
        assertEquals(5, items.size)
        assertEquals(true, items[0].ordered)
        assertEquals(0, items[0].indentLevel)
        assertEquals(true, items[1].taskChecked)
        assertEquals(1, items[1].indentLevel)
        assertEquals(false, items[2].taskChecked)
        assertEquals(1, items[2].indentLevel)
        assertEquals("2.", items[3].marker)
        assertEquals(0, items[3].indentLevel)
        assertEquals(null, items[4].taskChecked)
        assertEquals(1, items[4].indentLevel)
    }

    @Test
    fun headingsAndHashtagProse() {
        val md = """
            # Title 1
            ## Title 2 ##
            ### Title 3
            #123 is not a heading
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(4, blocks.size)
        assertEquals(MarkdownBlock.Heading(1, "Title 1"), blocks[0])
        assertEquals(MarkdownBlock.Heading(2, "Title 2"), blocks[1])
        assertEquals(MarkdownBlock.Heading(3, "Title 3"), blocks[2])
        assertEquals(MarkdownBlock.Paragraph("#123 is not a heading"), blocks[3])
    }

    @Test
    fun blockQuotesParseInnerMarkdownBlocks() {
        val md = """
            > **Note:** Read carefully
            > - Point A
            > - Point B
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(1, blocks.size)
        val quote = blocks[0] as MarkdownBlock.BlockQuote
        assertEquals(2, quote.blocks.size)
        assertTrue(quote.blocks[0] is MarkdownBlock.Paragraph)
        assertTrue(quote.blocks[1] is MarkdownBlock.ListBlock)
    }

    private fun cutQuote(shown: String, cutOff: String) =
        MarkdownDocumentParser.parse(shown, cutOff).last() as MarkdownBlock.BlockQuote

    @Test
    fun aQuoteCutByACollapsedReplyKnowsItsWholeText() {
        val quote = cutQuote("> a\n>\n> > b\n>", "> > c\n> d\n\n> other")
        assertEquals("a\n\n> b", quote.rawText)
        assertEquals("a\n\n> b\n\n> c\nd", quote.wholeText)
        // The blank line ended the first inner quote.
        assertEquals("b", (quote.blocks.last() as MarkdownBlock.BlockQuote).wholeText)
        val inner = cutQuote("> > b", "> > c\n> d").blocks.last() as MarkdownBlock.BlockQuote
        assertEquals("b\nc", inner.wholeText)
    }

    @Test
    fun aQuoteThatIsCompleteTakesNothingFromTheCutOffText() {
        assertEquals("a", cutQuote("> a", "\n> b").wholeText)
        assertEquals("a", cutQuote("> a", "b\n> c").wholeText)
        assertEquals("a", cutQuote("> a", "").wholeText)
        val first = MarkdownDocumentParser.parse("> a\n\ntext", "> b").first() as MarkdownBlock.BlockQuote
        assertEquals("a", first.wholeText)
    }

    @Test
    fun fencedCodeBlocksPreserveLanguageAndContent() {
        val md = """
            ```kotlin
            fun greet(name: String) = "Hi, ${'$'}name"
            ```
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(1, blocks.size)
        val code = blocks[0] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("fun greet(name: String) = \"Hi, \$name\"", code.code)
    }

    @Test
    fun gfmTableParsesAlignmentsEscapedPipesAndCodePipes() {
        val md = """
            | Feature | Status | Notes |
            | :--- | :---: | ---: |
            | Bold | `a | b` | Works \| cleanly |
            | Lists | OK | Nested |
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(1, blocks.size)
        val table = blocks[0] as MarkdownBlock.Table
        assertEquals(listOf("Feature", "Status", "Notes"), table.headers)
        assertEquals(listOf(TableAlignment.START, TableAlignment.CENTER, TableAlignment.END), table.alignments)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("Bold", "`a | b`", "Works | cleanly"), table.rows[0])
    }

    @Test
    fun pipeLineWithoutSeparatorStaysParagraph() {
        val blocks = MarkdownDocumentParser.parse("| grep error")
        assertEquals(listOf(MarkdownBlock.Paragraph("| grep error")), blocks)
    }

    @Test
    fun thematicBreakNotConfusedWithBulletsOrBold() {
        val md = """
            ***bold italic***

            ---

            * * *

            - Real bullet
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(4, blocks.size)
        assertEquals(MarkdownBlock.Paragraph("***bold italic***"), blocks[0])
        assertEquals(MarkdownBlock.ThematicBreak, blocks[1])
        assertEquals(MarkdownBlock.ThematicBreak, blocks[2])
        assertTrue(blocks[3] is MarkdownBlock.ListBlock)
    }

    @Test
    fun detailsFoldParsesSummaryAndInnerMarkdown() {
        val md = """
            <details>
            <summary>More info</summary>
            - Bullet inside details
            </details>
        """.trimIndent()
        val blocks = MarkdownDocumentParser.parse(md)
        assertEquals(1, blocks.size)
        val details = blocks[0] as MarkdownBlock.Details
        assertEquals("More info", details.summary)
        assertEquals(1, details.blocks.size)
        assertTrue(details.blocks[0] is MarkdownBlock.ListBlock)
    }

    @Test
    fun standaloneImageLineParsesAsImageBlock() {
        val blocks = MarkdownDocumentParser.parse("![Diagram](https://example.com/a.png \"title\")")
        assertEquals(1, blocks.size)
        assertEquals(MarkdownBlock.Image("Diagram", "https://example.com/a.png"), blocks[0])
    }
}
