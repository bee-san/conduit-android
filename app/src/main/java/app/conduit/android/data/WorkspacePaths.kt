package app.conduit.android.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * The Folder tab's paths and how a file opens, ported from iOS
 * `AppState.workspace*` (`AppState+Workspace.swift:190-280`) and
 * `WorkspaceFileKind` (V2WorkspaceViews.swift:1237-1272).
 *
 * Hermes gives a Windows host's paths with backslashes; a POSIX path's name
 * may itself hold one, so only a slash separates there (issue 2303).
 */
object WorkspacePaths {

    /** Whether [path] is a Windows path, whose backslashes are separators. */
    private fun windows(path: String): Boolean = !(path.startsWith("/") || path.startsWith("~"))

    /**
     * Whether the plugin reads [path] as it is. It strips white space from both
     * ends, so a change sent for "a.txt " would land on "a.txt".
     */
    fun isExact(path: String): Boolean = path.isNotEmpty() && !stripped(path.first()) && !stripped(path.last())

    /** Python's `str.strip` also takes U+0085, which Kotlin doesn't count as white space. */
    private fun stripped(char: Char): Boolean = char.isWhitespace() || char == '\u0085'

    /** The path with its trailing separators gone, but not below one character. */
    fun normalized(path: String): String {
        val windowsPath = windows(path)
        var trimmed = path
        while (trimmed.length > 1 && (trimmed.endsWith("/") || (windowsPath && trimmed.endsWith("\\")))) {
            trimmed = trimmed.dropLast(1)
        }
        return trimmed
    }

    /** Whether [path] is [folder] or inside it. */
    fun isIn(path: String, folder: String): Boolean {
        val base = normalized(folder)
        if (path == base) return true
        val separators = if (windows(base)) listOf("/", "\\") else listOf("/")
        return separators.any { separator ->
            path.startsWith(if (base.endsWith(separator)) base else base + separator)
        }
    }

    /** [path]'s last part, split as [isIn] splits. */
    fun name(path: String): String {
        val normalized = normalized(path.trim())
        if (normalized.isEmpty()) return normalized
        val separators = if (windows(normalized)) listOf('/', '\\') else listOf('/')
        val cut = normalized.indexOfLast { it in separators }
        return if (cut < 0) normalized else normalized.substring(cut + 1)
    }

    /** The folder holding [path], or null at the top of a disk or home folder. */
    fun parent(path: String): String? {
        val normalized = normalized(path.trim())
        if (normalized.isEmpty() || normalized == "/" || normalized == "~") return null
        if (WINDOWS_ROOT.matches(normalized)) return null
        val separators = if (windows(normalized)) listOf('/', '\\') else listOf('/')
        val cut = normalized.indexOfLast { it in separators }
        if (cut < 0) return null
        val parent = normalized.substring(0, cut)
        if (parent.isEmpty()) return "/"
        if (WINDOWS_DRIVE.matches(parent)) return parent + normalized[cut]
        return parent
    }

    /** A path from the top of a disk or a home folder, not one inside a folder. */
    fun isAbsolute(path: String): Boolean =
        path.startsWith("/") || path.startsWith("~") || WINDOWS_ABSOLUTE.containsMatchIn(path)

    /**
     * [path] from [root]'s top (`src/app.ts`); null for the root itself and
     * for a path outside it.
     */
    fun relative(path: String, root: String): String? {
        val base = normalized(root)
        if (path == base || !isIn(path, base)) return null
        val windowsPath = windows(base)
        val rest = path.drop(base.length).trimStart { it == '/' || (windowsPath && it == '\\') }
        return rest.ifEmpty { null }
    }

    /**
     * A file's modified date as the Folder tab shows it (iOS
     * `workspaceDateText`, V2WorkspaceViews.swift:53-57): the time today, else
     * the day and, when it isn't this year, the year.
     */
    fun dateText(
        epochSeconds: Double,
        now: Long = System.currentTimeMillis(),
        locale: Locale = Locale.getDefault(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val at = Instant.ofEpochMilli((epochSeconds * 1000).toLong()).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when {
            at.toLocalDate() == today ->
                DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(at)
            at.year == today.year -> DateTimeFormatter.ofPattern("MMM d", locale).format(at)
            else -> DateTimeFormatter.ofPattern("MMM d, y", locale).format(at)
        }
    }

    private val WINDOWS_ABSOLUTE = Regex("""^[A-Za-z]:[\\/]""")
    private val WINDOWS_ROOT = Regex("""^[A-Za-z]:[\\/]?$""")
    private val WINDOWS_DRIVE = Regex("""^[A-Za-z]:$""")
}

/**
 * How a file opens (iOS `WorkspaceFileKind`): Markdown drawn, any other text
 * with line numbers, a picture in the viewer, or a page. Everything else is
 * read as text, and the host says whether it's binary.
 */
enum class WorkspaceFileKind {
    Text,
    Markdown,
    Page,
    Picture;

    companion object {
        fun forName(name: String): WorkspaceFileKind {
            val extension = name.substringAfterLast('.', "").lowercase()
            return when {
                extension in MARKDOWN_TYPES -> Markdown
                extension in PAGE_TYPES -> Page
                extension in PICTURE_TYPES -> Picture
                else -> Text
            }
        }

        private val MARKDOWN_TYPES = setOf("md", "markdown", "mdown")
        private val PAGE_TYPES = setOf("html", "htm")
        private val PICTURE_TYPES = setOf(
            "png", "jpg", "jpeg", "gif", "webp", "heic", "heif", "bmp", "tiff", "tif", "ico", "svg",
        )
    }
}
