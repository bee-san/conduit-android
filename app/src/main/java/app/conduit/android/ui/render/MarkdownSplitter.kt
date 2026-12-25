package app.conduit.android.ui.render

import app.conduit.android.data.GatewayMediaTags
import app.conduit.android.data.PagesApi
import java.util.Locale

/**
 * Splits a Markdown document into renderable segments: plain Markdown text,
 * math, Mermaid diagrams, standalone HTML pages, `::preview` cards and
 * published `::page`s.
 *
 * Line-oriented and O(n) so a 2 000-line code block or a 200-row table
 * splits in well under 200 ms. Malformed/unterminated constructs are left
 * as plain text rather than producing a partial segment.
 */
object MarkdownSplitter {
    fun split(input: String): List<MarkdownSegment> = splitMarkdown(input)
}

/** Top-level entry point used by tests and callers. */
fun splitMarkdown(input: String, files: Boolean = true, complete: Boolean = true): List<MarkdownSegment> =
    splitMarkdownImpl(input, files, complete)

fun splitMarkdownSegments(input: String): List<MarkdownSegment> = splitMarkdownImpl(input)

fun parseMarkdown(input: String): List<MarkdownSegment> = splitMarkdownImpl(input)

private fun splitMarkdownImpl(input: String, files: Boolean = true, complete: Boolean = true): List<MarkdownSegment> {
    val text = GatewayMediaTags.asMarkdown(input.replace("\r\n", "\n").replace("\r", "\n"), files, complete)
    val lines = text.split("\n")
    val out = mutableListOf<MarkdownSegment>()
    val textBuf = StringBuilder()

    fun flushText() {
        if (textBuf.isNotEmpty()) {
            out.add(TextSegment(textBuf.toString()))
            textBuf.setLength(0)
        }
    }

    var i = 0
    val n = lines.size
    while (i < n) {
        val line = lines[i]

        // Fenced code block (``` or ~~~, 3+ markers)
        val openFence = parseFenceOpen(line)
        if (openFence != null) {
            var j = i + 1
            var closed = false
            while (j < n) {
                if (isMatchingFenceClose(lines[j], openFence)) {
                    closed = true
                    break
                }
                j++
            }
            if (!closed) {
                // Unterminated fence: leave as text so the Markdown block parser
                // can render streaming code blocks cleanly without creating partial
                // Mermaid or Math WebViews.
                for (k in i until n) {
                    if (textBuf.isNotEmpty()) textBuf.append('\n')
                    textBuf.append(lines[k])
                }
                i = n
                continue
            }
            val lang = openFence.language.lowercase(Locale.US)
            val code = lines.subList(i + 1, j).joinToString("\n")
            when (lang) {
                "mermaid" -> {
                    flushText()
                    out.add(MermaidSegment(code))
                }
                "math", "latex", "katex" -> {
                    flushText()
                    out.add(MathSegment(code.trim(), display = true))
                }
                app.conduit.android.data.AgentWidgetSpec.FENCE_LANGUAGE -> {
                    val spec = app.conduit.android.data.AgentWidgetParse.parse(code)
                    if (spec != null) {
                        flushText()
                        out.add(WidgetSegment(spec, code))
                    } else {
                        for (k in i..j) {
                            if (textBuf.isNotEmpty()) textBuf.append('\n')
                            textBuf.append(lines[k])
                        }
                    }
                }
                app.conduit.android.data.MiniAppSpec.FENCE_LANGUAGE -> {
                    val spec = app.conduit.android.data.MiniAppParse.parse(code)
                    if (spec != null) {
                        flushText()
                        out.add(MiniAppSegment(spec))
                    } else {
                        for (k in i..j) {
                            if (textBuf.isNotEmpty()) textBuf.append('\n')
                            textBuf.append(lines[k])
                        }
                    }
                }
                else -> {
                    for (k in i..j) {
                        if (textBuf.isNotEmpty()) textBuf.append('\n')
                        textBuf.append(lines[k])
                    }
                }
            }
            i = j + 1
            continue
        }

        // A Hermes MEDIA:<path> tag, rewritten above: a video without a label
        // is its own segment; anything else is a Markdown picture, kept whole
        // so a `$` in its path isn't read as math.
        TAG_PICTURE_LINE.matchEntire(line)?.let { match ->
            val (name, path) = match.destructured
            if (GatewayMediaTags.isVideo(path) && name == GatewayMediaTags.pictureName(path)) {
                flushText()
                out.add(VideoSegment(path))
            } else {
                if (textBuf.isNotEmpty()) textBuf.append('\n')
                textBuf.append(line)
            }
            i++
            continue
        }

        // ::preview directive
        val preview = parsePreview(line.trim())
        if (preview != null) {
            flushText()
            out.add(preview)
            i++
            continue
        }

        // ::page directive
        val page = parsePage(line.trim())
        if (page != null) {
            flushText()
            out.add(page)
            i++
            continue
        }

        // Where a board goes in the reply: its cards already draw from the tool call.
        if (BOARD_LINE_REGEX.matches(line.trim())) {
            i++
            continue
        }

        // Block math $$ ... $$
        if (line.trim().startsWith("$$")) {
            val trimmed = line.trim()
            if (trimmed.length > 4 && trimmed.endsWith("$$") && trimmed.indexOf("$$", 2) > 2) {
                val latex = trimmed.substring(2, trimmed.length - 2).trim()
                flushText()
                out.add(MathSegment(latex, display = true))
                i++
                continue
            }
            var j = i + 1
            var closed2 = false
            while (j < n) {
                val closeTrimmed = lines[j].trim()
                if (closeTrimmed == "$$" || closeTrimmed.endsWith("$$")) {
                    closed2 = true
                    break
                }
                j++
            }
            if (!closed2) {
                if (textBuf.isNotEmpty()) textBuf.append('\n')
                textBuf.append(line)
                i++
                continue
            }
            val bodyLines = mutableListOf<String>()
            val openRest = trimmed.removePrefix("$$").trim()
            if (openRest.isNotEmpty()) bodyLines.add(openRest)
            if (j > i + 1) bodyLines.addAll(lines.subList(i + 1, j))
            val closeRest = lines[j].trim().removeSuffix("$$").trim()
            if (closeRest.isNotEmpty()) bodyLines.add(closeRest)
            val latex = bodyLines.joinToString("\n").trim()
            flushText()
            out.add(MathSegment(latex, display = true))
            i = j + 1
            continue
        }

        // Block math \[ ... \]
        if (line.trim().startsWith("\\[")) {
            val trimmed = line.trim()
            if (trimmed.endsWith("\\]") && trimmed.length > 4) {
                val latex = trimmed.substring(2, trimmed.length - 2).trim()
                flushText()
                out.add(MathSegment(latex, display = true))
                i++
                continue
            }
            var j = i + 1
            var closed2 = false
            while (j < n) {
                if (lines[j].trim().endsWith("\\]")) {
                    closed2 = true
                    break
                }
                j++
            }
            if (!closed2) {
                if (textBuf.isNotEmpty()) textBuf.append('\n')
                textBuf.append(line)
                i++
                continue
            }
            val bodyLines = mutableListOf<String>()
            val openRest = trimmed.removePrefix("\\[").trim()
            if (openRest.isNotEmpty()) bodyLines.add(openRest)
            if (j > i + 1) bodyLines.addAll(lines.subList(i + 1, j))
            val closeRest = lines[j].trim().removeSuffix("\\]").trim()
            if (closeRest.isNotEmpty()) bodyLines.add(closeRest)
            val latex = bodyLines.joinToString("\n").trim()
            flushText()
            out.add(MathSegment(latex, display = true))
            i = j + 1
            continue
        }

        // Standalone HTML page / rich visual widget (e.g. <!doctype html>, <html>, <svg>, <canvas>)
        // Never trigger on inline prose HTML like <u>, <b>, <i>, <p>, <ul>, <ol>, <br>, <details>.
        val htmlSpan = tryCollectHtmlPage(lines, i)
        if (htmlSpan != null) {
            flushText()
            val html = lines.subList(i, htmlSpan).joinToString("\n").trim()
            out.add(HtmlSegment(html))
            i = htmlSpan
            continue
        }

        // Inline math splitting on this line (currency-safe)
        val inlineParts = splitInlineMath(line)
        if (inlineParts.size == 1 && inlineParts[0] is TextSegment && inlineParts[0].raw == line) {
            if (textBuf.isNotEmpty()) textBuf.append('\n')
            textBuf.append(line)
        } else {
            flushText()
            for (p in inlineParts) {
                when (p) {
                    is TextSegment -> {
                        if (textBuf.isNotEmpty() && !textBuf.endsWith("\n")) textBuf.append('\n')
                        textBuf.append(p.text)
                    }
                    else -> {
                        flushText()
                        out.add(p)
                    }
                }
            }
        }
        i++
    }

    flushText()

    val result = out.filter { seg ->
        when (seg) {
            is TextSegment -> seg.text.isNotBlank() || out.size == 1
            else -> true
        }
    }
    // Words that left nothing were only a board's line.
    return result.ifEmpty { listOf(TextSegment(if (text.isBlank()) text else "")) }
}

