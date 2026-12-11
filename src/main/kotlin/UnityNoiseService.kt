import java.io.File

class NoiseCleanupResult(val reverted: Int, val removedFromIndex: Int, val deleted: Int, val errors: List<String>)

object UnityNoiseService {

    fun scan(git: GitCli, rules: NoiseRuleSet): List<Classification> {
        val changes = GitParsing.parseStatusZ(
            git.text("status", "--porcelain=v1", "-z", "--untracked-files=all", "--no-renames")
        )
        val diffs = if (changes.any { it.status == ChangeStatus.MODIFIED }) {
            GitParsing.parseDiff(
                git.text("diff", "HEAD", "-U0", "--no-color", "--no-ext-diff", "--no-textconv", "--no-renames")
            )
        } else {
            emptyMap()
        }
        val classifier = NoiseClassifier(rules, DiskRepoFiles(git.root))
        val order = listOf(Verdict.DANGER, Verdict.NOISE, Verdict.REAL)
        return changes
            .map { classifier.classify(it, diffs[it.path]) }
            .sortedWith(compareBy<Classification>({ order.indexOf(it.verdict) }, { it.change.path.lowercase() }))
    }

    fun cleanup(git: GitCli, selected: List<RepoChange>): NoiseCleanupResult {
        val errors = mutableListOf<String>()
        val toRevert = selected.filter { it.status == ChangeStatus.MODIFIED || it.status == ChangeStatus.DELETED }.map { it.path }
        val toUnstage = selected.filter { it.status == ChangeStatus.ADDED }.map { it.path }
        val toDelete = selected.filter { it.status == ChangeStatus.ADDED || it.status == ChangeStatus.UNTRACKED }.map { it.path }

        var reverted = 0
        toRevert.chunked(100).forEach { chunk ->
            try {
                git.run(listOf("--literal-pathspecs", "checkout", "HEAD", "--") + chunk)
                reverted += chunk.size
            } catch (e: GitException) {
                errors += e.message ?: "git checkout failed"
            }
        }

        var unstaged = 0
        toUnstage.chunked(100).forEach { chunk ->
            try {
                git.run(listOf("--literal-pathspecs", "rm", "--cached", "--quiet", "--force", "--ignore-unmatch", "--") + chunk)
                unstaged += chunk.size
            } catch (e: GitException) {
                errors += e.message ?: "git rm --cached failed"
            }
        }

        var deleted = 0
        for (path in toDelete.sortedByDescending { it.count { c -> c == '/' } }) {
            val file = File(git.root, path)
            if (!file.exists()) continue
            if (file.isDirectory || !file.delete()) errors += "Could not delete $path" else deleted++
        }
        for (path in toDelete.filter { it.endsWith(".meta", ignoreCase = true) }) {
            removeEmptyFolders(git.root, File(git.root, path.dropLast(".meta".length)))
        }
        return NoiseCleanupResult(reverted, unstaged, deleted, errors)
    }

    private fun removeEmptyFolders(root: File, folder: File) {
        if (!folder.isDirectory) return
        folder.listFiles()?.filter { it.isDirectory }?.forEach { removeEmptyFolders(root, it) }
        if (folder != root && folder.list()?.isEmpty() == true) folder.delete()
    }
}
