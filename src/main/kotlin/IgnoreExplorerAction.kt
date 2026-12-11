import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages

class IgnoreExplorerAction : AnAction() {

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val root = RepoLocator.chooseRepo(project, TITLE) ?: return
        object : Task.Backgroundable(project, "Reading Git ignore state...", true) {
            private var snapshot: IgnoreSnapshot? = null
            private var error: String? = null

            override fun run(indicator: ProgressIndicator) {
                try {
                    snapshot = IgnoreExplorerService.load(GitCli(root))
                } catch (e: GitException) {
                    error = e.message
                }
            }

            override fun onSuccess() {
                error?.let { Messages.showErrorDialog(project, it, TITLE); return }
                snapshot?.let { IgnoreExplorerDialog(project, root, it).show() }
            }
        }.queue()
    }

    companion object {
        const val TITLE = "Git Ignore / Exclude Explorer"
    }
}