private data class FenceOpen(val char: Char, val length: Int, val language: String)

private fun parseFenceOpen(line: String): FenceOpen? {
    val t = line.trimStart()
    if (t.length < 3) return null
    val ch = t[0]
    if (ch != '`' && ch != '~') return null
    var len = 0
    while (len < t.length && t[len] == ch) len++
    if (len < 3) return null
    val rest = t.substring(len).trim()
    // Backtick info strings cannot contain backticks (that's an inline code span).
    if (ch == '`' && rest.contains('`')) return null
    val lang = rest.takeWhile { !it.isWhitespace() }
    return FenceOpen(ch, len, lang)
}

private fun isMatchingFenceClose(line: String, open: FenceOpen): Boolean {
    val t = line.trimStart()
    if (t.length < open.length || t[0] != open.char) return false
    var len = 0
    while (len < t.length && t[len] == open.char) len++
    if (len < open.length) return false
    return t.substring(len).isBlank()
}

/** The line [GatewayMediaTags.asMarkdown] writes for a tag. */
private val TAG_PICTURE_LINE = Regex("""!\[([^\]]*)]\(<([^>]+)>\)""")

private val PREVIEW_LINE_REGEX = Regex("""^::preview\{(.*)\}\s*$""")
private val PREVIEW_FILE_REGEX = Regex("""file\s*=\s*(?:"([^"]*)"|'([^']*)')""")
private val PREVIEW_HTML_REGEX = Regex("""html\s*=\s*(?:"([^"]*)"|'([^']*)')""")
private val PREVIEW_PATH_REGEX = Regex("""path\s*=\s*(?:"([^"]*)"|'([^']*)')""")

