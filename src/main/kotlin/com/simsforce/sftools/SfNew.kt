package com.simsforce.sftools

import com.google.gson.JsonParser
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.icons.AllIcons
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBTextField
import com.intellij.util.Consumer
import com.intellij.util.ui.FormBuilder
import java.awt.Point
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.Icon
import javax.swing.JComponent

// ---------- SF: New: creates components with `sf template generate` ----------

/** What SF: New can create. [folder] is where Salesforce expects it, [mainFile] is opened once it exists. */
enum class NewComponent(
    val title: String,
    val folder: String,
    private val command: List<String>,
    private val extension: String,
    val templates: Map<String, String> = emptyMap(),
) {
    APEX_CLASS(
        "Apex Class", "classes", listOf("apex", "class"), "cls",
        mapOf(
            "Empty class" to "DefaultApexClass", "Batchable" to "Batchable", "Queueable" to "Queueable",
            "Exception" to "ApexException", "Inbound email service" to "InboundEmailService",
        ),
    ),
    APEX_TEST(
        "Apex Test Class", "classes", listOf("apex", "class"), "cls",
        mapOf("Unit test" to "ApexUnitTest", "Basic unit test" to "BasicUnitTest"),
    ),
    TRIGGER("Apex Trigger", "triggers", listOf("apex", "trigger"), "trigger"),
    LWC("Lightning Web Component", "lwc", listOf("lightning", "component", "--type", "lwc"), "js"),
    AURA("Aura Component", "aura", listOf("lightning", "component", "--type", "aura"), "cmp"),
    PAGE("Visualforce Page", "pages", listOf("visualforce", "page"), "page"),
    VF_COMPONENT("Visualforce Component", "components", listOf("visualforce", "component"), "component");

    private val isBundle get() = this == LWC || this == AURA

    /** Relative to the folder it is created in. */
    fun mainFile(name: String) = if (isBundle) "$name/$name.$extension" else "$name.$extension"

    fun arguments(name: String, outputDir: String, template: String? = null, sObject: String? = null): List<String> =
        listOf("template", "generate") + command + listOf("--name", name, "--output-dir", outputDir) +
            (if (template != null) listOf("--template", template) else emptyList()) +
            (if (sObject != null) listOf("--sobject", sObject) else emptyList()) +
            (if (this == PAGE || this == VF_COMPONENT) listOf("--label", name) else emptyList())

    /** Why Salesforce would reject [name], or null when it is fine. */
    fun problemWith(name: String): String? = when {
        name.isEmpty() -> "Enter a name"
        !Regex("[A-Za-z]\\w*").matches(name) -> "Use only letters, numbers and underscores, starting with a letter"
        name.endsWith("_") || "__" in name -> "The name cannot end with an underscore or have two in a row"
        name.length > 40 -> "The name can have at most 40 characters"
        this == LWC && !name[0].isLowerCase() -> "The name must start with a lowercase letter"
        else -> null
    }

    /**
     * The folder to create it in, relative to [root]: the one selected or nearest to the selection,
     * or else the standard place in the package.
     */
    fun targetFolder(root: VirtualFile, selected: VirtualFile?): String {
        val start = selected?.let { if (it.isDirectory) it else it.parent }?.takeIf { VfsUtilCore.isAncestor(root, it, true) }
        for (dir in generateSequence(start) { it.parent }.takeWhile { it != root }) {
            // Classes and triggers can be organized in subfolders
            if (dir.name == folder) return relative(if (isBundle) dir else start!!, root)
            dir.findChild(folder)?.takeIf { it.isDirectory }?.let { return relative(it, root) }
        }
        val packages = packages(root)
        val inPackage = start?.let { relative(it, root) }
            ?.let { path -> packages.firstOrNull { path == it || path.startsWith("$it/") } }
        val home = inPackage ?: packages.firstOrNull() ?: "force-app"
        return if (root.findFileByRelativePath("$home/$folder") != null) "$home/$folder" else "$home/main/default/$folder"
    }

    private fun relative(file: VirtualFile, root: VirtualFile) = VfsUtilCore.getRelativePath(file, root) ?: file.path

    /** The package folders in sfdx-project.json, with the default one first. */
    private fun packages(root: VirtualFile): List<String> = try {
        val text = root.findChild("sfdx-project.json")?.let { VfsUtilCore.loadText(it) } ?: return emptyList()
        JsonParser.parseString(text).asJsonObject.getAsJsonArray("packageDirectories").map { it.asJsonObject }
            .sortedByDescending { it.get("default")?.asBoolean == true }
            .map { it.get("path").asString.removePrefix("./").trim('/') }
    } catch (_: Exception) {
        emptyList() // unreadable project file: use the standard folder
    }
}

