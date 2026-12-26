package com.simsforce.sftools

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.impl.LoadTextUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.content.ContentFactory
import com.simsforce.sftools.apex.ApexLexer
import com.simsforce.sftools.apex.ApexTokens
import java.nio.file.Path

// ---------- Console (one per project) ----------

@Service(Service.Level.PROJECT)
class SfConsole(private val project: Project) : Disposable {
    val view: ConsoleView by lazy {
        TextConsoleBuilderFactory.getInstance().createBuilder(project).console.also {
            Disposer.register(this, it)
        }
    }
    override fun dispose() {}
}

class SfToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val console = project.getService(SfConsole::class.java).view
        val content = ContentFactory.getInstance().createContent(console.component, "", false)
        toolWindow.contentManager.addContent(content)
    }
}

// ---------- Runs `sf` and streams output to the console ----------

object Sf {
    fun commandLine(project: Project, args: List<String>): GeneralCommandLine {
        // On Windows, sf is sf.cmd, so run it through cmd.exe
        val cmd = if (SystemInfo.isWindows) listOf("cmd.exe", "/c", "sf") + args else listOf("sf") + args

        return GeneralCommandLine(cmd)
            .withWorkDirectory(project.basePath)
            .withCharset(Charsets.UTF_8)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
    }

    /**
     * Runs `sf` with [args] and shows its progress as a notification.
     * @param title the action, such as "SF: Deploy"
     * @param detail what it works on, such as "Foo.cls to my-sandbox"
     * @param workDir where to run, if not in the project folder
     * @param onDone called when it ends, also when it failed
     */
    fun run(
        project: Project, title: String, args: List<String>, detail: String = "", workDir: Path? = null, onDone: () -> Unit = {},
    ) {
        val command = commandLine(project, args)
        if (workDir != null) command.withWorkingDirectory(workDir)
        start(project, title, detail, command, "sf ${args.joinToString(" ")}", onDone)
    }

    internal fun start(
        project: Project, title: String, detail: String, command: GeneralCommandLine, shownCommand: String, onDone: () -> Unit,
    ) {
        ToolWindowManager.getInstance(project).getToolWindow("Salesforce")?.show()
        val console = project.getService(SfConsole::class.java).view
        console.clear()
        console.print("> $shownCommand\n\n", ConsoleViewContentType.SYSTEM_OUTPUT)

        try {
            val handler = OSProcessHandler(command)
            val notification = SfNotification(project, title, detail) { handler.destroyProcess() }
            console.attachToProcess(handler)
            handler.addProcessListener(object : ProcessListener {
                override fun processTerminated(event: ProcessEvent) {
                    notification.finished(event.exitCode)
                    onDone()
                }
            })
            handler.startNotify()
        } catch (e: ExecutionException) {
            Messages.showErrorDialog(project, "Could not run sf: ${e.message}", title)
        }
    }

    /** Paths relative to the project root, so spaces in the OneDrive path never reach the command. */
    fun sourceDirArgs(project: Project, files: Array<VirtualFile>): List<String> {
        val root = project.guessProjectDir() ?: return emptyList()
        return files.flatMap { f ->
            listOf("--source-dir", VfsUtilCore.getRelativePath(f, root) ?: f.path)
        }
    }
}

// ---------- Base action ----------

abstract class SfAction(private val needsFiles: Boolean) : AnAction(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val hasFiles = !e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY).isNullOrEmpty()
        e.presentation.isEnabledAndVisible = e.project != null && (!needsFiles || hasFiles)
    }

    /** " to my-sandbox", for notifications. */
    protected fun orgName(project: Project, preposition: String) =
        ActiveOrg.read(project)?.let { " $preposition ${it.name}" }.orEmpty()

    protected fun files(e: AnActionEvent): Array<VirtualFile> =
        e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY) ?: emptyArray()
}

// ---------- Actions ----------

class DeployAction : SfAction(needsFiles = true) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val selected = files(e)
        Sf.run(
            project, "SF: Deploy", listOf("project", "deploy", "start") + Sf.sourceDirArgs(project, selected),
            SfNotification.names(selected.toList()) + orgName(project, "to"),
        )
    }
}

class RetrieveAction : SfAction(needsFiles = true) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val selected = files(e)
        Sf.run(
            project, "SF: Retrieve", listOf("project", "retrieve", "start") + Sf.sourceDirArgs(project, selected),
            SfNotification.names(selected.toList()) + orgName(project, "from"),
        ) {
            // Reload retrieved files from disk
            VfsUtil.markDirtyAndRefresh(true, true, true, *selected)
        }
    }
}

/** Only shown when the selection includes an Apex class with @isTest. */
class RunTestAction : SfAction(needsFiles = true) {
    override fun update(e: AnActionEvent) {
        super.update(e)
        if (e.presentation.isVisible) e.presentation.isEnabledAndVisible = files(e).any { isTestClass(it) }
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val classes = files(e).filter { isTestClass(it) }.map { it.nameWithoutExtension }
        if (classes.isEmpty()) return
        val args = listOf("apex", "run", "test") +
                classes.flatMap { listOf("--class-names", it) } +
                listOf("--result-format", "human", "--synchronous")
        Sf.run(project, "SF: Run Test", args, classes.joinToString(", ") + orgName(project, "in"))
    }

    companion object {
        fun isTestClass(file: VirtualFile): Boolean {
            if (file.isDirectory || !file.extension.equals("cls", ignoreCase = true)) return false
            // Prefer the editor's text, which may not be saved yet
            val text = FileDocumentManager.getInstance().getCachedDocument(file)?.immutableCharSequence
                ?: LoadTextUtil.loadText(file)
            if (!text.contains("@isTest", ignoreCase = true)) return false
            // Use the lexer, so @isTest in a comment or string does not count
            val lexer = ApexLexer()
            lexer.start(text, 0, text.length, 0)
            while (lexer.tokenType != null) {
                if (lexer.tokenType == ApexTokens.ANNOTATION && lexer.tokenText.equals("@isTest", ignoreCase = true)) return true
                lexer.advance()
            }
            return false
        }
    }
}

/** Opens the active org, or the selected page, flow or agent in its builder. */
class OpenAction : SfAction(needsFiles = false) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        Sf.run(project, "SF: Open", listOf("org", "open") + sourceFileArgs(project, files(e)), ActiveOrg.read(project)?.name.orEmpty())
    }

    companion object {
        /** The only file types `sf org open --source-file` supports. */
        private val OPENABLE = listOf(".page", ".flexipage-meta.xml", ".flow-meta.xml", ".bot-meta.xml")

        fun sourceFileArgs(project: Project, files: Array<VirtualFile>): List<String> {
            val file = files.singleOrNull { f -> OPENABLE.any { f.name.endsWith(it) } } ?: return emptyList()
            val root = project.guessProjectDir()
            return listOf("--source-file", root?.let { VfsUtilCore.getRelativePath(file, it) } ?: file.path)
        }
    }
}