private val BOARD_LINE_REGEX = Regex("""^::conduit-board\{\s*id\s*=\s*["'][^"']*["']\s*\}$""")

private val PAGE_LINE_REGEX = Regex("""^::page\{(.*)\}$""")
private val PAGE_ATTRIBUTE_REGEX = Regex("""(?<![\w-])(id|v)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=]+)(?!\S))""")

/**
 * `::page{id="…"}`, or with a version `::page{id="…" v="2"}` (the plugin's `page_store.directive`), quoted or
 * bare. A version that is no whole number leaves the line as text: read as left out, it would draw the current
 * page for a reply that named another (iOS `PageDirective`).
 */
private fun parsePage(line: String): PageSegment? {
    val body = PAGE_LINE_REGEX.find(line)?.groupValues?.get(1) ?: return null
    val attributes = PAGE_ATTRIBUTE_REGEX.findAll(body)
        .associate { it.groupValues[1] to it.groupValues.drop(2).joinToString("").trim() }
    val id = attributes["id"]?.takeIf(PagesApi::isPageId) ?: return null
    val version = attributes["v"] ?: return PageSegment(id, null)
    return version.toIntOrNull()?.takeIf { it > 0 }?.let { PageSegment(id, it) }
}

private fun parsePreview(line: String): PreviewSegment? {
    // ::preview{file="..."} or ::preview{html="..."}; attributes are
    // key="value" or key='value' (iOS TranscriptDirectives.swift:37-39).
    val m = PREVIEW_LINE_REGEX.find(line) ?: return null
    val attrs = m.groupValues[1]
    var path: String? = null
    var html: String? = null
    PREVIEW_FILE_REGEX.find(attrs)?.let { match ->
        path = (match.groupValues[2].ifEmpty { match.groupValues[1] }).trim()
    }
    PREVIEW_HTML_REGEX.find(attrs)?.let { match ->
        html = (match.groupValues[2].ifEmpty { match.groupValues[1] }).trim()
    }
    if (path == null && html == null) {
        PREVIEW_PATH_REGEX.find(attrs)?.let { match ->
            path = (match.groupValues[2].ifEmpty { match.groupValues[1] }).trim()
        }
    }
    if (path.isNullOrEmpty() && html.isNullOrEmpty()) return null
    return PreviewSegment(path = path, html = html)
}

/** Tags that unambiguously start a standalone HTML page or rich graphical embed. */
private val DOCUMENT_HTML_TAGS = setOf("html", "svg", "canvas", "iframe", "style")

