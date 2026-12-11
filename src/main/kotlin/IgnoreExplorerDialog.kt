import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.io.File
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.table.AbstractTableModel

class IgnoreExplorerDialog(
    private val project: Project,
    private val root: File,
    private var snapshot: IgnoreSnapshot,
) : DialogWrapper(project, true) {

    private val git = GitCli(root)
    private val tabs = JBTabbedPane()

    private class Row<T>(val item: T, val cells: List<Any>)

    private class RowsModel<T>(private val columns: List<String>) : AbstractTableModel() {
        var rows: List<Row<T>> = emptyList()
            set(value) {
                field = value
                fireTableDataChanged()
            }
        override fun getRowCount() = rows.size
        override fun getColumnCount() = columns.size
        override fun getColumnName(column: Int) = columns[column]
        override fun getValueAt(row: Int, column: Int) = rows[row].cells[column]
        override fun getColumnClass(column: Int): Class<*> =
            rows.firstOrNull()?.cells?.get(column)?.javaClass ?: String::class.java
    }

    private class RuleRef(val file: IgnoreFileInfo, val entry: IgnoreEntry)

    private val rulesModel = RowsModel<RuleRef>(listOf("File", "Line", "Pattern"))
    private val untrackedModel = RowsModel<String>(listOf("Untracked path"))
    private val flagsModel = RowsModel<IndexFlags>(listOf("Path", "skip-worktree", "assume-unchanged"))
    private val trackedIgnoredModel = RowsModel<IgnoreMatch>(listOf("Tracked path", "Ignored by", "Line", "Pattern"))

    private val rulesTable = table(rulesModel)
    private val untrackedTable = table(untrackedModel)
    private val flagsTable = table(flagsModel)
    private val trackedIgnoredTable = table(trackedIgnoredModel)

    init {
        title = "Git Ignore / Exclude Explorer"
        setOKButtonText("Close")
        populate()
        init()
    }

    override fun createActions() = arrayOf(okAction)

    override fun createCenterPanel(): JComponent {
        tabs.addTab("Ignore rules", tab(
            "Patterns in .git/info/exclude (local only, shared by all worktrees) and in every .gitignore.",
            rulesTable,
            button("Add Pattern...") { addPattern(null) },
            button("Remove Selected") { removeSelectedRules() },
            button("Open File") { openSelectedRuleFile() },
        ))
        tabs.addTab("Untracked", tab(
            "Untracked files and folders that no rule ignores yet.",
            untrackedTable,
            button("Add to Local Exclude...") { selected(untrackedTable, untrackedModel).firstOrNull()?.let { addPattern(it, snapshot.exclude) } },
            button("Add to .gitignore...") { selected(untrackedTable, untrackedModel).firstOrNull()?.let { addPattern(it, null, preferGitignore = true) } },
        ))
        tabs.addTab("Skip-worktree / assume-unchanged", tab(
            "Tracked files Git is told to ignore local changes for (git ls-files -v: S = skip-worktree, lowercase = assume-unchanged).",
            flagsTable,
            button("Set Skip-Worktree...") { askAndSetSkipWorktree() },
            button("Clear Skip-Worktree") { clearFlags(skip = true) },
            button("Clear Assume-Unchanged") { clearFlags(skip = false) },
        ))
        tabs.addTab("Tracked but ignored", tab(
            "Files committed to Git although an ignore rule matches them. The rule has no effect on them: changes still show up.",
            trackedIgnoredTable,
            button("Set Skip-Worktree") { setSkipWorktree(selected(trackedIgnoredTable, trackedIgnoredModel).map { it.path }) },
        ))
        updateTabTitles()
        tabs.preferredSize = Dimension(JBUI.scale(1000), JBUI.scale(560))
        return tabs
    }

    private fun populate() {
        val s = snapshot
        rulesModel.rows = (listOf(s.exclude) + s.gitignores).flatMap { file ->
            file.entries.map { Row(RuleRef(file, it), listOf(file.label, it.line, it.text)) }
        }
        untrackedModel.rows = s.untracked.map { Row(it, listOf(it)) }
        flagsModel.rows = s.flags.map { Row(it, listOf(it.path, it.skipWorktree, it.assumeUnchanged)) }
        trackedIgnoredModel.rows = s.trackedIgnored.map {
            Row(it, listOf(it.path, relativeSource(it.source), it.line, it.pattern))
        }
        updateTabTitles()
    }

    private fun updateTabTitles() {
        if (tabs.tabCount < 4) return
        tabs.setTitleAt(0, "Ignore rules (${rulesModel.rowCount})")
        tabs.setTitleAt(1, "Untracked (${untrackedModel.rowCount})")
        tabs.setTitleAt(2, "Skip-worktree / assume-unchanged (${flagsModel.rowCount})")
        tabs.setTitleAt(3, "Tracked but ignored (${trackedIgnoredModel.rowCount})")
        tabs.setForegroundAt(3, if (trackedIgnoredModel.rowCount > 0) JBColor.ORANGE else null)
    }

    private fun relativeSource(source: String): String {
        val file = File(source).let { if (it.isAbsolute) it else File(root, source) }
        return if (file.canonicalFile == snapshot.exclude.file.canonicalFile) ".git/info/exclude" else source
    }

    private fun reload() {
        val loaded = ProgressManager.getInstance().runProcessWithProgressSynchronously<IgnoreSnapshot, GitException>(
            { IgnoreExplorerService.load(git) }, "Reading Git ignore state...", false, project,
        )
        snapshot = loaded
        populate()
        RepoLocator.refresh(project, root)
    }

    private fun <T> run(action: String, block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Messages.showErrorDialog(project, e.message ?: e.toString(), action)
        null
    }

    private fun addPattern(repoPath: String?, target: IgnoreFileInfo? = null, preferGitignore: Boolean = false) {
        val targets = listOf(snapshot.exclude) + snapshot.gitignores + listOf(NEW_GITIGNORE_MARKER)
        val initial = target ?: if (preferGitignore) bestGitignoreFor(repoPath) ?: NEW_GITIGNORE_MARKER else snapshot.exclude
        val dialog = AddPatternDialog(targets, initial, repoPath)
        if (!dialog.showAndGet()) return
        val chosen = dialog.target.let { if (it === NEW_GITIGNORE_MARKER) newGitignore(dialog.newGitignoreDir()) else it }
        run("Add Pattern") { IgnoreExplorerService.addPattern(chosen, dialog.pattern) } ?: return
        reload()
    }

    private fun bestGitignoreFor(repoPath: String?): IgnoreFileInfo? {
        if (repoPath == null) return snapshot.gitignores.firstOrNull { it.dir.isEmpty() }
        return snapshot.gitignores
            .filter { it.dir.isEmpty() || repoPath.startsWith(it.dir + "/") }
            .maxByOrNull { it.dir.length }
    }

    private fun newGitignore(dir: String): IgnoreFileInfo {
        val repoPath = if (dir.isEmpty()) ".gitignore" else "$dir/.gitignore"
        return IgnoreFileInfo(repoPath, File(root, repoPath), emptyList())
    }

    private fun removeSelectedRules() {
        val refs = selected(rulesTable, rulesModel)
        if (refs.isEmpty()) return
        val text = refs.joinToString("\n") { "${it.file.label}:${it.entry.line}  ${it.entry.text}" }
        if (Messages.showYesNoDialog(project, "Remove these entries?\n\n$text", "Remove Ignore Entries", null) != Messages.YES) return
        run("Remove Ignore Entries") {
            refs.groupBy { it.file }.forEach { (file, list) -> IgnoreExplorerService.removeEntries(file, list.map { it.entry }) }
        } ?: return
        reload()
    }

    private fun openSelectedRuleFile() {
        val file = selected(rulesTable, rulesModel).firstOrNull()?.file?.file ?: snapshot.exclude.file
        val vFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)
        if (vFile == null) {
            Messages.showInfoMessage(project, "${file.path} does not exist yet. Add a pattern to create it.", "Open File")
            return
        }
        FileEditorManager.getInstance(project).openFile(vFile, true)
        close(OK_EXIT_CODE)
    }

    private fun askAndSetSkipWorktree() {
        val path = Messages.showInputDialog(
            project, "Repository-relative path of a tracked file:", "Set Skip-Worktree", null,
        )?.trim()?.replace('\\', '/')?.takeIf { it.isNotEmpty() } ?: return
        val tracked = run("Set Skip-Worktree") { IgnoreExplorerService.isTracked(git, path) } ?: return
        if (!tracked) {
            Messages.showErrorDialog(project, "'$path' is not a tracked file. Use an ignore rule for untracked files.", "Set Skip-Worktree")
            return
        }
        setSkipWorktree(listOf(path))
    }

    private fun setSkipWorktree(paths: List<String>) {
        if (paths.isEmpty()) return
        val message = "Mark ${paths.size} file(s) skip-worktree?\n\n" +
            paths.take(10).joinToString("\n") + (if (paths.size > 10) "\n..." else "") +
            "\n\nGit will stop showing your local changes to them. Warning: if upstream later changes one of these files, " +
            "git pull / merge / checkout will fail with \"Your local changes would be overwritten\" until you clear the flag " +
            "(Clear Skip-Worktree), stash or revert your copy, and pull again."
        if (Messages.showYesNoDialog(project, message, "Set Skip-Worktree", "Set Skip-Worktree", "Cancel", Messages.getWarningIcon()) != Messages.YES) return
        run("Set Skip-Worktree") { IgnoreExplorerService.setSkipWorktree(git, paths, true) } ?: return
        reload()
    }

    private fun clearFlags(skip: Boolean) {
        val paths = selected(flagsTable, flagsModel).filter { if (skip) it.skipWorktree else it.assumeUnchanged }.map { it.path }
        if (paths.isEmpty()) return
        run("Clear Flag") {
            if (skip) IgnoreExplorerService.setSkipWorktree(git, paths, false) else IgnoreExplorerService.clearAssumeUnchanged(git, paths)
        } ?: return
        reload()
    }

    private fun <T> selected(table: JBTable, model: RowsModel<T>): List<T> =
        table.selectedRows.map { model.rows[table.convertRowIndexToModel(it)].item }

    private fun table(model: AbstractTableModel) = JBTable(model).apply {
        autoCreateRowSorter = true
        setShowGrid(false)
    }

    private fun button(text: String, onClick: () -> Unit) = JButton(text).apply { addActionListener { onClick() } }

    private fun tab(hint: String, table: JBTable, vararg buttons: JButton): JComponent {
        val buttonRow = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0))
        buttons.forEach { buttonRow.add(it) }
        val north = JPanel(BorderLayout())
        north.add(JBLabel(hint).apply { foreground = JBColor.GRAY }, BorderLayout.NORTH)
        north.add(buttonRow, BorderLayout.SOUTH)
        north.border = JBUI.Borders.empty(4, 0)
        val panel = JPanel(BorderLayout())
        panel.add(north, BorderLayout.NORTH)
        panel.add(JBScrollPane(table), BorderLayout.CENTER)
        return panel
    }

    private inner class AddPatternDialog(
        private val targets: List<IgnoreFileInfo>,
        initial: IgnoreFileInfo,
        private val repoPath: String?,
    ) : DialogWrapper(project, true) {

        private val combo = ComboBox(targets.toTypedArray())
        private val patternField = JBTextField(40)
        private val newDirField = JBTextField(repoPath?.let { IgnoreFiles.dirOf(it.trimEnd('/')) } ?: "", 40)
        private val hint = JBLabel()
        private var userEdited = false
        private var updating = false

        val target: IgnoreFileInfo get() = combo.selectedItem as IgnoreFileInfo
        val pattern: String get() = patternField.text.trim()
        fun newGitignoreDir(): String = newDirField.text.trim().replace('\\', '/').trim('/')

        init {
            title = "Add Ignore Pattern"
            combo.renderer = com.intellij.ui.SimpleListCellRenderer.create("") {
                if (it === NEW_GITIGNORE_MARKER) "New .gitignore in folder..." else it.label
            }
            combo.selectedItem = initial
            combo.addActionListener { refreshPattern() }
            newDirField.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) = refreshPattern()
            })
            patternField.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) {
                    if (!updating) userEdited = true
                }
            })
            refreshPattern()
            init()
        }

        private fun targetDir(): String = if (target === NEW_GITIGNORE_MARKER) newGitignoreDir() else target.dir

        private fun refreshPattern() {
            newDirField.isEnabled = target === NEW_GITIGNORE_MARKER
            hint.text = if (target.isLocalExclude) "Local only: not committed, applies to every worktree of this clone."
            else "Committed with the repository: affects everyone."
            if (repoPath == null || userEdited) return
            updating = true
            patternField.text = IgnoreFiles.patternFor(repoPath, targetDir()) ?: ""
            updating = false
        }

        override fun doValidate(): com.intellij.openapi.ui.ValidationInfo? = when {
            pattern.isEmpty() && repoPath != null && !userEdited ->
                com.intellij.openapi.ui.ValidationInfo("$repoPath is outside the folder of this .gitignore", combo)
            pattern.isEmpty() -> com.intellij.openapi.ui.ValidationInfo("Enter a pattern", patternField)
            else -> null
        }

        override fun createCenterPanel(): JComponent {
            val panel = JPanel(GridBagLayout())
            val c = GridBagConstraints().apply {
                anchor = GridBagConstraints.WEST
                insets = JBUI.insets(4)
                fill = GridBagConstraints.HORIZONTAL
            }
            fun row(y: Int, label: String, component: JComponent) {
                c.gridy = y
                c.gridx = 0; c.weightx = 0.0; panel.add(JBLabel(label), c)
                c.gridx = 1; c.weightx = 1.0; panel.add(component, c)
            }
            row(0, "Add to:", combo)
            row(1, "New .gitignore folder:", newDirField)
            row(2, "Pattern:", patternField)
            c.gridy = 3; c.gridx = 1; panel.add(hint, c)
            return panel
        }
    }

    companion object {
        private val NEW_GITIGNORE_MARKER = IgnoreFileInfo("<new>", File(""), emptyList())
    }
}
