package app.conduit.android.ui.render

import java.util.Locale

/** Horizontal alignment for a GFM table column. */
enum class TableAlignment {
    START,
    CENTER,
    END,
}

/** A single item inside a [MarkdownBlock.ListBlock], preserving nesting and marker. */
data class MarkdownListItem(
    val ordered: Boolean,
    val marker: String,
    val text: String,
    val indentLevel: Int,
    val taskChecked: Boolean? = null,
)

/** Block-level nodes produced by [MarkdownDocumentParser] for native Compose rendering. */
sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
    /** [wholeText] also holds the lines a collapsed reply leaves out; the rest is what's drawn. */
    data class BlockQuote(
        val blocks: List<MarkdownBlock>,
        val rawText: String,
        val wholeText: String = rawText,
    ) : MarkdownBlock
    data class ListBlock(val items: List<MarkdownListItem>) : MarkdownBlock
    data class Table(
        val headers: List<String>,
        val alignments: List<TableAlignment>,
        val rows: List<List<String>>,
    ) : MarkdownBlock
    data class Image(val alt: String, val url: String) : MarkdownBlock
    data class Details(val summary: String, val blocks: List<MarkdownBlock>) : MarkdownBlock
    data object ThematicBreak : MarkdownBlock
}

/**
 * Pure-Kotlin, O(n) block-level Markdown parser tailored for chat replies.
 *
 * Unlike strict CommonMark, 4-space-indented lines are NEVER turned into code blocks —
 * only explicit fenced blocks (``` / ~~~) are code blocks. That prevents indented nested
 * bullet lists (`    - item`) from rendering as giant code cards.
 */
object MarkdownDocumentParser {

    private const val MAX_QUOTE_DEPTH = 3
    private const val MAX_VISUAL_INDENT_LEVEL = 4

    private val ORDERED_MARKER_REGEX = Regex("""^(\d+[.)])\s+(.*)$""")
    private val UNORDERED_MARKER_REGEX = Regex("""^([-*+])\s+(.*)$""")
    private val TASK_PREFIX_REGEX = Regex("""^\[([ xX])]\s*(.*)$""")
    private val IMAGE_LINE_REGEX = Regex("""^!\[([^\]]*)]\((?:<([^>]+)>|([^\s)]+))(?:\s+(?:"[^"]*"|'[^']*'))?\)\s*$""")
    private val TABLE_SEP_REGEX = Regex("""^\s*\|?[\s:|-]+\|?\s*$""")
    private val HTML_TAG_STRIP_REGEX = Regex("""<[^>]+>""")

    /** [cutOff] is what follows [markdown] in the full text when only its start is shown. */
    fun parse(markdown: String, cutOff: String = ""): List<MarkdownBlock> =
        parseInternal(markdown, depth = 0, cutOff = cutOff.lines())