/**
 * Container tags that only form an [HtmlSegment] when balanced and structured like
 * real HTML (e.g. a styled `<div>` widget or an HTML `<table>`), never prose markup.
 */
private val CONTAINER_HTML_TAGS = setOf("div", "table", "section", "article", "form")

/** HTML5 void elements that never have a closing tag. */
private val VOID_HTML_TAGS = setOf(
    "area", "base", "br", "col", "embed", "hr", "img", "input",
    "link", "meta", "param", "source", "track", "wbr",
)

private val HTML_LINE_START_REGEX = Regex("""^<([a-zA-Z][a-zA-Z0-9]*)(?=[\s>/]|$)""")
private val HTML_TAG_TOKEN_REGEX = Regex("""<(/)?([a-zA-Z][a-zA-Z0-9]*)(?:\s[^<>]*?)?(/)?>""")

/**
 * If [lines] at [start] begins a genuine standalone HTML page or balanced HTML widget,
 * returns the exclusive end line index; otherwise returns `null` so it stays Markdown text.
 */
private fun tryCollectHtmlPage(lines: List<String>, start: Int): Int? {
    val t = lines[start].trimStart()
    if (!t.startsWith("<")) return null
    val lower = t.lowercase(Locale.US)
    val isDoctype = lower.startsWith("<!doctype html")
    val tagName = if (isDoctype) {
        "html"
    } else {
        HTML_LINE_START_REGEX.find(t)?.groupValues?.getOrNull(1)?.lowercase(Locale.US) ?: return null
    }
    val isDocumentTag = isDoctype || tagName in DOCUMENT_HTML_TAGS
    val isContainerTag = tagName in CONTAINER_HTML_TAGS
    if (!isDocumentTag && !isContainerTag) return null

    // For container tags like <div> or <table>, require real HTML attributes or
    // nested HTML markup (not a bare accidental tag in prose).
    if (isContainerTag && !looksLikeRichHtmlContainer(lines, start, tagName)) return null

    val n = lines.size
    var i = start
    var depth = 0
    var seenOpen = false
    val maxLines = 4_000
    while (i < n && i - start < maxLines) {
        val line = lines[i]
        for (match in HTML_TAG_TOKEN_REGEX.findAll(line)) {
            val isClosing = match.groupValues[1] == "/"
            val name = match.groupValues[2].lowercase(Locale.US)
            val isSelfClosing = match.groupValues[3] == "/"
            if (isSelfClosing || (!isClosing && name in VOID_HTML_TAGS)) continue
            if (isClosing) {
                depth--
            } else {
                depth++
                seenOpen = true
            }
        }
        i++
        if (seenOpen && depth <= 0) {
            return i
        }
    }
    // Document tags (<!doctype html> / <html>) may omit </html>, so accept if it really started a page.
    // Container tags (<div> / <table>) MUST balance — never swallow the rest of a Markdown reply!
    return if (isDoctype) i else null
}

private fun looksLikeRichHtmlContainer(lines: List<String>, start: Int, rootTag: String): Boolean {
    val firstLine = lines[start].trimStart()
    // Styled/classed containers (e.g. <div style="..."> or <table class="...">) or HTML tables with <tr>/<td>
    if (firstLine.contains("style=", ignoreCase = true) || firstLine.contains("class=", ignoreCase = true)) {
        return true
    }
    if (rootTag == "table") {
        val lookaheadEnd = minOf(lines.size, start + 6)
        for (k in start until lookaheadEnd) {
            val l = lines[k].lowercase(Locale.US)
            if (l.contains("<tr") || l.contains("<thead") || l.contains("<tbody") || l.contains("<td") || l.contains("<th")) {
                return true
            }
        }
        return false
    }
    if (rootTag == "form") {
        val lookaheadEnd = minOf(lines.size, start + 6)
        for (k in start until lookaheadEnd) {
            val l = lines[k].lowercase(Locale.US)
            if (l.contains("<input") || l.contains("<button") || l.contains("<select") || l.contains("<label")) {
                return true
            }
        }
        return false
    }
    // Bare <div>/<section>/<article> without attributes is only treated as HTML if it contains
    // another HTML tag rather than pure Markdown prose.
    val lookaheadEnd = minOf(lines.size, start + 4)
    val closeTag = "</$rootTag>"
    for (k in start until lookaheadEnd) {
        val l = lines[k]
        for (m in HTML_TAG_TOKEN_REGEX.findAll(l)) {
            val name = m.groupValues[2].lowercase(Locale.US)
            if (name != rootTag && name !in INLINE_PROSE_TAGS) return true
        }
        if (k > start && l.contains(closeTag, ignoreCase = true)) break
    }
    return false
}

