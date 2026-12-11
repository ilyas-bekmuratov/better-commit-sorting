import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import java.io.File

class UnityNoiseAction : AnAction() {

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val root = RepoLocator.chooseRepo(project, TITLE) ?: return
        scanAndShow(project, root)
    }

    companion object {
        const val TITLE = "Remove Unity Noise"

        fun scanAndShow(project: Project, root: File) {
            val rulesPath = ChangelistSorterState.getInstance(project).noiseRulesFile
            object : Task.Backgroundable(project, "Classifying Unity changes...", true) {
                private var result: List<Classification>? = null
                private var error: String? = null

                override fun run(indicator: ProgressIndicator) {
                    try {
                        result = UnityNoiseService.scan(GitCli(root), NoiseRules.load(rulesPath))
                    } catch (e: RuleParseException) {
                        error = e.message
                    } catch (e: GitException) {
                        error = e.message
                    }
                }

                override fun onSuccess() {
                    error?.let {
                        Messages.showErrorDialog(project, it, TITLE)
                        return
                    }
                    val classifications = result ?: return
                    if (classifications.isEmpty()) {
                        Messages.showInfoMessage(project, "No changes in ${root.path}.", TITLE)
                        return
                    }
                    val dialog = UnityNoiseDialog(project, root, classifications)
                    if (!dialog.showAndGet()) {
                        if (dialog.rescanRequested) scanAndShow(project, root)
                        return
                    }
                    val selected = dialog.selectedChanges()
                    if (selected.isNotEmpty() && confirm(project, selected, classifications)) cleanup(project, root, selected)
                }
            }.queue()
        }

        private fun confirm(project: Project, selected: List<RepoChange>, all: List<Classification>): Boolean {
            val revert = selected.count { it.status == ChangeStatus.MODIFIED || it.status == ChangeStatus.DELETED }
            val delete = selected.size - revert
            val selectedPaths = selected.map { it.path }.toSet()
            val real = all.count { it.verdict == Verdict.REAL && it.change.path in selectedPaths }
            val message = buildString {
                if (revert > 0) append("Revert $revert file(s) to HEAD, discarding their local changes.\n")
                if (delete > 0) append("Delete $delete new file(s) from disk (they are not in Git and cannot be restored).\n")
                if (real > 0) append("\n$real of them are classified as real work.\n")
                append("\nContinue?")
            }
            return Messages.showYesNoDialog(project, message, TITLE, "Revert / Delete", "Cancel", Messages.getWarningIcon()) == Messages.YES
        }

        private fun cleanup(project: Project, root: File, selected: List<RepoChange>) {
            ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Reverting Unity noise...", false) {
                override fun run(indicator: ProgressIndicator) {
                    val result = UnityNoiseService.cleanup(GitCli(root), selected)
                    RepoLocator.refresh(project, root)
                    ApplicationManager.getApplication().invokeLater {
                        val summary = "Reverted ${result.reverted}, unstaged ${result.removedFromIndex}, deleted ${result.deleted} file(s)."
                        if (result.errors.isEmpty()) {
                            RepoLocator.notify(project, summary)
                        } else {
                            RepoLocator.notify(project, summary + "<br>" + result.errors.joinToString("<br>") { com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(it) }, NotificationType.WARNING)
                        }
                    }
                }
            })
        }
    }
}
