package app.conduit.android.ui.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.conduit.android.data.BotWorkLinks
import app.conduit.android.data.isWebLink
import app.conduit.android.launch.ConduitBotLink
import app.conduit.android.launch.ConduitSessionLink
import app.conduit.android.launch.VoiceSettingsLinkBus
import java.util.Locale

/**
 * Theme- and surface-aware colors for inline Markdown spans.
 * Pure data so Dark, Light, and accent-bubble (`usesAccentSurface = true`) palettes
 * are directly testable on the JVM.
 */
data class InlineMarkdownPalette(
    val textColor: Color,
    val linkColor: Color,
    val inlineCodeColor: Color,
    val inlineCodeBackground: Color,
    val markBackground: Color,
    val inlineCodeFontSize: TextUnit = 15.5.sp,
    /** Text from outside Conduit (an Inbox feed report): only `http` and `https` become links. */
    val webLinksOnly: Boolean = false,
) {
    companion object {
        fun create(
            textColor: Color,
            accentColor: Color,
            attentionColor: Color,
            isDark: Boolean,
            usesAccentSurface: Boolean,
            inlineCodeFontSize: TextUnit = 15.5.sp,
        ): InlineMarkdownPalette = InlineMarkdownPalette(
            textColor = textColor,
            linkColor = if (usesAccentSurface) textColor else accentColor,
            inlineCodeColor = textColor,
            inlineCodeBackground = when {
                usesAccentSurface -> Color.White.copy(alpha = 0.18f)
                isDark -> accentColor.copy(alpha = 0.14f)
                else -> accentColor.copy(alpha = 0.10f)
            },
            markBackground = if (usesAccentSurface) {
                Color.White.copy(alpha = 0.24f)
            } else {
                attentionColor.copy(alpha = if (isDark) 0.28f else 0.24f)
            },
            inlineCodeFontSize = inlineCodeFontSize,
        )
    }
}

/**
 * Linear-time, recursive-descent inline Markdown & safe inline-HTML parser.
 *
 * Produces a Compose [AnnotatedString] supporting bold, italic, bold+italic,
 * strikethrough, inline code, links, autolinks, backslash escapes, HTML entities,
 * and inline HTML tags (`<u>`, `<ins>`, `<b>`, `<strong>`, `<i>`, `<em>`, `<s>`,
 * `<del>`, `<strike>`, `<mark>`, `<code>`, `<kbd>`, `<sup>`, `<sub>`, `<br>`, `<a>`).
 *
 * Hand-scanned without backtracking regexes so arbitrarily long or malformed streaming
 * inputs never stack-overflow or stall.
 */
object InlineMarkdownParser {

    private const val MAX_DEPTH = 4
    private const val ESCAPABLE_CHARS = """\*_~`[]()<>#$|\\!+-."""
    private val SAFE_URL_SCHEMES = setOf("http", "https", "mailto", "tel")

    /**
     * Hermes Desktop's ` @session:<profile>/<id>` reference the conduit_push
     * plugin writes right after a workstream's `conduit://session` link
     * (`events.py::_WORK_LINK_DESKTOP_REF`, same pattern). iOS leaves it out;
     * here it would read as a raw id (#167). Next-line refs only match when
     * alone on their line so following prose is never merged.
     */
    private const val DESKTOP_REF_BODY =
        """@session:(?:[A-Za-z0-9][A-Za-z0-9_-]{0,63}/)?([A-Za-z0-9_.:-]*[A-Za-z0-9_])"""

    private val DESKTOP_SESSION_REF = Regex(
        """[ \t]*$DESKTOP_REF_BODY(?![A-Za-z0-9_/]|[.:-][A-Za-z0-9_])""" +
            """|[ \t]*\r?\n[ \t]*$DESKTOP_REF_BODY[ \t]*(?=\r?\n|$)""",
    )

    private val INLINE_HTML_TAGS = setOf(
        "u", "ins", "b", "strong", "i", "em", "s", "del", "strike",
        "mark", "code", "kbd", "sup", "sub", "a", "span", "p", "div",
    )

