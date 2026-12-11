import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.changes.VcsDirtyScopeManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import java.io.File

object RepoLocator {

    fun chooseRepo(project: Project, title: String): File? {
        val roots = ProjectLevelVcsManager.getInstance(project).allVcsRoots
            .filter { it.vcs?.name.equals("Git", ignoreCase = true) }
            .map { File(it.path.path) }
            .distinct()
        val candidates = roots.ifEmpty {
            listOfNotNull(project.basePath?.let { GitCli.findTopLevel(File(it)) })
        }
        return when (candidates.size) {
            0 -> {
                Messages.showErrorDialog(project, "No Git repository found for this project.", title)
                null
            }
            1 -> candidates.first()
            else -> {
                val options = candidates.map { it.path }.toTypedArray()
                val index = Messages.showChooseDialog(project, "Choose the repository:", title, null, options, options.first())
                if (index < 0) null else candidates[index]
            }
        }
    }

    fun refresh(project: Project, root: File) {
        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(root)?.let { VfsUtil.markDirtyAndRefresh(true, true, true, it) }
        VcsDirtyScopeManager.getInstance(project).markEverythingDirty()
    }

    fun notify(project: Project, content: String, type: NotificationType = NotificationType.INFORMATION) {
        NotificationGroupManager.getInstance().getNotificationGroup("Better-Changelist")
            .createNotification(content, type)
            .notify(project)
    }
}