private val INLINE_PROSE_TAGS = setOf(
    "b", "strong", "i", "em", "u", "ins", "s", "del", "strike", "mark", "kbd", "code", "sup", "sub", "br", "a", "span",
)

private fun splitInlineMath(line: String): List<MarkdownSegment> {
    val result = mutableListOf<MarkdownSegment>()
    val buf = StringBuilder()
    var i = 0
    val s = line
    val n = s.length
    while (i < n) {
        // Escaped dollar sign \$ stays literal text (handled by inline Markdown unescaper).
        if (s[i] == '\\' && i + 1 < n && s[i + 1] == '$') {
            buf.append("\\$")
            i += 2
            continue
        }
        // Inline code span: copy verbatim so `$` or `\(` inside backticks never triggers math.
        if (s[i] == '`') {
            var run = i
            while (run < n && s[run] == '`') run++
            val bt = s.substring(i, run)
            var j = s.indexOf(bt, run)
            j = if (j < 0) n else j + bt.length
            buf.append(s, i, j)
            i = j
            continue
        }
        // \( ... \)
        if (i + 1 < n && s[i] == '\\' && s[i + 1] == '(') {
            val end = s.indexOf("\\)", i + 2)
            if (end > i + 2) {
                if (buf.isNotEmpty()) {
                    result.add(TextSegment(buf.toString()))
                    buf.setLength(0)
                }
                result.add(MathSegment(s.substring(i + 2, end).trim(), display = false))
                i = end + 2
                continue
            }
        }
        // \[ ... \] inline
        if (i + 1 < n && s[i] == '\\' && s[i + 1] == '[') {
            val end = s.indexOf("\\]", i + 2)
            if (end > i + 2) {
                if (buf.isNotEmpty()) {
                    result.add(TextSegment(buf.toString()))
                    buf.setLength(0)
                }
                result.add(MathSegment(s.substring(i + 2, end).trim(), display = true))
                i = end + 2
                continue
            }
        }
        // Currency-safe single-dollar inline math: $ ... $
        // Follows Pandoc / KaTeX rules so "$50 and $100", "$10-$20", "$HOME/$USER" stay text.
        if (s[i] == '$' && isValidMathOpenDollar(s, i)) {
            val end = findClosingMathDollar(s, i + 1)
            if (end > i + 1) {
                val latex = s.substring(i + 1, end)
                if (buf.isNotEmpty()) {
                    result.add(TextSegment(buf.toString()))
                    buf.setLength(0)
                }
                result.add(MathSegment(latex, display = false))
                i = end + 1
                continue
            }
        }
        buf.append(s[i])
        i++
    }
    if (buf.isNotEmpty()) result.add(TextSegment(buf.toString()))
    if (result.isEmpty()) result.add(TextSegment(line))
    return result
}

private fun isValidMathOpenDollar(s: String, idx: Int): Boolean {
    val n = s.length
    if (idx + 1 >= n) return false
    // Must not be part of $$ or preceded by \ or an alphanumeric character (e.g. USD$50).
    if (idx > 0 && (s[idx - 1] == '$' || s[idx - 1] == '\\' || s[idx - 1].isLetterOrDigit())) return false
    val next = s[idx + 1]
    // Opening $ cannot be followed by whitespace or another $.
    if (next == '$' || next.isWhitespace()) return false
    return true
}

private fun findClosingMathDollar(s: String, start: Int): Int {
    val n = s.length
    var j = start
    while (j < n) {
        val ch = s[j]
        if (ch == '\\' && j + 1 < n) {
            j += 2
            continue
        }
        if (ch == '`') {
            // Do not match across an inline code span.
            return -1
        }
        if (ch == '$') {
            // Closing $ cannot be preceded by whitespace, nor immediately followed by
            // another $ or an alphanumeric char (blocks "$50-$100", "$50/$100", "$HOME/$USER").
            val prev = s[j - 1]
            val followedByAlnumOrDollar = j + 1 < n && (s[j + 1].isLetterOrDigit() || s[j + 1] == '$')
            if (!prev.isWhitespace() && !followedByAlnumOrDollar) {
                return j
            }
            // If this $ failed as a closing delimiter (e.g. "$50 and $100"), abort this
            // candidate rather than pairing with a third $ further down the line.
            return -1
        }
        j++
    }
    return -1
}