abstract class NewComponentAction(private val type: NewComponent) : SfAction(needsFiles = false) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val root = project.guessProjectDir() ?: return
        val folder = type.targetFolder(root, files(e).firstOrNull())
        val dialog = NewComponentDialog(project, type, folder, root)
        if (!dialog.showAndGet()) return

        val created = Path.of(root.path, folder, type.mainFile(dialog.name))
        Sf.run(project, "SF: New ${type.title}", type.arguments(dialog.name, folder, dialog.template, dialog.sObject), dialog.name) {
            // Also refreshes the new files in the project tree
            val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(created) ?: return@run
            file.parent?.refresh(true, true)
            ApplicationManager.getApplication().invokeLater({
                FileEditorManager.getInstance(project).openFile(file, true)
            }, project.disposed)
        }
    }
}

class NewApexClassAction : NewComponentAction(NewComponent.APEX_CLASS)
class NewApexTestAction : NewComponentAction(NewComponent.APEX_TEST)
class NewTriggerAction : NewComponentAction(NewComponent.TRIGGER)
class NewLwcAction : NewComponentAction(NewComponent.LWC)
class NewAuraAction : NewComponentAction(NewComponent.AURA)
class NewPageAction : NewComponentAction(NewComponent.PAGE)
class NewVfComponentAction : NewComponentAction(NewComponent.VF_COMPONENT)

private class NewComponentDialog(
    project: Project, private val type: NewComponent, private val folder: String, private val root: VirtualFile,
) : DialogWrapper(project) {
    private val nameField = JBTextField(30)
    private val templateField = ComboBox(type.templates.keys.toTypedArray())
    private val sObjectField = if (type == NewComponent.TRIGGER) TriggerObjectField(project) else null

    val name get() = nameField.text.trim()
    val template get() = type.templates[templateField.selectedItem]
    val sObject get() = sObjectField?.text?.trim()

    init {
        title = "New ${type.title}"
        setOKButtonText("Create")
        init()
    }

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder().apply {
        addLabeledComponent("Name:", nameField)
        if (sObjectField != null) addLabeledComponent("Object:", sObjectField)
        if (type.templates.isNotEmpty()) addLabeledComponent("Template:", templateField)
        addTooltip("Created in $folder")
    }.panel

    override fun getPreferredFocusedComponent() = nameField

    override fun doValidate(): ValidationInfo? {
        type.problemWith(name)?.let { return ValidationInfo(it, nameField) }
        if (root.findFileByRelativePath("$folder/${type.mainFile(name)}") != null) {
            return ValidationInfo("$name already exists in $folder", nameField)
        }
        if (sObject != null && !Regex("[A-Za-z]\\w*").matches(sObject!!)) {
            return ValidationInfo("Choose an object", sObjectField)
        }
        return null
    }
}

// ---------- Status bar icon that opens the SF: New menu ----------

class NewWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = NewWidget.ID
    override fun getDisplayName() = "Salesforce New"
    override fun createWidget(project: Project): StatusBarWidget = NewWidget(project)
}

class NewWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.IconPresentation {
    override fun ID() = ID
    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this
    override fun getIcon(): Icon = AllIcons.General.Add
    override fun getTooltipText() = "SF: New"

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer { event ->
        val group = ActionManager.getInstance().getAction("SfTools.New") as ActionGroup
        val popup = JBPopupFactory.getInstance().createActionGroupPopup(
            "SF: New", group, SimpleDataContext.getProjectContext(project),
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, false,
        )
        popup.show(RelativePoint(event.component, Point(0, -popup.content.preferredSize.height))) // above the status bar
    }

    companion object {
        const val ID = "SfTools.New"
    }
}
