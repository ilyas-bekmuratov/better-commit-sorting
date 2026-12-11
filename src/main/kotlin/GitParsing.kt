import java.io.ByteArrayOutputStream

enum class ChangeStatus { MODIFIED, ADDED, DELETED, UNTRACKED, CONFLICT }

data class RepoChange(val path: String, val status: ChangeStatus)

class FileDiff(val removed: List<String>, val added: List<String>, val binary: Boolean = false) {
    companion object {
        val EMPTY = FileDiff(emptyList(), emptyList())
    }
}

data class IndexFlags(val path: String, val skipWorktree: Boolean, val assumeUnchanged: Boolean)

data class IgnoreMatch(val path: String, val source: String, val line: Int, val pattern: String)

object GitParsing {

    fun parseStatusZ(output: String): List<RepoChange> {
        val fields = output.split('\u0000')
        val result = mutableListOf<RepoChange>()
        var i = 0
        while (i < fields.size) {
            val entry = fields[i]
            i++
            if (entry.length < 4) continue
            val x = entry[0]
            val y = entry[1]
            val path = entry.substring(3)
            when {
                x == '?' && y == '?' -> result += RepoChange(path, ChangeStatus.UNTRACKED)
                x == '!' -> Unit
                x == 'U' || y == 'U' || (x == 'A' && y == 'A') || (x == 'D' && y == 'D') ->
                    result += RepoChange(path, ChangeStatus.CONFLICT)
                x == 'R' || x == 'C' -> {
                    result += RepoChange(path, ChangeStatus.ADDED)
                    val original = fields.getOrNull(i)
                    i++
                    if (x == 'R' && !original.isNullOrEmpty()) result += RepoChange(original, ChangeStatus.DELETED)
                }
                x == 'A' -> result += RepoChange(path, ChangeStatus.ADDED)
                x == 'D' || y == 'D' -> result += RepoChange(path, ChangeStatus.DELETED)
                else -> result += RepoChange(path, ChangeStatus.MODIFIED)
            }
        }
        return result
    }

    fun parseDiff(output: String): Map<String, FileDiff> {
        val result = LinkedHashMap<String, FileDiff>()
        var path: String? = null
        var removed = mutableListOf<String>()
        var added = mutableListOf<String>()
        var binary = false
        var inHunk = false

        fun flush() {
            val p = path ?: return
            result[p] = FileDiff(removed, added, binary)
        }

        for (rawLine in output.split('\n')) {
            val line = rawLine.removeSuffix("\r")
            if (line.startsWith("diff --git ")) {
                flush()
                path = pathFromDiffHeader(line)
                removed = mutableListOf()
                added = mutableListOf()
                binary = false
                inHunk = false
                continue
            }
            if (path == null) continue
            if (!inHunk) {
                when {
                    line.startsWith("@@") -> inHunk = true
                    line.startsWith("Binary files ") || line == "GIT binary patch" -> binary = true
                }
                continue
            }
            when {
                line.startsWith("@@") -> Unit
                line.startsWith("+") -> added += line.substring(1)
                line.startsWith("-") -> removed += line.substring(1)
            }
        }
        flush()
        return result
    }

    fun pathFromDiffHeader(line: String): String {
        val rest = line.removePrefix("diff --git ")
        if (rest.startsWith("\"")) {
            val second = rest.indexOf("\" \"b/")
            val secondUnquoted = rest.indexOf("\" b/")
            return when {
                second >= 0 -> unquote(rest.substring(second + 2)).removePrefix("b/")
                secondUnquoted >= 0 -> rest.substring(secondUnquoted + 2).removePrefix("b/")
                else -> unquote(rest).removePrefix("a/")
            }
        }
        if (rest.endsWith("\"")) {
            val start = rest.indexOf(" \"b/")
            if (start >= 0) return unquote(rest.substring(start + 1)).removePrefix("b/")
        }
        val nameLength = (rest.length - "a/".length - " b/".length) / 2
        if (nameLength > 0 && rest.startsWith("a/")) {
            val candidate = rest.substring(2, 2 + nameLength)
            if (rest == "a/$candidate b/$candidate") return candidate
        }
        val split = rest.lastIndexOf(" b/")
        return if (split >= 0) rest.substring(split + 3) else rest.removePrefix("a/")
    }

    fun unquote(quoted: String): String {
        if (!quoted.startsWith("\"") || !quoted.endsWith("\"") || quoted.length < 2) return quoted
        val body = quoted.substring(1, quoted.length - 1)
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (c != '\\' || i + 1 >= body.length) {
                bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
                continue
            }
            val next = body[i + 1]
            when {
                i + 3 < body.length && body.substring(i + 1, i + 4).all { it in '0'..'7' } -> {
                    bytes.write(body.substring(i + 1, i + 4).toInt(8))
                    i += 4
                }
                else -> {
                    val mapped = when (next) {
                        'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; 'a' -> '\u0007'; 'b' -> '\b'
                        'f' -> '\u000c'; 'v' -> '\u000b'; else -> next
                    }
                    bytes.write(mapped.toString().toByteArray(Charsets.UTF_8))
                    i += 2
                }
            }
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    fun parseLsFilesV(output: String): List<IndexFlags> =
        output.split('\u0000').filter { it.length > 2 && it[1] == ' ' }.mapNotNull { entry ->
            val tag = entry[0]
            val skip = tag == 'S' || tag == 's'
            val assume = tag.isLowerCase()
            if (skip || assume) IndexFlags(entry.substring(2), skip, assume) else null
        }

    fun parseCheckIgnoreVZ(output: String): List<IgnoreMatch> {
        val fields = output.split('\u0000')
        val result = mutableListOf<IgnoreMatch>()
        var i = 0
        while (i + 3 < fields.size) {
            val source = fields[i]
            val line = fields[i + 1].toIntOrNull() ?: 0
            val pattern = fields[i + 2]
            val path = fields[i + 3]
            if (source.isNotEmpty() && path.isNotEmpty()) result += IgnoreMatch(path, source, line, pattern)
            i += 4
        }
        return result
    }

    fun splitZ(output: String): List<String> = output.split('\u0000').filter { it.isNotEmpty() }
}
