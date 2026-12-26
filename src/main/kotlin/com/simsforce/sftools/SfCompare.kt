package com.simsforce.sftools

import com.google.gson.JsonParser
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManager
import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.execution.ExecutionException
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import java.io.File
import java.nio.file.Path

// ---------- SF: Diff: compares files with the active org ----------

class DiffAction : SfAction(needsFiles = true) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val org = ActiveOrg.read(project) ?: return OrgPicker.open(project)
        FileDocumentManager.getInstance().saveAllDocuments()
        OrgDiff(project, org, files(e).toList()).queue()
    }
}

/**
 * Retrieves the org's version into a temporary project, so nothing in this project changes, then shows both.
 */
internal class OrgDiff(project: Project, private val org: ActiveOrg, private val selected: List<VirtualFile>) :
    Task.Backgroundable(project, "Comparing with ${org.name}", true) {

    private var pairs: List<FilePair> = emptyList()
    private lateinit var notification: SfNotification

    override fun run(indicator: ProgressIndicator) {
        indicator.isIndeterminate = true
        notification = SfNotification(project, "SF: Diff", "${SfNotification.names(selected)} with ${org.name}") { indicator.cancel() }
        val temp = FileUtil.createTempDirectory("sf-diff", null, true)
        File(temp, "force-app").mkdirs()
        File(temp, "sfdx-project.json").writeText("""{"packageDirectories": [{"path": "force-app", "default": true}]}""")

        // Lists what is selected, whatever types it is
        val listed = sf(
            indicator, null,
            listOf("project", "generate", "manifest", "--name", "package", "--output-dir", temp.path) +
                Sf.sourceDirArgs(project, selected.toTypedArray()),
        )
        if (!File(temp, "package.xml").isFile) throw ExecutionException(listed.stderr.ifBlank { listed.stdout }.trim())

        val output = sf(
            indicator, temp.toPath(),
            listOf("project", "retrieve", "start", "--manifest", "package.xml", "--target-org", org.username ?: org.name, "--json"),
        )
        // Components that the org does not have are reported, but do not make the retrieve fail
        problemIn(output.stdout)?.let { throw ExecutionException(it) }

        val retrieved = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(temp.toPath().resolve("force-app")) ?: return
        VfsUtil.markDirtyAndRefresh(false, true, true, retrieved)
        pairs = FilePair.match(selected, retrieved)
    }

    private fun sf(indicator: ProgressIndicator, workDir: Path?, args: List<String>): ProcessOutput {
        val command = Sf.commandLine(project, args)
        if (workDir != null) command.withWorkingDirectory(workDir)
        val output = CapturingProcessHandler(command).runProcessWithProgressIndicator(indicator, 300_000)
        indicator.checkCanceled()
        if (output.isTimeout) throw ExecutionException("sf ${args.take(3).joinToString(" ")} timed out")
        return output
    }

    override fun onCancel() = notification.cancelled()

    override fun onSuccess() {
        val changed = pairs.filter { !it.isSame() }
        val result = when {
            pairs.isEmpty() -> "nothing to compare in the selection"
            changed.isEmpty() -> "no differences from ${org.name}"
            else -> "${changed.size} of ${pairs.size} files differ from ${org.name}"
        }
        notification.completed(result, showOutput = false)
        if (changed.isEmpty()) return
        DiffManager.getInstance().showDiff(project, SimpleDiffRequestChain(changed.map { request(it) }), DiffDialogHints.DEFAULT)
    }

    private fun request(pair: FilePair): SimpleDiffRequest {
        val factory = DiffContentFactory.getInstance()
        fun content(file: VirtualFile?) = if (file == null) factory.createEmpty() else factory.create(project, file)
        val name = (pair.local ?: pair.org)!!.name
        return SimpleDiffRequest(
            name, content(pair.org), content(pair.local),
            if (pair.org == null) "Not in ${org.name}" else "${org.name} (org)",
            if (pair.local == null) "Not in this project" else "Local",
        ).apply { putUserData(DiffUserDataKeys.FORCE_READ_ONLY_CONTENTS, booleanArrayOf(true, false)) }
    }

    override fun onThrowable(error: Throwable) {
        notification.failed(error.message, showOutput = false)
    }

    companion object {
        /** The error in `sf project retrieve start --json` output, or null when it worked. */
        fun problemIn(output: String): String? = try {
            val root = JsonParser.parseString(output.substring(output.indexOf('{').coerceAtLeast(0))).asJsonObject
            val succeeded = root.get("result")?.takeIf { it.isJsonObject }?.asJsonObject?.get("success")?.asBoolean == true
            if (succeeded) null else root.get("message")?.asString ?: "the retrieve failed"
        } catch (_: RuntimeException) {
            output.trim().ifEmpty { "sf returned nothing" }
        }
    }
}

