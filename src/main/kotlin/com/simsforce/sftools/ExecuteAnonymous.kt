package com.simsforce.sftools

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.LanguageTextField
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.JBUI
import com.simsforce.sftools.apex.ApexFileType
import com.simsforce.sftools.apex.ApexLanguage
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.io.IOException
import javax.swing.JComponent
import javax.swing.JPanel

// ---------- Execute Anonymous ----------

/**
 * The code in the window, and what was executed before. Kept in the project's workspace file, which survives
 * restarts and is not meant to be shared in git.
 */
@Service(Service.Level.PROJECT)
@State(name = "SfToolsAnonymousApex", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class AnonymousApex : PersistentStateComponent<AnonymousApex.Memory> {
    // The IDE saves these as XML, so they need empty constructors and `var`
    class Entry {
        var code = ""
        var org = ""
        var time = 0L

        /** The first line that is not a comment, to recognize the script by. */
        fun summary(): String {
            val lines = code.lines().map { it.trim() }.filter { it.isNotEmpty() }
            return StringUtil.shortenTextWithEllipsis(lines.firstOrNull { !it.startsWith("//") } ?: lines.firstOrNull().orEmpty(), 80, 0)
        }
    }

    class Memory {
        var code = ""
        var history = mutableListOf<Entry>()
    }

    private var memory = Memory()

    /** What the window shows when it opens. */
    var code: String
        get() = memory.code
        set(value) {
            memory.code = value
        }

    /** Newest first. */
    val history: List<Entry> get() = memory.history

    override fun getState() = memory
    override fun loadState(state: Memory) {
        memory = state
    }

    /** Running the same code again moves it to the top. */
    fun executed(code: String, org: String, time: Long = System.currentTimeMillis()) {
        memory.history.removeIf { it.code.trim() == code.trim() }
        memory.history.add(0, Entry().also { it.code = code; it.org = org; it.time = time })
        while (memory.history.size > MAX_HISTORY) memory.history.removeLast()
    }

    fun clearHistory() = memory.history.clear()

    companion object {
        const val MAX_HISTORY = 50
    }
}

/** Saves scripts where Salesforce projects keep them. */
open class ScriptFolder(val folder: String, private val extension: String) {
    fun fileName(name: String) = name.trim().removeSuffix(extension) + extension

    fun nameProblem(name: String): String? = when {
        name.isBlank() -> "Enter a file name"
        !Regex("\\w[\\w -]*").matches(name.trim().removeSuffix(extension)) -> "Use only letters, numbers, spaces, dashes and underscores"
        else -> null
    }

    /** For a file that must not exist yet. */
    fun newFileProblem(root: VirtualFile, name: String): String? =
        nameProblem(name) ?: find(root, name)?.let { "${it.name} already exists in $folder" }

    fun find(root: VirtualFile, name: String): VirtualFile? = root.findFileByRelativePath("$folder/${fileName(name)}")

    fun save(root: VirtualFile, name: String, code: String): VirtualFile = WriteAction.compute<VirtualFile, IOException> {
        val parent = VfsUtil.createDirectoryIfMissing(root, folder)
        parent.findOrCreateChildData(this, fileName(name)).also { VfsUtil.saveText(it, code) }
    }
}

object ApexScripts : ScriptFolder("scripts/apex", ".apex")
object SoqlScripts : ScriptFolder("scripts/soql", ".soql")

class ExecuteAnonymousAction : SfAction(needsFiles = false) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val org = ActiveOrg.read(project) ?: return OrgPicker.open(project)
        val memory = project.getService(AnonymousApex::class.java)
        val selection = e.getData(CommonDataKeys.EDITOR)?.selectionModel?.selectedText
            ?.takeIf { e.getData(CommonDataKeys.VIRTUAL_FILE)?.fileType == ApexFileType }

        val dialog = ExecuteAnonymousDialog(project, org, selection ?: memory.code)
        val execute = dialog.showAndGet()
        memory.code = dialog.code
        if (!execute) return
        dialog.saveAs?.let { name ->
            try {
                ApexScripts.save(project.guessProjectDir() ?: return@let, name, dialog.code)
            } catch (error: IOException) {
                Messages.showErrorDialog(project, "Could not save $name: ${error.message}", "SF: Execute Anonymous")
            }
        }

        SfExecute.apex(project, org, dialog.code)
    }
}

