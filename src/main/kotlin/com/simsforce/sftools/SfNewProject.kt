package com.simsforce.sftools

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import javax.swing.JComponent

// ---------- SF: New > Salesforce Project ----------

object NewSfProject {
    const val PROJECT_FILE = "sfdx-project.json"

    val TEMPLATES = mapOf(
        "Standard" to "standard", "Empty" to "empty", "Analytics" to "analytics", "Agent" to "agent",
    )

    /** Run in the folder that will hold the project, so that a path with spaces is never an argument. */
    fun arguments(name: String, template: String, manifest: Boolean): List<String> =
        listOf("template", "generate", "project", "--name", name, "--template", template) +
            (if (manifest) listOf("--manifest") else emptyList())

    fun nameProblem(name: String): String? = when {
        name.isEmpty() -> "Enter a name"
        !Regex("[A-Za-z0-9][\\w-]*").matches(name) -> "Use only letters, numbers, dashes and underscores"
        else -> null
    }

    fun locationProblem(location: String, name: String): String? {
        val folder = try {
            Path.of(location)
        } catch (_: InvalidPathException) {
            return "This is not a valid folder"
        }
        if (location.isBlank() || !folder.isAbsolute || !Files.isDirectory(folder)) return "Choose an existing folder"
        // The CLI looks upward for the project file, so projects inside each other get mixed up
        val outer = generateSequence(folder.normalize()) { it.parent }.firstOrNull { Files.exists(it.resolve(PROJECT_FILE)) }
        if (outer != null) return "Choose a folder outside the Salesforce project ${outer.fileName}"
        if (Files.exists(folder.resolve(name))) return "$name already exists in this folder"
        return null
    }
}

class NewProjectAction : SfAction(needsFiles = false) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val dialog = NewProjectDialog(project)
        if (!dialog.showAndGet()) return

        val location = Path.of(dialog.location)
        val created = location.resolve(dialog.name)
        Sf.run(
            project, "SF: New Project", NewSfProject.arguments(dialog.name, dialog.template, dialog.manifest), dialog.name, location,
        ) {
            if (!Files.exists(created.resolve(NewSfProject.PROJECT_FILE))) return@run // the error is in the console
            ApplicationManager.getApplication().invokeLater({
                // Asks whether to use this window or a new one, unless that is set in the IDE's settings
                ProjectUtil.openOrImport(created, project, false)
            }, project.disposed)
        }
    }
}

private class NewProjectDialog(project: Project) : DialogWrapper(project) {
    private val nameField = JBTextField(30)
    private val locationField = TextFieldWithBrowseButton()
    private val templateField = ComboBox(NewSfProject.TEMPLATES.keys.toTypedArray())
    private val manifestField = JBCheckBox("Add manifest/package.xml", true)

    val name get() = nameField.text.trim()
    val location get() = locationField.text.trim()
    val template get() = NewSfProject.TEMPLATES.getValue(templateField.selectedItem as String)
    val manifest get() = manifestField.isSelected

    init {
        title = "New Salesforce Project"
        setOKButtonText("Create")
        locationField.addBrowseFolderListener(
            project, FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("Project Location"),
        )
        // Next to the current project
        locationField.text = project.basePath?.let { Path.of(it).parent?.toString() }.orEmpty()
        init()
    }

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent("Name:", nameField)
        .addLabeledComponent("Location:", locationField)
        .addLabeledComponent("Template:", templateField)
        .addComponent(manifestField)
        .panel

    override fun getPreferredFocusedComponent() = nameField

    override fun doValidate(): ValidationInfo? =
        NewSfProject.nameProblem(name)?.let { ValidationInfo(it, nameField) }
            ?: NewSfProject.locationProblem(location, name)?.let { ValidationInfo(it, locationField.textField) }
}
