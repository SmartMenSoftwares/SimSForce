package com.simsforce.sftools

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.impl.LoadTextUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.simsforce.sftools.apex.Soql

// ---------- SF: Execute: runs an .apex script or a .soql query ----------

object SfExecute {
    fun apex(project: Project, org: ActiveOrg, code: String, detail: String = "in ${org.name}") {
        project.getService(AnonymousApex::class.java).executed(code, org.name)
        runWithFile(project, org, "SF: Execute Anonymous", listOf("apex", "run"), code, ".apex", detail)
    }

    fun query(project: Project, org: ActiveOrg, query: String, detail: String) =
        runWithFile(project, org, "SF: Execute Query", listOf("data", "query"), query, ".soql", detail)

    /** Passes [text] in a temporary file, because quotes and line breaks do not survive the Windows command line. */
    private fun runWithFile(
        project: Project, org: ActiveOrg, title: String, command: List<String>, text: String, extension: String, detail: String,
    ) {
        val file = FileUtil.createTempFile("sf-execute", extension, true)
        file.writeText(text)
        Sf.run(project, title, command + listOf("--file", file.path, "--target-org", org.username ?: org.name), detail) { file.delete() }
    }

    /** The selected text, or else the whole file, including changes that are not saved yet. */
    fun textToRun(file: VirtualFile, editor: Editor?): String {
        val documents = FileDocumentManager.getInstance()
        val selected = editor?.takeIf { documents.getFile(it.document) == file }?.selectionModel?.selectedText
        if (!selected.isNullOrBlank()) return selected
        return (documents.getCachedDocument(file)?.immutableCharSequence ?: LoadTextUtil.loadText(file)).toString()
    }

    /** Why [query], without its comments, cannot be run, or null. */
    fun queryProblem(query: String): String? = when {
        query.isBlank() -> "There is no query to execute."
        Soql.count(query) > 1 -> "Salesforce runs one query at a time. Select the one to execute, then try again."
        else -> null
    }
}

/** Only shown for one .apex or .soql file. */
class ExecuteFileAction : SfAction(needsFiles = true) {
    override fun update(e: AnActionEvent) {
        super.update(e)
        if (e.presentation.isVisible) e.presentation.isEnabledAndVisible = isApex(e) || isSoql(e)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = files(e).singleOrNull() ?: return
        val org = ActiveOrg.read(project) ?: return OrgPicker.open(project)
        val text = SfExecute.textToRun(file, e.getData(CommonDataKeys.EDITOR))
        val detail = "${file.name} in ${org.name}"
        if (isApex(e)) {
            if (text.isBlank()) Messages.showInfoMessage(project, "There is no code to execute.", "SF: Execute")
            else SfExecute.apex(project, org, text, detail)
            return
        }
        val query = Soql.withoutComments(text)
        val problem = SfExecute.queryProblem(query)
        if (problem != null) Messages.showInfoMessage(project, problem, "SF: Execute")
        else SfExecute.query(project, org, query, detail)
    }

    private fun isApex(e: AnActionEvent) = hasExtension(e, "apex")
    private fun isSoql(e: AnActionEvent) = hasExtension(e, "soql")
    private fun hasExtension(e: AnActionEvent, extension: String) =
        files(e).singleOrNull()?.let { !it.isDirectory && it.extension.equals(extension, ignoreCase = true) } == true
}
