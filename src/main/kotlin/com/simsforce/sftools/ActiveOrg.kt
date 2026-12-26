package com.simsforce.sftools

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.openapi.wm.WindowManager
import com.intellij.util.Consumer
import com.intellij.util.concurrency.AppExecutorUtil
import java.awt.Component
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.swing.Icon

// ---------- Active org, read from the sf CLI's own config files (much faster than running sf) ----------

data class ActiveOrg(val alias: String?, val username: String?, val fromProject: Boolean) {
    val name: String get() = alias ?: username.orEmpty()

    companion object {
        fun read(project: Project): ActiveOrg? =
            read(project.basePath?.let { Path.of(it) }, Path.of(System.getProperty("user.home")))

        /** The project's own target-org wins; otherwise the global one applies. */
        fun read(projectDir: Path?, home: Path): ActiveOrg? {
            val local = projectDir?.let { targetOrg(it) }
            val target = local ?: targetOrg(home) ?: return null
            val aliases = json(home.resolve(".sfdx/alias.json"))?.get("orgs")
                ?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()

            // target-org may hold either an alias or a username
            val usernameOfAlias = aliases.text(target)
            return if (usernameOfAlias != null) {
                ActiveOrg(target, usernameOfAlias, local != null)
            } else {
                val alias = aliases.keySet().firstOrNull { aliases.text(it) == target }
                ActiveOrg(alias, target, local != null)
            }
        }

        private fun targetOrg(dir: Path) = json(dir.resolve(".sf/config.json"))?.text("target-org")

        private fun json(file: Path): JsonObject? = try {
            if (Files.isRegularFile(file)) JsonParser.parseString(Files.readString(file)).asJsonObject else null
        } catch (_: Exception) {
            null // unreadable or half-written file: treat as not set
        }

        private fun JsonObject.text(key: String): String? =
            get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
    }
}

// ---------- Status bar item ----------

class ActiveOrgWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = ActiveOrgWidget.ID
    override fun getDisplayName() = "Salesforce Active Org"
    override fun createWidget(project: Project): StatusBarWidget = ActiveOrgWidget(project)
}

class ActiveOrgWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.TextPresentation {
    @Volatile
    private var org: ActiveOrg? = null
    private var poll: ScheduledFuture<*>? = null

    override fun ID() = ID
    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun install(statusBar: StatusBar) {
        // Polling also catches switches made in a terminal. It only reads two or three tiny files.
        poll = AppExecutorUtil.getAppScheduledExecutorService()
            .scheduleWithFixedDelay({ refresh() }, 0, 2, TimeUnit.SECONDS)
    }

    private fun refresh() {
        val latest = ActiveOrg.read(project)
        if (latest == org) return
        org = latest
        update(project)
    }

    override fun getText(): String {
        if (project.getService(SfOrgCache::class.java).loading) return "SF: loading orgs..."
        return "SF: ${org?.name ?: "no org"}"
    }

    override fun getAlignment() = Component.CENTER_ALIGNMENT

    override fun getTooltipText(): String {
        val current = org ?: return "No active Salesforce org. Click to choose one."
        val scope = if (current.fromProject) "set for this project" else "global default"
        return "Active Salesforce org: ${current.username} ($scope). Click to switch."
    }

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer { OrgPicker.open(project) }

    override fun dispose() {
        poll?.cancel(false)
    }

    companion object {
        const val ID = "SfTools.ActiveOrg"

        /** Redraws the status bar item. Can be called from any thread. */
        fun update(project: Project) {
            ApplicationManager.getApplication().invokeLater({
                WindowManager.getInstance().getStatusBar(project)?.updateWidget(ID)
            }, project.disposed)
        }
    }
}

// ---------- Status bar icon that opens the active org in the browser ----------

class OpenOrgWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = OpenOrgWidget.ID
    override fun getDisplayName() = "Salesforce Open Org"
    override fun createWidget(project: Project): StatusBarWidget = OpenOrgWidget(project)
}

class OpenOrgWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.IconPresentation {
    override fun ID() = ID
    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this
    override fun getIcon(): Icon = ICON
    override fun getTooltipText() = "Open the active Salesforce org in your browser"

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer {
        // Without an active org there is nothing to open, so offer the list instead
        val org = ActiveOrg.read(project)
        if (org == null) OrgPicker.open(project) else Sf.run(project, "SF: Open", listOf("org", "open"), org.name)
    }

    companion object {
        const val ID = "SfTools.OpenOrg"
        private val ICON = IconLoader.getIcon("/icons/openOrg.svg", OpenOrgWidget::class.java)
    }
}
