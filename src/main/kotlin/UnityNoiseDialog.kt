import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.ActionEvent
import java.io.File
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

class UnityNoiseDialog(
    private val project: Project,
    private val root: File,
    private val rows: List<Classification>,
) : DialogWrapper(project, true) {

    private val checked = BooleanArray(rows.size) { rows[it].isNoise }
    private val model = Model()
    private val summary = JBLabel()
    var rescanRequested = false
        private set

    init {
        title = UnityNoiseAction.TITLE
        setOKButtonText("Revert / Delete Checked...")
        updateSummary()
        init()
    }

    fun selectedChanges(): List<RepoChange> = rows.filterIndexed { i, _ -> checked[i] }.map { it.change }

    override fun createCenterPanel(): JComponent {
        val table = JBTable(model)
        table.setShowGrid(false)
        table.autoResizeMode = JTable.AUTO_RESIZE_LAST_COLUMN
        listOf(30, 70, 60, 520, 520).forEachIndexed { i, w -> table.columnModel.getColumn(i).preferredWidth = w }
        table.columnModel.getColumn(0).maxWidth = 40
        val renderer = VerdictRenderer()
        for (i in 1 until model.columnCount) table.columnModel.getColumn(i).cellRenderer = renderer

        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0))
        buttons.add(button("Check All Noise") { setAll { rows[it].isNoise } })
        buttons.add(button("Uncheck All") { setAll { false } })
        buttons.add(button("Edit Rules...") { editRules() })

        val north = JPanel(BorderLayout())
        north.add(summary, BorderLayout.CENTER)
        north.add(buttons, BorderLayout.EAST)
        north.border = JBUI.Borders.emptyBottom(6)

        val panel = JPanel(BorderLayout())
        panel.add(north, BorderLayout.NORTH)
        panel.add(JBScrollPane(table), BorderLayout.CENTER)
        panel.preferredSize = Dimension(JBUI.scale(1100), JBUI.scale(600))
        return panel
    }

    override fun createLeftSideActions(): Array<Action> = arrayOf(object : AbstractAction("Rescan") {
        override fun actionPerformed(e: ActionEvent?) {
            rescanRequested = true
            close(CANCEL_EXIT_CODE)
        }
    })

    private fun button(text: String, onClick: () -> Unit) = JButton(text).apply { addActionListener { onClick() } }

    private fun setAll(predicate: (Int) -> Boolean) {
        for (i in rows.indices) checked[i] = predicate(i)
        model.fireTableDataChanged()
        updateSummary()
    }

    private fun updateSummary() {
        val danger = rows.count { it.verdict == Verdict.DANGER }
        val noise = rows.count { it.verdict == Verdict.NOISE }
        val real = rows.count { it.verdict == Verdict.REAL }
        summary.text = "<html>${root.path}: <b>$noise</b> noise, " +
            (if (danger > 0) "<font color='red'><b>$danger regenerated GUID(s)</b></font>, " else "") +
            "<b>$real</b> real work. Checked: <b>${checked.count { it }}</b></html>"
        isOKActionEnabled = checked.any { it }
    }

    private fun editRules() {
        val state = ChangelistSorterState.getInstance(project)
        var path = state.noiseRulesFile.takeIf { it.isNotBlank() && File(it).isFile }
        if (path == null) {
            val answer = Messages.showYesNoDialog(
                project,
                "Rules come from the defaults bundled with the plugin. Save a copy to a file you can edit? " +
                    "The plugin will read rules from that file from now on (Settings | Tools | Changelist Sorter).",
                "Edit Unity Noise Rules", "Save Copy...", "Cancel", null,
            )
            if (answer != Messages.YES) return
            val descriptor = FileSaverDescriptor("Save Unity Noise Rules", "Rules file", "json")
            val wrapper = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
                .save(LocalFileSystem.getInstance().findFileByIoFile(root), "unity-noise-rules.json") ?: return
            wrapper.file.writeText(NoiseRules.defaultText(), Charsets.UTF_8)
            path = wrapper.file.path
            state.noiseRulesFile = path
        }
        val vFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(File(path)) ?: return
        FileEditorManager.getInstance(project).openFile(vFile, true)
        Messages.showInfoMessage(project, "Edit and save the rules, then press Rescan.", "Edit Unity Noise Rules")
    }

    private inner class Model : AbstractTableModel() {
        private val columns = arrayOf("", "Verdict", "Action", "Path", "Why")
        override fun getRowCount() = rows.size
        override fun getColumnCount() = columns.size
        override fun getColumnName(column: Int) = columns[column]
        override fun getColumnClass(column: Int): Class<*> =
            if (column == 0) Boolean::class.javaObjectType else String::class.java
        override fun isCellEditable(row: Int, column: Int) = column == 0

        override fun getValueAt(row: Int, column: Int): Any {
            val c = rows[row]
            return when (column) {
                0 -> checked[row]
                1 -> when (c.verdict) {
                    Verdict.DANGER -> "GUID!"
                    Verdict.NOISE -> "Noise"
                    Verdict.REAL -> "Real"
                }
                2 -> when (c.change.status) {
                    ChangeStatus.MODIFIED, ChangeStatus.DELETED -> "revert"
                    ChangeStatus.ADDED -> "unstage+delete"
                    ChangeStatus.UNTRACKED -> "delete"
                    ChangeStatus.CONFLICT -> "none"
                }
                3 -> c.change.path
                else -> (c.ruleId?.let { "[$it] " } ?: "") + c.reason
            }
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            if (column != 0) return
            checked[row] = value == true
            fireTableCellUpdated(row, column)
            updateSummary()
        }
    }

    private inner class VerdictRenderer : DefaultTableCellRenderer() {
        override fun getTableCellRendererComponent(
            table: JTable, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, column: Int,
        ): Component {
            val component = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column)
            toolTipText = value?.toString()
            if (!isSelected) {
                foreground = when (rows[table.convertRowIndexToModel(row)].verdict) {
                    Verdict.DANGER -> JBColor.RED
                    Verdict.NOISE -> table.foreground
                    Verdict.REAL -> JBColor.GRAY
                }
            }
            return component
        }
    }
}
