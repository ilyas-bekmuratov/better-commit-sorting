import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel

class ChoiceDialog private constructor(
    project: Project?,
    dialogTitle: String,
    private val message: String,
    options: Array<String>,
    initial: String?,
) : DialogWrapper(project, true) {

    private val combo = ComboBox(options)

    init {
        title = dialogTitle
        if (initial != null) combo.selectedItem = initial
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        add(JBLabel(message), BorderLayout.NORTH)
        add(combo, BorderLayout.CENTER)
    }

    override fun getPreferredFocusedComponent(): JComponent = combo

    companion object {
        fun choose(project: Project?, title: String, message: String, options: Array<String>, initial: String? = null): Int {
            val dialog = ChoiceDialog(project, title, message, options, initial)
            return if (dialog.showAndGet()) dialog.combo.selectedIndex else -1
        }
    }
}
