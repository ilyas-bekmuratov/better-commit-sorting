data class IgnoreEntry(val line: Int, val text: String)

object IgnoreFiles {

    fun entries(content: String): List<IgnoreEntry> =
        content.split('\n').mapIndexedNotNull { index, raw ->
            val text = raw.removeSuffix("\r")
            if (text.isBlank() || text.startsWith("#")) null else IgnoreEntry(index + 1, text)
        }

    fun append(content: String, line: String): String {
        val eol = if (content.contains("\r\n")) "\r\n" else "\n"
        val prefix = if (content.isEmpty() || content.endsWith("\n")) content else content + eol
        return prefix + line + eol
    }

    fun removeLines(content: String, entries: Collection<IgnoreEntry>): String {
        val lines = content.split('\n').toMutableList()
        val byLine = entries.associateBy { it.line }
        val kept = lines.filterIndexed { index, raw ->
            val entry = byLine[index + 1]
            entry == null || raw.removeSuffix("\r") != entry.text
        }
        return kept.joinToString("\n")
    }

    fun escape(path: String): String {
        val sb = StringBuilder()
        path.forEachIndexed { i, c ->
            when {
                c == '*' || c == '?' || c == '[' || c == '\\' -> sb.append('\\').append(c)
                i == 0 && (c == '#' || c == '!') -> sb.append('\\').append(c)
                else -> sb.append(c)
            }
        }
        var result = sb.toString()
        val trailing = result.length - result.trimEnd(' ').length
        if (trailing > 0) result = result.trimEnd(' ') + "\\ ".repeat(trailing)
        return result
    }

    fun patternFor(repoPath: String, ignoreFileDir: String): String? {
        val isDir = repoPath.endsWith("/")
        val path = repoPath.trimEnd('/')
        val relative = when {
            ignoreFileDir.isEmpty() -> path
            path.startsWith("$ignoreFileDir/") -> path.substring(ignoreFileDir.length + 1)
            else -> return null
        }
        if (relative.isEmpty()) return null
        return "/" + escape(relative) + if (isDir) "/" else ""
    }

    fun dirOf(repoRelativeFile: String): String =
        repoRelativeFile.substringBeforeLast('/', "")
}