    private fun parseInternal(markdown: String, depth: Int, cutOff: List<String> = emptyList()): List<MarkdownBlock> {
        if (markdown.isEmpty()) return emptyList()
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0
        val n = lines.size

        while (i < n) {
            val line = lines[i]
            when {
                line.isBlank() -> i++

                parseFenceOpen(line) != null -> {
                    val open = parseFenceOpen(line)!!
                    val buf = StringBuilder()
                    i++
                    while (i < n && !isFenceClose(lines[i], open)) {
                        if (buf.isNotEmpty()) buf.append('\n')
                        buf.append(lines[i])
                        i++
                    }
                    if (i < n) i++ // consume closing fence
                    blocks.add(MarkdownBlock.CodeBlock(open.language.ifEmpty { null }, buf.toString()))
                }

                isThematicBreak(line) -> {
                    blocks.add(MarkdownBlock.ThematicBreak)
                    i++
                }

                parseHeading(line) != null -> {
                    blocks.add(parseHeading(line)!!)
                    i++
                }

                isBlockQuoteLine(line) -> {
                    val quoteLines = mutableListOf<String>()
                    while (i < n && isBlockQuoteLine(lines[i])) {
                        quoteLines.add(stripQuotePrefix(lines[i]))
                        i++
                    }
                    val raw = quoteLines.joinToString("\n").trim()
                    val hidden = if (i == n) cutOff.takeWhile(::isBlockQuoteLine).map(::stripQuotePrefix) else emptyList()
                    val innerBlocks = if (depth < MAX_QUOTE_DEPTH && raw.isNotEmpty()) {
                        // raw is trimmed, and a blank line it lost ends a quote inside this one.
                        parseInternal(raw, depth + 1, quoteLines.takeLastWhile(String::isBlank) + hidden)
                    } else if (raw.isNotEmpty()) {
                        listOf(MarkdownBlock.Paragraph(raw))
                    } else {
                        emptyList()
                    }
                    blocks.add(MarkdownBlock.BlockQuote(innerBlocks, raw, (quoteLines + hidden).joinToString("\n").trim()))
                }

                parseDetails(lines, i, depth) != null -> {
                    val parsed = parseDetails(lines, i, depth)!!
                    blocks.add(parsed.block)
                    i = parsed.next
                }

                parseListMarker(line) != null -> {
                    val parsed = parseList(lines, i)
                    blocks.add(parsed.block)
                    i = parsed.next
                }

                parseTable(lines, i) != null -> {
                    val parsed = parseTable(lines, i)!!
                    blocks.add(parsed.block)
                    i = parsed.next
                }

                parseImageLine(line) != null -> {
                    blocks.add(parseImageLine(line)!!)
                    i++
                }

                else -> {
                    val paraLines = mutableListOf(cleanLineBreak(line))
                    i++
                    while (i < n && lines[i].isNotBlank() && !startsNewBlock(lines, i)) {
                        paraLines.add(cleanLineBreak(lines[i]))
                        i++
                    }
                    val joined = paraLines.joinToString("\n").trim()
                    if (joined.isNotEmpty()) {
                        blocks.add(MarkdownBlock.Paragraph(joined))
                    }
                }
            }
        }
        return blocks
    }

    private fun cleanLineBreak(line: String): String {
        val trimmedStart = line.trimStart()
        return when {
            trimmedStart.endsWith("  ") -> trimmedStart.trimEnd()
            trimmedStart.endsWith("\\") && !trimmedStart.endsWith("\\\\") ->
                trimmedStart.dropLast(1)
            else -> trimmedStart.trimEnd()
        }
    }

    private fun startsNewBlock(lines: List<String>, index: Int): Boolean {
        val line = lines[index]
        return parseFenceOpen(line) != null ||
            isThematicBreak(line) ||
            parseHeading(line) != null ||
            isBlockQuoteLine(line) ||
            parseListMarker(line) != null ||
            parseImageLine(line) != null ||
            startsDetailsTag(line) ||
            parseTable(lines, index) != null
    }

    // --- Fences ---

    private data class Fence(val char: Char, val length: Int, val language: String)

    private fun parseFenceOpen(line: String): Fence? {
        val t = line.trimStart()
        if (t.length < 3) return null
        val ch = t[0]
        if (ch != '`' && ch != '~') return null
        var len = 0
        while (len < t.length && t[len] == ch) len++
        if (len < 3) return null
        val rest = t.substring(len).trim()
        if (ch == '`' && rest.contains('`')) return null
        val lang = rest.takeWhile { !it.isWhitespace() }
        return Fence(ch, len, lang)
    }

    private fun isFenceClose(line: String, open: Fence): Boolean {
        val t = line.trimStart()
        if (t.length < open.length || t[0] != open.char) return false
        var len = 0
        while (len < t.length && t[len] == open.char) len++
        return len >= open.length && t.substring(len).isBlank()
    }

    // --- Headings ---

    private fun parseHeading(line: String): MarkdownBlock.Heading? {
        val trimmed = line.trimStart()
        if (!trimmed.startsWith('#')) return null
        val level = trimmed.takeWhile { it == '#' }.length
        if (level !in 1..6) return null
        if (trimmed.length > level && trimmed[level] != ' ' && trimmed[level] != '\t') return null
        val text = trimmed.substring(level)
            .trim()
            .replace(Regex("""\s+#+\s*$"""), "")
            .trim()
        return MarkdownBlock.Heading(level, text)
    }

    // --- Thematic break ---