/**
 * An editor with the same colors as a .cls file. LanguageTextField puts an Apex file behind the text, which the
 * colors for methods, fields and queries need.
 */
internal class ApexTextField(project: Project, text: String) :
    LanguageTextField(ApexLanguage, project, text.replace("\r\n", "\n"), false) {

    init {
        setFontInheritedFromLAF(false) // the editor's font, not the dialog's
        addSettingsProvider {
            it.colorsScheme = EditorColorsManager.getInstance().globalScheme
            it.settings.isLineNumbersShown = true
            it.setVerticalScrollbarVisible(true)
            it.setHorizontalScrollbarVisible(true)
        }
    }
}

private class ExecuteAnonymousDialog(private val project: Project, org: ActiveOrg, initial: String) : DialogWrapper(project) {
    private val memory = project.getService(AnonymousApex::class.java)
    private val editor = ApexTextField(project, initial)
    private val saveBox = JBCheckBox("Save to file:", false)
    private val nameField = JBTextField(24)
    private val historyLink = ActionLink("History") { showHistory() }
    private val clearLink = ActionLink("Clear history") { clearHistory() }

    val code: String get() = editor.text

    /** The file name to save to, or null when the box is not checked. */
    val saveAs: String? get() = nameField.text.trim().takeIf { saveBox.isSelected }

    init {
        title = "Execute Anonymous Apex in ${org.name}"
        setOKButtonText("Execute")
        editor.preferredSize = JBUI.size(700, 380)
        historyLink.setDropDownLinkIcon()
        nameField.isEnabled = false
        nameField.emptyText.text = "Name, saved in ${ApexScripts.folder}"
        saveBox.addActionListener {
            nameField.isEnabled = saveBox.isSelected
            if (saveBox.isSelected) nameField.requestFocusInWindow()
        }
        updateLinks()
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        add(JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(12), 0)).apply {
            add(historyLink)
            add(clearLink)
        }, BorderLayout.NORTH)
        add(editor, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(4), 0)).apply {
            add(saveBox)
            add(nameField)
        }, BorderLayout.SOUTH)
    }

    override fun getPreferredFocusedComponent(): JComponent = editor
    override fun getDimensionServiceKey() = "SfTools.ExecuteAnonymous" // remembers the size

    override fun doValidate(): ValidationInfo? = when {
        code.isBlank() -> ValidationInfo("Enter some Apex code", editor)
        else -> saveAs?.let { ApexScripts.nameProblem(it) }?.let { ValidationInfo(it, nameField) }
    }

    override fun doOKAction() {
        val existing = saveAs?.let { name -> project.guessProjectDir()?.let { ApexScripts.find(it, name) } }
        if (existing != null) {
            val answer = Messages.showYesNoDialog(
                project, "${existing.name} already exists in ${ApexScripts.folder}. Replace it?", title,
                "Replace", Messages.getCancelButton(), Messages.getWarningIcon(),
            )
            if (answer != Messages.YES) return
        }
        super.doOKAction()
    }

    private fun updateLinks() {
        historyLink.text = "History (${memory.history.size})"
        historyLink.isEnabled = memory.history.isNotEmpty()
        clearLink.isVisible = memory.history.isNotEmpty()
    }

    /** A searchable list; the search also looks inside the code. */
    private fun showHistory() {
        JBPopupFactory.getInstance()
            .createPopupChooserBuilder(memory.history.toList())
            .setTitle("Executed Before")
            .setRenderer(SimpleListCellRenderer.create("") {
                "${it.summary()}    ${it.org}, ${DateFormatUtil.formatPrettyDateTime(it.time)}"
            })
            .setNamerForFiltering { "${it.code} ${it.org}" }
            .setFilterAlwaysVisible(true)
            .setItemChosenCallback { editor.text = it.code }
            .createPopup()
            .showUnderneathOf(historyLink)
    }

    private fun clearHistory() {
        val answer = Messages.showYesNoDialog(
            project, "Remove all ${memory.history.size} scripts from the history? Saved files are kept.", title,
            "Clear", Messages.getCancelButton(), Messages.getQuestionIcon(),
        )
        if (answer != Messages.YES) return
        memory.clearHistory()
        updateLinks()
    }
}
