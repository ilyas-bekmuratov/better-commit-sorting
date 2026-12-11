import java.io.File

class IgnoreFileInfo(val repoPath: String, val file: File, val entries: List<IgnoreEntry>) {
    val dir: String get() = if (repoPath.contains('/')) IgnoreFiles.dirOf(repoPath) else ""
    val isLocalExclude: Boolean get() = repoPath.isEmpty()
    val label: String get() = if (isLocalExclude) "Local exclude (${file.path})" else repoPath
}

class IgnoreSnapshot(
    val exclude: IgnoreFileInfo,
    val gitignores: List<IgnoreFileInfo>,
    val flags: List<IndexFlags>,
    val trackedIgnored: List<IgnoreMatch>,
    val untracked: List<String>,
)

object IgnoreExplorerService {

    fun load(git: GitCli): IgnoreSnapshot {
        val excludeFile = File(git.commonDir(), "info/exclude")
        val exclude = IgnoreFileInfo("", excludeFile, readEntries(excludeFile))

        val gitignores = GitParsing.splitZ(
            git.text("ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", ":(glob)**/.gitignore")
        ).distinct().sorted().map { path ->
            val file = File(git.root, path)
            IgnoreFileInfo(path, file, readEntries(file))
        }

        val flags = GitParsing.parseLsFilesV(git.text("ls-files", "-v", "-z"))

        val trackedIgnoredPaths = GitParsing.splitZ(
            git.text("ls-files", "-z", "--cached", "--ignored", "--exclude-standard")
        )
        val trackedIgnored = if (trackedIgnoredPaths.isEmpty()) {
            emptyList()
        } else {
            val stdin = trackedIgnoredPaths.joinToString("\u0000", postfix = "\u0000").toByteArray(Charsets.UTF_8)
            val output = git.run(listOf("check-ignore", "-v", "-z", "--no-index", "--stdin"), stdin, setOf(0, 1)).text
            val matches = GitParsing.parseCheckIgnoreVZ(output).associateBy { it.path }
            trackedIgnoredPaths.map { matches[it] ?: IgnoreMatch(it, "?", 0, "?") }
        }

        val untracked = GitParsing.splitZ(
            git.text("ls-files", "-z", "--others", "--exclude-standard", "--directory", "--no-empty-directory")
        )
        return IgnoreSnapshot(exclude, gitignores, flags, trackedIgnored, untracked)
    }

    fun addPattern(target: IgnoreFileInfo, pattern: String) {
        target.file.parentFile?.mkdirs()
        val content = if (target.file.isFile) target.file.readText(Charsets.UTF_8) else ""
        target.file.writeText(IgnoreFiles.append(content, pattern), Charsets.UTF_8)
    }

    fun removeEntries(target: IgnoreFileInfo, entries: Collection<IgnoreEntry>) {
        val content = target.file.readText(Charsets.UTF_8)
        target.file.writeText(IgnoreFiles.removeLines(content, entries), Charsets.UTF_8)
    }

    fun isTracked(git: GitCli, path: String): Boolean =
        git.run(listOf("--literal-pathspecs", "ls-files", "--error-unmatch", "--", path), allowedExitCodes = setOf(0, 1)).exitCode == 0

    fun setSkipWorktree(git: GitCli, paths: List<String>, on: Boolean) =
        git.runForPaths(listOf("update-index", if (on) "--skip-worktree" else "--no-skip-worktree"), paths)

    fun clearAssumeUnchanged(git: GitCli, paths: List<String>) =
        git.runForPaths(listOf("update-index", "--no-assume-unchanged"), paths)

    private fun readEntries(file: File): List<IgnoreEntry> =
        if (file.isFile) IgnoreFiles.entries(file.readText(Charsets.UTF_8)) else emptyList()
}