/** A local file and the org's version of it. One is null when only the other exists. */
data class FilePair(val local: VirtualFile?, val org: VirtualFile?) {
    fun isSame(): Boolean {
        if (local == null || org == null) return false
        fun bytes(file: VirtualFile) = file.contentsToByteArray()
        return bytes(local).contentEquals(bytes(org)) || !local.fileType.isBinary && text(local) == text(org)
    }

    /** Line endings and a final newline are not differences: the CLI writes its own. */
    private fun text(file: VirtualFile) = String(file.contentsToByteArray(), Charsets.UTF_8).replace("\r\n", "\n").trimEnd()

    companion object {
        /** [retrieved] is the temporary package folder. */
        fun match(selected: List<VirtualFile>, retrieved: VirtualFile): List<FilePair> {
            val locals = selected.flatMap { filesIn(it) }.distinct().filter { isMetadata(it) }
            val orgFiles = filesIn(retrieved).associateWith { file ->
                VfsUtilCore.getRelativePath(file, retrieved)!!.removePrefix("main/default/").split('/')
            }
            val pairs = locals.map { local ->
                val path = local.path.split('/')
                FilePair(local, orgFiles.entries.firstOrNull { (file, parts) -> file.name == local.name && isWithin(parts, path) }?.key)
            }
            // Files that only the org has, such as one more file in a component. Not when single files were selected.
            val matched = pairs.mapNotNull { it.org }.toSet()
            val folders = selected.filter { it.isDirectory }.flatMap { filesIn(it) }.map { it.parent }.distinct()
            val orgOnly = orgFiles.filter { (file, parts) ->
                file !in matched && folders.any { isWithin(parts.dropLast(1), it.path.split('/')) }
            }.keys
            return pairs + orgOnly.map { FilePair(null, it) }
        }

        /** True when all [parts] are in [path] in the same order. A project can add subfolders, as in classes/utils/Foo.cls. */
        private fun isWithin(parts: List<String>, path: List<String>): Boolean {
            val rest = path.iterator()
            return parts.all { part -> rest.asSequence().any { it == part } }
        }

        private fun filesIn(file: VirtualFile): List<VirtualFile> =
            if (file.isDirectory) VfsUtil.collectChildrenRecursively(file).filter { !it.isDirectory } else listOf(file)

        /** Test and editor files in component folders are never deployed. */
        private fun isMetadata(file: VirtualFile) =
            "/__tests__/" !in file.path && !file.name.startsWith(".") && file.name !in setOf("jsconfig.json", "tsconfig.json")
    }
}

// ---------- SF: Delete: deletes from the active org and this project ----------

class DeleteAction : SfAction(needsFiles = true) {
    override fun update(e: AnActionEvent) {
        super.update(e)
        // Never the whole project
        if (files(e).any { it == e.project?.guessProjectDir() }) e.presentation.isEnabledAndVisible = false
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val org = ActiveOrg.read(project) ?: return OrgPicker.open(project)
        val selected = files(e)
        val type = project.getService(SfOrgCache::class.java).orgs?.firstOrNull { it.username == org.username }?.type
        val answer = Messages.showDialog(
            project, question(selected.toList(), org, type), "SF: Delete",
            arrayOf("Delete", Messages.getCancelButton()), 1, Messages.getWarningIcon(),
        )
        if (answer != 0) return
        Sf.run(
            project, "SF: Delete",
            listOf("project", "delete", "source", "--no-prompt", "--target-org", org.username ?: org.name) +
                Sf.sourceDirArgs(project, selected),
            "${SfNotification.names(selected.toList())} from ${org.name}",
        ) {
            VfsUtil.markDirtyAndRefresh(true, true, true, *selected.mapNotNull { it.parent }.distinct().toTypedArray())
        }
    }

    companion object {
        private const val SHOWN = 10

        fun question(files: List<VirtualFile>, org: ActiveOrg, type: OrgType?): String = buildString {
            append("Delete from the org ${org.name}")
            if (org.alias != null) append(" (${org.username})")
            append(" and from this project?\n\n")
            for (file in files.take(SHOWN)) {
                append(file.name)
                if (file.isDirectory) {
                    append(" (folder, ${VfsUtil.collectChildrenRecursively(file).count { !it.isDirectory }} files)")
                }
                append('\n')
            }
            if (files.size > SHOWN) append("and ${files.size - SHOWN} more\n")
            if (type == OrgType.PRODUCTION) append("\nThis is a PRODUCTION org.\n")
            append("\nThe org's copy cannot be restored from here.")
        }
    }
}
