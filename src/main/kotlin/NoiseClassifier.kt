import java.io.File

enum class Verdict { DANGER, NOISE, REAL }

data class Classification(
    val change: RepoChange,
    val verdict: Verdict,
    val ruleId: String?,
    val reason: String,
) {
    val isNoise: Boolean get() = verdict != Verdict.REAL
}

interface RepoFiles {
    fun isFile(path: String): Boolean
    fun isDirectory(path: String): Boolean
    fun list(dir: String): List<String>
    fun readText(path: String): String?
}

class DiskRepoFiles(private val root: File) : RepoFiles {
    private fun file(path: String) = if (path.isEmpty()) root else File(root, path)
    override fun isFile(path: String) = file(path).isFile
    override fun isDirectory(path: String) = file(path).isDirectory
    override fun list(dir: String): List<String> = file(dir).list()?.toList() ?: emptyList()
    override fun readText(path: String): String? = try {
        file(path).readText(Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }
}

class NoiseClassifier(private val rules: NoiseRuleSet, private val files: RepoFiles) {

    fun classify(change: RepoChange, diff: FileDiff?): Classification {
        if (change.status == ChangeStatus.CONFLICT) {
            return Classification(change, Verdict.REAL, null, "Merge conflict: resolve by hand")
        }
        var nearMiss: String? = null
        for (rule in rules.rules) {
            if (change.status !in rule.statuses || !rule.matchesPath(change.path)) continue
            val failure = evaluate(rule, change, diff ?: FileDiff.EMPTY)
            if (failure == null) {
                val verdict = when (rule.kind) {
                    RuleKind.DANGER -> Verdict.DANGER
                    RuleKind.NOISE -> Verdict.NOISE
                    RuleKind.KEEP -> Verdict.REAL
                }
                return Classification(change, verdict, rule.id, describe(rule, diff))
            }
            if (nearMiss == null) nearMiss = "Not '${rule.id}': $failure"
        }
        return Classification(change, Verdict.REAL, null, nearMiss ?: "No rule matched")
    }

    private fun describe(rule: NoiseRule, diff: FileDiff?): String {
        if (!rule.usesDiff || diff == null) return rule.description
        val lines = diff.removed.size + diff.added.size
        return if (lines == 0) "${rule.description} (no content diff: line endings or mode only)"
        else "${rule.description} (-${diff.removed.size} +${diff.added.size} lines)"
    }

    private fun evaluate(rule: NoiseRule, change: RepoChange, diff: FileDiff): String? {
        rule.check?.let { check -> checkFiles(check, change.path)?.let { return it } }
        if (!rule.usesDiff) return null
        if (diff.binary) return "binary diff cannot be inspected"

        for (line in diff.removed + diff.added) {
            if (rule.forbid.any { it.containsMatchIn(line) }) return "changed line is not allowed: ${shorten(line)}"
        }

        if (rule.whitespaceOnly) {
            val before = diff.removed.joinToString("") { it.filterNot(Char::isWhitespace) }
            val after = diff.added.joinToString("") { it.filterNot(Char::isWhitespace) }
            if (before != after) return "content changed beyond whitespace / line wrapping"
        }

        val (removed, added) = if (rule.allowReorder) cancelReordered(diff.removed, diff.added) else diff.removed to diff.added

        if (rule.requireAny.isNotEmpty() && (removed + added).none { line -> rule.requireAny.any { it.containsMatchIn(line) } }) {
            return "no changed line matches ${rule.requireAny.joinToString(" | ") { it.pattern }}"
        }

        val allowed = rule.allowed
        if (allowed != null || rule.allowedAdded.isNotEmpty() || rule.allowReorder) {
            val bothSides = allowed ?: emptyList()
            removed.firstOrNull { line -> bothSides.none { it.containsMatchIn(line) } }?.let {
                return "removes or changes a line: ${shorten(it)}"
            }
            added.firstOrNull { line -> (bothSides + rule.allowedAdded).none { it.containsMatchIn(line) } }?.let {
                return "adds a line: ${shorten(it)}"
            }
        }
        return null
    }

    private fun checkFiles(check: FileCheck, path: String): String? = when (check) {
        FileCheck.FBM_FOLDER -> if (isInsideFbmFolder(path)) null else "not inside a .fbm folder next to its FBX"
        FileCheck.LEGACY_FBX_MATERIAL -> if (isLegacyExtractedMaterial(path)) null else "no FBX with materialLocation: 0 next to the Materials folder"
        FileCheck.EMPTY_FOLDER_META -> if (isEmptyFolderMeta(path)) null else "not the .meta of an empty folder"
    }

    private fun isInsideFbmFolder(path: String): Boolean {
        val segments = path.split('/')
        for (i in segments.indices) {
            val segment = segments[i]
            val isLast = i == segments.lastIndex
            val folderName = when {
                !isLast && segment.endsWith(".fbm", ignoreCase = true) -> segment
                isLast && segment.endsWith(".fbm.meta", ignoreCase = true) -> segment.dropLast(".meta".length)
                else -> continue
            }
            val dir = segments.subList(0, i).joinToString("/")
            val modelBase = folderName.dropLast(".fbm".length)
            if (files.list(dir).any { it.equals("$modelBase.fbx", ignoreCase = true) }) return true
        }
        return false
    }

    private fun isLegacyExtractedMaterial(path: String): Boolean {
        val asset = path.removeSuffix(".meta").removeSuffix(".META")
        if (!asset.endsWith(".mat", ignoreCase = true)) return false
        val segments = asset.split('/')
        if (segments.size < 2 || !segments[segments.size - 2].equals("Materials", ignoreCase = true)) return false
        val modelDir = segments.subList(0, segments.size - 2).joinToString("/")
        return files.list(modelDir)
            .filter { it.endsWith(".fbx.meta", ignoreCase = true) }
            .any { meta ->
                val content = files.readText(if (modelDir.isEmpty()) meta else "$modelDir/$meta") ?: return@any false
                LEGACY_MATERIAL_LOCATION.containsMatchIn(content)
            }
    }

    private fun isEmptyFolderMeta(path: String): Boolean {
        if (!path.endsWith(".meta", ignoreCase = true)) return false
        val folder = path.dropLast(".meta".length)
        return files.isDirectory(folder) && files.list(folder).isEmpty()
    }

    companion object {
        private val LEGACY_MATERIAL_LOCATION = Regex("(?m)^\\s*materialLocation:\\s*0\\s*$")

        fun cancelReordered(removed: List<String>, added: List<String>): Pair<List<String>, List<String>> {
            val counts = HashMap<String, Int>()
            removed.forEach { counts[it] = (counts[it] ?: 0) + 1 }
            val remainingAdded = mutableListOf<String>()
            for (line in added) {
                val n = counts[line] ?: 0
                if (n > 0) counts[line] = n - 1 else remainingAdded += line
            }
            val remainingRemoved = mutableListOf<String>()
            for (line in removed) {
                val n = counts[line] ?: 0
                if (n > 0) {
                    remainingRemoved += line
                    counts[line] = n - 1
                }
            }
            return remainingRemoved to remainingAdded
        }

        private fun shorten(line: String): String {
            val trimmed = line.trim()
            return if (trimmed.length > 120) trimmed.take(117) + "..." else trimmed
        }
    }
}