    private fun isThematicBreak(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 3) return false
        val ch = trimmed[0]
        if (ch != '-' && ch != '*' && ch != '_') return false
        var count = 0
        for (c in trimmed) {
            when (c) {
                ch -> count++
                ' ', '\t' -> {}
                else -> return false
            }
        }
        return count >= 3
    }

    // --- Blockquote ---

    private fun isBlockQuoteLine(line: String): Boolean = line.trimStart().startsWith(">")

    private fun stripQuotePrefix(line: String): String {
        val after = line.trimStart().removePrefix(">")
        return if (after.startsWith(" ")) after.substring(1) else after
    }

    // --- Lists (nested unordered, ordered, and task lists) ---

    private data class RawListMarker(
        val indentColumns: Int,
        val ordered: Boolean,
        val marker: String,
        val text: String,
        val taskChecked: Boolean?,
    )

    private fun leadingIndentColumns(line: String): Int {
        var cols = 0
        for (c in line) {
            when (c) {
                ' ' -> cols += 1
                '\t' -> cols += 2
                else -> break
            }
        }
        return cols
    }

    private fun parseListMarker(line: String): RawListMarker? {
        if (isThematicBreak(line)) return null
        val indent = leadingIndentColumns(line)
        val trimmed = line.trimStart()
        val orderedMatch = ORDERED_MARKER_REGEX.find(trimmed)
        if (orderedMatch != null) {
            val marker = orderedMatch.groupValues[1]
            val body = orderedMatch.groupValues[2].trimEnd()
            return RawListMarker(indent, ordered = true, marker = marker, text = body, taskChecked = null)
        }
        val unorderedMatch = UNORDERED_MARKER_REGEX.find(trimmed)
        if (unorderedMatch != null) {
            val marker = unorderedMatch.groupValues[1]
            val rawBody = unorderedMatch.groupValues[2].trimEnd()
            val taskMatch = TASK_PREFIX_REGEX.find(rawBody)
            return if (taskMatch != null) {
                val checked = taskMatch.groupValues[1].equals("x", ignoreCase = true)
                RawListMarker(
                    indentColumns = indent,
                    ordered = false,
                    marker = marker,
                    text = taskMatch.groupValues[2].trimEnd(),
                    taskChecked = checked,
                )
            } else {
                RawListMarker(indent, ordered = false, marker = marker, text = rawBody, taskChecked = null)
            }
        }
        return null
    }

    private data class ParsedBlock(val block: MarkdownBlock, val next: Int)

    private fun parseList(lines: List<String>, start: Int): ParsedBlock {
        val items = mutableListOf<MarkdownListItem>()
        val indentStack = mutableListOf<Int>()
        var i = start
        val n = lines.size

        while (i < n) {
            val line = lines[i]
            if (line.isBlank()) break
            val marker = parseListMarker(line)
            if (marker != null) {
                // Maintain a stack of observed indentation column widths so both 2-space
                // and 4-space nested lists step cleanly by 1 visual level per nesting tier.
                while (indentStack.isNotEmpty() && marker.indentColumns < indentStack.last()) {
                    indentStack.removeAt(indentStack.lastIndex)
                }
                if (indentStack.isEmpty() || marker.indentColumns > indentStack.last()) {
                    indentStack.add(marker.indentColumns)
                }
                val level = (indentStack.size - 1).coerceIn(0, MAX_VISUAL_INDENT_LEVEL)
                items.add(
                    MarkdownListItem(
                        ordered = marker.ordered,
                        marker = marker.marker,
                        text = marker.text,
                        indentLevel = level,
                        taskChecked = marker.taskChecked,
                    ),
                )
                i++
                continue
            }

            // Indented continuation line belonging to the current list item
            val lineIndent = leadingIndentColumns(line)
            if (items.isNotEmpty() && lineIndent > 0 && !startsNewBlock(lines, i)) {
                val last = items.removeAt(items.lastIndex)
                items.add(last.copy(text = "${last.text}\n${cleanLineBreak(line)}"))
                i++
                continue
            }
            break
        }
        return ParsedBlock(MarkdownBlock.ListBlock(items), i)
    }

    // --- Tables ---

    private fun parseTable(lines: List<String>, start: Int): ParsedBlock? {
        if (start + 1 >= lines.size) return null
        val headerLine = lines[start]
        if (!headerLine.contains('|')) return null
        val sepLine = lines[start + 1]
        if (!isTableSeparatorRow(sepLine)) return null

        val headers = splitTableCells(headerLine)
        val sepCells = splitTableCells(sepLine)
        if (headers.isEmpty() || sepCells.isEmpty()) return null
        if (sepCells.any { !it.contains('-') }) return null

        val colCount = headers.size
        val alignments = List(colCount) { idx ->
            val cell = sepCells.getOrNull(idx)?.trim().orEmpty()
            val left = cell.startsWith(":")
            val right = cell.endsWith(":")
            when {
                left && right -> TableAlignment.CENTER
                right -> TableAlignment.END
                else -> TableAlignment.START
            }
        }

        val rows = mutableListOf<List<String>>()
        var i = start + 2
        while (i < lines.size) {
            val rowLine = lines[i]
            if (rowLine.isBlank() || !rowLine.contains('|')) break
            if (parseFenceOpen(rowLine) != null || parseHeading(rowLine) != null) break
            val rawCells = splitTableCells(rowLine)
            val normalized = List(colCount) { idx -> rawCells.getOrNull(idx).orEmpty() }
            rows.add(normalized)
            i++
        }
        return ParsedBlock(MarkdownBlock.Table(headers, alignments, rows), i)
    }

    private fun isTableSeparatorRow(line: String): Boolean {
        if (!line.contains('-')) return false
        if (!line.contains('|') && line.trim().all { it == '-' }) return false
        return TABLE_SEP_REGEX.matches(line)
    }

    /** Splits a GFM table row into cells, ignoring `\|` escapes and pipes inside `` `code` `` spans. */
    private fun splitTableCells(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)

        val cells = mutableListOf<String>()
        val buf = StringBuilder()
        var inCode = false
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length && s[i + 1] == '|') {
                buf.append('|')
                i += 2
                continue
            }
            if (ch == '`') {
                inCode = !inCode
                buf.append(ch)
                i++
                continue
            }
            if (ch == '|' && !inCode) {
                cells.add(buf.toString().trim())
                buf.setLength(0)
                i++
                continue
            }
            buf.append(ch)
            i++
        }
        cells.add(buf.toString().trim())
        return cells
    }

    // --- Images ---

    private fun parseImageLine(line: String): MarkdownBlock.Image? {
        val m = IMAGE_LINE_REGEX.find(line.trim()) ?: return null
        val alt = m.groupValues[1]
        val url = (m.groupValues[2].ifEmpty { m.groupValues[3] }).trim()
        if (url.isEmpty()) return null
        return MarkdownBlock.Image(alt = alt, url = url)
    }

    // --- <details> fold ---

    private fun startsDetailsTag(line: String): Boolean {
        val t = line.trimStart().lowercase(Locale.US)
        return t.startsWith("<details") && (t.length == 8 || t[8] == '>' || t[8].isWhitespace())
    }

    private fun parseDetails(lines: List<String>, start: Int, depth: Int): ParsedBlock? {
        if (!startsDetailsTag(lines[start])) return null
        var end = start
        while (end < lines.size) {
            if (lines[end].contains("</details>", ignoreCase = true)) {
                val raw = lines.subList(start, end + 1).joinToString("\n").trim()
                val openEnd = raw.indexOf('>')
                val closeStart = raw.lastIndexOf("</details>", ignoreCase = true)
                if (openEnd < 0 || closeStart <= openEnd) return null
                val inner = raw.substring(openEnd + 1, closeStart).trim()
                var summary = ""
                var body = inner
                if (inner.startsWith("<summary", ignoreCase = true)) {
                    val sumOpenEnd = inner.indexOf('>')
                    val sumClose = inner.indexOf("</summary>", startIndex = sumOpenEnd + 1, ignoreCase = true)
                    if (sumOpenEnd > 0 && sumClose > sumOpenEnd) {
                        summary = inner.substring(sumOpenEnd + 1, sumClose)
                            .replace(HTML_TAG_STRIP_REGEX, "")
                            .trim()
                        body = inner.substring(sumClose + "</summary>".length).trim()
                    }
                }
                val innerBlocks = if (depth < MAX_QUOTE_DEPTH && body.isNotEmpty()) {
                    parseInternal(body, depth + 1)
                } else if (body.isNotEmpty()) {
                    listOf(MarkdownBlock.Paragraph(body))
                } else {
                    emptyList()
                }
                return ParsedBlock(MarkdownBlock.Details(summary, innerBlocks), end + 1)
            }
            end++
        }
        return null
    }
}
