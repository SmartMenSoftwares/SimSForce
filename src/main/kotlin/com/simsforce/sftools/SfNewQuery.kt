package com.simsforce.sftools

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.ui.Messages
import java.io.IOException

// ---------- SF: New > SOQL Query. The CLI has no template for these, so the plugin writes the file. ----------

class NewQueryAction : SfAction(needsFiles = false) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val root = project.guessProjectDir() ?: return
        val validator = object : InputValidatorEx {
            override fun getErrorText(name: String) = SoqlScripts.newFileProblem(root, name)
            override fun checkInput(name: String) = getErrorText(name) == null
            override fun canClose(name: String) = checkInput(name)
        }
        val name = Messages.showInputDialog(
            project, "Name, saved in ${SoqlScripts.folder}:", "New SOQL Query", null, "", validator,
        ) ?: return
        try {
            val file = SoqlScripts.save(root, name, TEMPLATE)
            FileEditorManager.getInstance(project).openFile(file, true)
        } catch (error: IOException) {
            Messages.showErrorDialog(project, "Could not create $name: ${error.message}", "SF: New SOQL Query")
        }
    }

    companion object {
        /** Has a limit, so running it as it is stays quick in an org with many records. */
        const val TEMPLATE = "SELECT Id, Name\nFROM Account\nLIMIT 10\n"
    }
}