    private val HREF_ATTR_REGEX = Regex("""href\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)

    fun parse(
        text: String,
        palette: InlineMarkdownPalette,
        codeSpans: MutableList<IntRange>? = null,
    ): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString("")
        val linkStyle = TextLinkStyles(
            style = SpanStyle(
                color = palette.linkColor,
                textDecoration = TextDecoration.Underline,
            ),
        )
        return buildAnnotatedString {
            appendInline(
                s = text,
                start = 0,
                end = text.length,
                palette = palette,
                linkStyle = linkStyle,
                depth = 0,
                activeDecorations = emptySet(),
                codeSpans = codeSpans,
            )
        }
    }

    private fun AnnotatedString.Builder.appendInline(
        s: String,
        start: Int,
        end: Int,
        palette: InlineMarkdownPalette,
        linkStyle: TextLinkStyles,
        depth: Int,
        activeDecorations: Set<TextDecoration>,
        codeSpans: MutableList<IntRange>?,
    ) {
        var i = start
        while (i < end) {
            val ch = s[i]

            // 1. Backslash escape
            if (ch == '\\' && i + 1 < end && s[i + 1] in ESCAPABLE_CHARS) {
                append(s[i + 1])
                i += 2
                continue
            }

            // 2. Inline code span (`code` or ``code with ` inside``)
            if (ch == '`') {
                var ticks = 0
                while (i + ticks < end && s[i + ticks] == '`') ticks++
                val close = findClosingBackticks(s, i + ticks, end, ticks)
                if (close >= 0) {
                    var inner = s.substring(i + ticks, close)
                    if (inner.length >= 2 && inner.startsWith(' ') && inner.endsWith(' ') && inner.any { it != ' ' }) {
                        inner = inner.substring(1, inner.length - 1)
                    }
                    val spanStart = length
                    append(inner)
                    addStyle(
                        SpanStyle(
                            color = palette.inlineCodeColor,
                            background = palette.inlineCodeBackground,
                            fontFamily = FontFamily.Monospace,
                            fontSize = palette.inlineCodeFontSize,
                        ),
                        spanStart,
                        length,
                    )
                    codeSpans?.add(spanStart until length)
                    i = close + ticks
                    continue
                }
                append(s, i, i + ticks)
                i += ticks
                continue
            }

            // 3. Inline HTML tag or angle-bracket autolink (<https://...>, <u>...</u>, <br>, etc.)
            if (ch == '<') {
                val autolinkEnd = tryConsumeAngleAutolink(s, i, end, palette, linkStyle)
                if (autolinkEnd > i) {
                    i = autolinkEnd
                    continue
                }
                val htmlEnd = tryConsumeInlineHtml(s, i, end, palette, linkStyle, depth, activeDecorations, codeSpans)
                if (htmlEnd > i) {
                    i = htmlEnd
                    continue
                }
            }

            // 4. Inline image ![alt](url) appearing mid-paragraph
            if (ch == '!' && i + 1 < end && s[i + 1] == '[') {
                val parsed = parseMarkdownLink(s, i + 1, end)
                if (parsed != null) {
                    val label = s.substring(parsed.labelStart, parsed.labelEnd).ifBlank { parsed.url }
                    val safeUrl = sanitizeUrl(parsed.url, palette)
                    if (safeUrl != null) {
                        pushLink(LinkAnnotation.Url(safeUrl, linkStyle))
                        pushStringAnnotation(tag = "URL", annotation = safeUrl)
                        append(label)
                        pop()
                        pop()
                    } else {
                        append(label)
                    }
                    i = parsed.nextIndex
                    continue
                }
            }

            // 5. Markdown link [label](url)
            if (ch == '[') {
                val parsed = parseMarkdownLink(s, i, end)
                if (parsed != null) {
                    val safeUrl = sanitizeUrl(parsed.url, palette)
                    val nextDec = activeDecorations + TextDecoration.Underline
                    if (safeUrl != null) {
                        pushLink(LinkAnnotation.Url(safeUrl, linkStyle))
                        pushStringAnnotation(tag = "URL", annotation = safeUrl)
                        if (depth < MAX_DEPTH) {
                            appendInline(s, parsed.labelStart, parsed.labelEnd, palette, linkStyle, depth + 1, nextDec, codeSpans)
                        } else {
                            append(s, parsed.labelStart, parsed.labelEnd)
                        }
                        pop()
                        pop()
                    } else {
                        if (depth < MAX_DEPTH) {
                            appendInline(s, parsed.labelStart, parsed.labelEnd, palette, linkStyle, depth + 1, activeDecorations, codeSpans)
                        } else {
                            append(s, parsed.labelStart, parsed.labelEnd)
                        }
                    }
                    i = parsed.nextIndex
                    val sessionLink = safeUrl?.let(ConduitSessionLink::parse)
                    if (sessionLink != null) {
                        i = skipDesktopSessionRef(s, i, end, sessionLink.sessionId)
                    }
                    continue
                }
            }

            // 6. Bold+Italic / Bold / Italic with * or _
            if ((ch == '*' || ch == '_') && depth < MAX_DEPTH) {
                val consumed = tryConsumeEmphasis(s, i, end, ch, palette, linkStyle, depth, activeDecorations, codeSpans)
                if (consumed > i) {
                    i = consumed
                    continue
                }
            }

            // 7. Strikethrough ~~...~~
            if (ch == '~' && i + 1 < end && s[i + 1] == '~' && depth < MAX_DEPTH) {
                val close = findClosingDelimiter(s, i + 2, end, "~~", checkWordBoundary = false)
                if (close > i + 2) {
                    val spanStart = length
                    val nextDec = activeDecorations + TextDecoration.LineThrough
                    appendInline(s, i + 2, close, palette, linkStyle, depth + 1, nextDec, codeSpans)
                    addStyle(SpanStyle(textDecoration = combineDecorations(nextDec)), spanStart, length)
                    i = close + 2
                    continue
                }
            }

            // 8. Bare http:// or https:// autolink
            if (ch == 'h' && (startsWithAt(s, i, end, "https://") || startsWithAt(s, i, end, "http://"))) {
                val prevIsWord = i > start && s[i - 1].isLetterOrDigit()
                if (!prevIsWord) {
                    val urlEnd = scanBareUrlEnd(s, i, end)
                    if (urlEnd > i + 8) {
                        val url = s.substring(i, urlEnd)
                        pushLink(LinkAnnotation.Url(url, linkStyle))
                        pushStringAnnotation(tag = "URL", annotation = url)
                        append(url)
                        pop()
                        pop()
                        i = urlEnd
                        continue
                    }
                }
            }

            // 9. HTML entity (&amp;, &lt;, &gt;, &quot;, &#39;, &nbsp;, etc.)
            if (ch == '&') {
                val entity = tryDecodeEntity(s, i, end)
                if (entity != null) {
                    append(entity.decoded)
                    i = entity.nextIndex
                    continue
                }
            }

            append(ch)
            i++
        }
    }

    private fun combineDecorations(decorations: Set<TextDecoration>): TextDecoration = when (decorations.size) {
        0 -> TextDecoration.None
        1 -> decorations.first()
        else -> TextDecoration.combine(decorations.toList())
    }

    private fun findClosingBackticks(s: String, start: Int, end: Int, count: Int): Int {
        var j = start
        while (j < end) {
            if (s[j] == '`') {
                var run = 0
                while (j + run < end && s[j + run] == '`') run++
                if (run == count) return j
                j += run
            } else {
                j++
            }
        }
        return -1
    }

    private fun AnnotatedString.Builder.tryConsumeEmphasis(
        s: String,
        start: Int,
        end: Int,
        marker: Char,
        palette: InlineMarkdownPalette,
        linkStyle: TextLinkStyles,
        depth: Int,
        activeDecorations: Set<TextDecoration>,
        codeSpans: MutableList<IntRange>?,
    ): Int {
        val isUnderscore = marker == '_'
        if (isUnderscore && start > 0 && (s[start - 1].isLetterOrDigit() || s[start - 1] == '_')) return start

        var run = 0
        while (start + run < end && s[start + run] == marker && run < 3) run++

        // Try longest delimiter first: 3 (bold+italic), then 2 (bold), then 1 (italic).
        // When run == 3 and there is no closing 3-marker run (e.g. "***bold** italic*"),
        // skip len == 2 so len == 1 wraps the inner "**bold**" cleanly.
        for (len in run downTo 1) {
            if (len == 2 && run == 3) continue
            if (start + len >= end) continue
            // Opening delimiter must not be immediately followed by whitespace
            if (s[start + len].isWhitespace()) continue
            val delim = if (len == 3) "$marker$marker$marker" else if (len == 2) "$marker$marker" else "$marker"
            val close = findClosingDelimiter(s, start + len, end, delim, checkWordBoundary = isUnderscore)
            if (close > start + len) {
                val spanStart = length
                appendInline(s, start + len, close, palette, linkStyle, depth + 1, activeDecorations, codeSpans)
                val style = when (len) {
                    3 -> SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                    2 -> SpanStyle(fontWeight = FontWeight.Bold)
                    else -> SpanStyle(fontStyle = FontStyle.Italic)
                }
                addStyle(style, spanStart, length)
                return close + len
            }
        }
        return start
    }

    private fun findClosingDelimiter(
        s: String,
        start: Int,
        end: Int,
        delim: String,
        checkWordBoundary: Boolean,
    ): Int {
        val dLen = delim.length
        val dChar = delim[0]
        var j = start
        while (j + dLen <= end) {
            val ch = s[j]
            if (ch == '\\' && j + 1 < end) {
                j += 2
                continue
            }
            // Skip inline code spans so `*` inside `` `a*b` `` never closes emphasis prematurely.
            if (ch == '`') {
                var ticks = 0
                while (j + ticks < end && s[j + ticks] == '`') ticks++
                val close = findClosingBackticks(s, j + ticks, end, ticks)
                j = if (close >= 0) close + ticks else j + ticks
                continue
            }
            if (ch == dChar && startsWithAt(s, j, end, delim)) {
                val prevIsSpace = j > start && s[j - 1].isWhitespace()
                val afterIdx = j + dLen
                // For `**bold *italic***`: when matching `**` against a 3-marker run `***`,
                // leave the first `*` inside to close `*italic*` and close `**` at `j + 1`.
                if (dLen == 2 && afterIdx < end && s[afterIdx] == dChar) {
                    val shiftedAfter = j + 3
                    val shiftedNextIsWord = checkWordBoundary && shiftedAfter < end && s[shiftedAfter].isLetterOrDigit()
                    if (!shiftedNextIsWord) return j + 1
                }
                // For single `*` inside `**`, skip over `**` pairs unless this closes `***`
                if (dLen == 1 && afterIdx < end && s[afterIdx] == dChar) {
                    // If it's a double marker (e.g. `**bold**` nested inside `*italic*`), skip the pair
                    // unless there are 3 markers (e.g. `*italic **bold***`).
                    if (!(afterIdx + 1 < end && s[afterIdx + 1] == dChar)) {
                        j += 2
                        continue
                    }
                }
                val nextIsWord = checkWordBoundary && afterIdx < end && (s[afterIdx].isLetterOrDigit() || s[afterIdx] == '_')
                if (!prevIsSpace && !nextIsWord) {
                    return j
                }
            }
            j++
        }
        return -1
    }

    private fun AnnotatedString.Builder.tryConsumeAngleAutolink(
        s: String,
        start: Int,
        end: Int,
        palette: InlineMarkdownPalette,
        linkStyle: TextLinkStyles,
    ): Int {
        val close = s.indexOf('>', start + 1)
        if (close < 0 || close >= end) return start
        val inside = s.substring(start + 1, close)
        if (inside.any { it.isWhitespace() || it == '<' }) return start
        val safe = sanitizeUrl(inside, palette) ?: return start
        pushLink(LinkAnnotation.Url(safe, linkStyle))
        append(inside)
        pop()
        return close + 1
    }

    private fun AnnotatedString.Builder.tryConsumeInlineHtml(
        s: String,
        start: Int,
        end: Int,
        palette: InlineMarkdownPalette,
        linkStyle: TextLinkStyles,
        depth: Int,
        activeDecorations: Set<TextDecoration>,
        codeSpans: MutableList<IntRange>?,
    ): Int {
        val tagEnd = s.indexOf('>', start + 1)
        if (tagEnd < 0 || tagEnd >= end) return start
        val tagContent = s.substring(start + 1, tagEnd).trim()
        if (tagContent.isEmpty() || tagContent.startsWith('/')) return start

        val isSelfClosing = tagContent.endsWith('/')
        val cleanContent = if (isSelfClosing) tagContent.dropLast(1).trimEnd() else tagContent
        val tagName = cleanContent.takeWhile { it.isLetterOrDigit() }.lowercase(Locale.US)
        if (tagName.isEmpty()) return start

        // <br>, <br/>, <br />
        if (tagName == "br" && cleanContent.length == 2) {
            append('\n')
            return tagEnd + 1
        }

        if (tagName !in INLINE_HTML_TAGS) return start
        // Ensure what follows tagName is end-of-tag or whitespace (so `<user>` isn't matched as `<u>`).
        if (cleanContent.length > tagName.length && !cleanContent[tagName.length].isWhitespace()) {
            return start
        }

        val closeRange = findMatchingCloseTag(s, tagEnd + 1, end, tagName) ?: return start
        val innerStart = tagEnd + 1
        val innerEnd = closeRange.first
        val nextIndex = closeRange.second

        when (tagName) {
            "code", "kbd" -> {
                val spanStart = length
                append(s, innerStart, innerEnd)
                addStyle(
                    SpanStyle(
                        color = palette.inlineCodeColor,
                        background = palette.inlineCodeBackground,
                        fontFamily = FontFamily.Monospace,
                        fontSize = palette.inlineCodeFontSize,
                    ),
                    spanStart,
                    length,
                )
                codeSpans?.add(spanStart until length)
            }
            "a" -> {
                val attrs = cleanContent.substring(tagName.length)
                val hrefMatch = HREF_ATTR_REGEX.find(attrs)
                val rawHref = hrefMatch?.let {
                    it.groupValues[1].ifEmpty { it.groupValues[2].ifEmpty { it.groupValues[3] } }
                }
                val safeUrl = rawHref?.let { sanitizeUrl(it, palette) }
                if (safeUrl != null) {
                    pushLink(LinkAnnotation.Url(safeUrl, linkStyle))
                    if (depth < MAX_DEPTH) {
                        appendInline(
                            s, innerStart, innerEnd, palette, linkStyle, depth + 1,
                            activeDecorations + TextDecoration.Underline, codeSpans,
                        )
                    } else {
                        append(s, innerStart, innerEnd)
                    }
                    pop()
                } else if (depth < MAX_DEPTH) {
                    appendInline(s, innerStart, innerEnd, palette, linkStyle, depth + 1, activeDecorations, codeSpans)
                } else {
                    append(s, innerStart, innerEnd)
                }
            }
            "span", "p", "div" -> {
                if (depth < MAX_DEPTH) {
                    appendInline(s, innerStart, innerEnd, palette, linkStyle, depth + 1, activeDecorations, codeSpans)
                } else {
                    append(s, innerStart, innerEnd)
                }
            }
            else -> {
                val nextDec = when (tagName) {
                    "u", "ins" -> activeDecorations + TextDecoration.Underline
                    "s", "del", "strike" -> activeDecorations + TextDecoration.LineThrough
                    else -> activeDecorations
                }
                val spanStyle = when (tagName) {
                    "u", "ins" -> SpanStyle(textDecoration = combineDecorations(nextDec))
                    "b", "strong" -> SpanStyle(fontWeight = FontWeight.Bold)
                    "i", "em" -> SpanStyle(fontStyle = FontStyle.Italic)
                    "s", "del", "strike" -> SpanStyle(textDecoration = combineDecorations(nextDec))
                    "mark" -> SpanStyle(background = palette.markBackground)
                    "sup" -> SpanStyle(
                        fontSize = palette.inlineCodeFontSize * 0.78f,
                        baselineShift = BaselineShift.Superscript,
                    )
                    "sub" -> SpanStyle(
                        fontSize = palette.inlineCodeFontSize * 0.78f,
                        baselineShift = BaselineShift.Subscript,
                    )
                    else -> SpanStyle()
                }
                val spanStart = length
                if (depth < MAX_DEPTH) {
                    appendInline(s, innerStart, innerEnd, palette, linkStyle, depth + 1, nextDec, codeSpans)
                } else {
                    append(s, innerStart, innerEnd)
                }
                addStyle(spanStyle, spanStart, length)
            }
        }
        return nextIndex
    }

    /** Finds the matching `</tagName>` respecting same-tag nesting. Returns (closeStart, closeEndExclusive). */
    private fun findMatchingCloseTag(s: String, start: Int, end: Int, tagName: String): Pair<Int, Int>? {
        var depth = 1
        var j = start
        val len = tagName.length
        while (j < end) {
            val lt = s.indexOf('<', j)
            if (lt < 0 || lt >= end) return null
            val gt = s.indexOf('>', lt + 1)
            if (gt < 0 || gt >= end) return null
            val inside = s.substring(lt + 1, gt).trim()
            if (inside.startsWith('/')) {
                val closeName = inside.substring(1).trim().lowercase(Locale.US)
                if (closeName == tagName) {
                    depth--
                    if (depth == 0) return lt to (gt + 1)
                }
            } else if (!inside.endsWith('/') && inside.length >= len) {
                val openName = inside.takeWhile { it.isLetterOrDigit() }.lowercase(Locale.US)
                if (openName == tagName && (inside.length == len || inside[len].isWhitespace())) {
                    depth++
                }
            }
            j = gt + 1
        }
        return null
    }

    private data class ParsedLink(
        val labelStart: Int,
        val labelEnd: Int,
        val url: String,
        val nextIndex: Int,
    )

    private fun parseMarkdownLink(s: String, start: Int, end: Int): ParsedLink? {
        if (start >= end || s[start] != '[') return null
        var bracketDepth = 1
        var j = start + 1
        while (j < end && bracketDepth > 0) {
            val ch = s[j]
            if (ch == '\\' && j + 1 < end) {
                j += 2
                continue
            }
            if (ch == '[') bracketDepth++
            else if (ch == ']') bracketDepth--
            if (bracketDepth > 0) j++
        }
        if (bracketDepth != 0) return null
        val labelEnd = j
        val openParen = labelEnd + 1
        if (openParen >= end || s[openParen] != '(') return null

        var k = openParen + 1
        while (k < end && s[k].isWhitespace()) k++
        if (k >= end) return null

        val urlStart: Int
        val urlEnd: Int
        if (s[k] == '<') {
            val closeAngle = s.indexOf('>', k + 1)
            if (closeAngle < 0 || closeAngle >= end) return null
            urlStart = k + 1
            urlEnd = closeAngle
            k = closeAngle + 1
            while (k < end && s[k] != ')') k++
            if (k >= end) return null
        } else {
            urlStart = k
            var parenDepth = 0
            while (k < end) {
                val ch = s[k]
                if (ch == '\\' && k + 1 < end) {
                    k += 2
                    continue
                }
                if (ch == '(') {
                    parenDepth++
                } else if (ch == ')') {
                    if (parenDepth == 0) break
                    parenDepth--
                } else if (ch.isWhitespace() && parenDepth == 0) {
                    break
                }
                k++
            }
            urlEnd = k
            // Skip optional title `"..."` or `'...'` before closing `)`
            while (k < end && s[k] != ')') {
                if (s[k] == '"' || s[k] == '\'') {
                    val q = s[k]
                    k++
                    while (k < end && s[k] != q) {
                        if (s[k] == '\\' && k + 1 < end) k += 2 else k++
                    }
                }
                if (k < end) k++
            }
            if (k >= end || s[k] != ')') return null
        }

        val url = s.substring(urlStart, urlEnd).trim()
        if (url.isEmpty()) return null
        return ParsedLink(
            labelStart = start + 1,
            labelEnd = labelEnd,
            url = url,
            nextIndex = k + 1,
        )
    }

    private fun scanBareUrlEnd(s: String, start: Int, end: Int): Int {
        var j = start
        while (j < end && !s[j].isWhitespace() && s[j] != '<' && s[j] != '>') {
            j++
        }
        // Trim trailing sentence punctuation while preserving balanced parentheses in URLs.
        while (j > start) {
            val last = s[j - 1]
            if (last in ".,;:!?'\"") {
                j--
            } else if (last == ')') {
                val sub = s.substring(start, j)
                if (sub.count { it == ')' } > sub.count { it == '(' }) j-- else break
            } else if (last == ']') {
                val sub = s.substring(start, j)
                if (sub.count { it == ']' } > sub.count { it == '[' }) j-- else break
            } else {
                break
            }
        }
        return j
    }

    private fun sanitizeUrl(raw: String, palette: InlineMarkdownPalette): String? {
        val trimmed = raw.trim()
        if (palette.webLinksOnly) return trimmed.takeIf(::isWebLink)
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return null
        val scheme = trimmed.substring(0, colon).lowercase(Locale.US)
        if (scheme in SAFE_URL_SCHEMES) return trimmed
        // Of the app's own links only a chat by id, a bot's chat (#167) or Voice settings opens from a message:
        // a model's reply must not offer a tappable conduit://connect sign-in.
        return trimmed.takeIf {
            ConduitSessionLink.parse(it) != null || ConduitBotLink.parse(it) != null || VoiceSettingsLinkBus.isLink(it)
        }
    }

    /** Past the matching Desktop reference right at [start], when one sits there and ends before [end]. */
    private fun skipDesktopSessionRef(s: String, start: Int, end: Int, sessionId: String): Int {
        if (start >= end) return start
        val match = DESKTOP_SESSION_REF.matchAt(s.substring(start, end), 0) ?: return start
        val refId = match.groupValues[1].ifEmpty { match.groupValues[2] }
        if (!BotWorkLinks.sessionIdsMatch(sessionId, refId)) return start
        return start + match.range.last + 1
    }

    private fun startsWithAt(s: String, offset: Int, end: Int, prefix: String): Boolean {
        if (offset + prefix.length > end) return false
        for (k in prefix.indices) {
            if (s[offset + k] != prefix[k]) return false
        }
        return true
    }

    private data class DecodedEntity(val decoded: String, val nextIndex: Int)

    private fun tryDecodeEntity(s: String, start: Int, end: Int): DecodedEntity? {
        val semi = s.indexOf(';', start + 1)
        if (semi < 0 || semi >= end || semi - start > 12) return null
        val body = s.substring(start + 1, semi)
        val decoded = when (body) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp" -> "\u00A0"
            "mdash" -> "\u2014"
            "ndash" -> "\u2013"
            "hellip" -> "\u2026"
            else -> {
                if (body.startsWith("#x", ignoreCase = true)) {
                    body.substring(2).toIntOrNull(16)?.let { code ->
                        if (code in 0x20..0x10FFFF) String(Character.toChars(code)) else null
                    }
                } else if (body.startsWith("#")) {
                    body.substring(1).toIntOrNull(10)?.let { code ->
                        if (code in 0x20..0x10FFFF) String(Character.toChars(code)) else null
                    }
                } else {
                    null
                }
            }
        } ?: return null
        return DecodedEntity(decoded, semi + 1)
    }
}
