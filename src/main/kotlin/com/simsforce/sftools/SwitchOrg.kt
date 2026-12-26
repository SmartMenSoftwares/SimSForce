package com.simsforce.sftools

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.execution.ExecutionException
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.Service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.dsl.listCellRenderer.listCellRenderer
import javax.swing.ListCellRenderer

// ---------- Org list (only the fields the picker needs; access tokens are never kept) ----------

/** The sections of the org list, in the order they are shown. */
enum class OrgType(val title: String) {
    PRODUCTION("Production"),
    SANDBOX("Sandbox"),
    SCRATCH("Scratch"),
    DEVELOPER("Developer"),
    TRIAL("Trial"),
    OTHER("Other"), // the CLI did not say what kind of org it is
}

data class SfOrg(
    val username: String,
    val alias: String?,
    val type: OrgType,
    val isDevHub: Boolean = false,
    val isDefault: Boolean = false,
) {
    /** The heading this org is listed under. The current org has its own, at the top. */
    val section: String
        get() = if (isDefault) "Current" else type.title

    val label: String
        get() = buildString {
            append(if (alias != null) "$alias  ($username)" else username)
            if (isDefault) append("  - ${type.title.lowercase()}") // its heading does not say the type
            if (isDevHub) append("  - dev hub")
        }

    /** What the search box matches. The type is on both sides so "sandbox acme" and "acme sandbox" both work. */
    val searchText: String
        get() = "${type.title} $label ${type.title}"
}

object SfOrgs {
    /** Parses `sf org list --json`. The CLI repeats an org in several groups, so merge by username. */
    fun parse(output: String): List<SfOrg> {
        val start = output.indexOf('{') // skip any warning printed before the JSON
        require(start >= 0) { "sf returned no JSON" }
        val root = JsonParser.parseString(output.substring(start)).asJsonObject
        val groups = root.get("result")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalArgumentException(root.text("message") ?: "sf returned no org list")

        return groups.entrySet()
            .filter { it.value.isJsonArray }
            .flatMap { it.value.asJsonArray }
            .filter { it.isJsonObject }
            .map { it.asJsonObject }
            .filter { it.text("username") != null }
            .groupBy { it.text("username")!! }
            .map { (username, rows) ->
                SfOrg(
                    username = username,
                    alias = rows.firstNotNullOfOrNull { it.text("alias") },
                    type = typeOf(rows),
                    isDevHub = rows.any { it.flag("isDevHub") },
                    isDefault = rows.any { it.flag("isDefaultUsername") },
                )
            }
            .let { arrange(it) }
    }

    /** The current org first, then by type, then by name. */
    fun arrange(orgs: List<SfOrg>): List<SfOrg> =
        orgs.sortedWith(compareBy({ !it.isDefault }, { it.type }, { (it.alias ?: it.username).lowercase() }))

    private fun typeOf(rows: List<JsonObject>): OrgType {
        val edition = rows.firstNotNullOfOrNull { it.text("orgEdition") }
        return when {
            rows.any { it.flag("isScratch") } -> OrgType.SCRATCH
            rows.any { it.flag("isSandbox") } -> OrgType.SANDBOX
            rows.any { it.text("trailExpirationDate") != null } -> OrgType.TRIAL // the CLI's spelling
            edition == null -> OrgType.OTHER
            edition.startsWith("Developer", ignoreCase = true) -> OrgType.DEVELOPER
            else -> OrgType.PRODUCTION
        }
    }

    private fun JsonObject.text(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }

    private fun JsonObject.flag(key: String): Boolean =
        get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
}

/** Remembers the org list per project, because the CLI can take many seconds to produce it. */
@Service(Service.Level.PROJECT)
class SfOrgCache {
    @Volatile
    var orgs: List<SfOrg>? = null

    /** True while the list is loading. The status bar item shows it. */
    @Volatile
    var loading = false
}

// ---------- Action ----------

class SwitchOrgAction : SfAction(needsFiles = false) {
    override fun actionPerformed(e: AnActionEvent) {
        OrgPicker.open(e.project ?: return)
    }
}

/** The searchable org list opened from the status bar item (or the Switch Org shortcut). */
object OrgPicker {

    /** A row in the list. [section] is the heading it belongs to, if any. */
    internal sealed class Choice(val label: String, val section: String? = null, val searchText: String = label) {
        class Org(val org: SfOrg) : Choice(org.label, org.section, org.searchText)
        object Add : Choice("+ Add new org...")
        object Refresh : Choice("Refresh list")
        object Manual : Choice("Enter alias or username...")
    }

    /** Puts a heading above the first row of each section, looking only at the rows the search left visible. */
    internal fun renderer(): ListCellRenderer<Choice> = listCellRenderer {
        val choice = value
        text(choice.label)
        val previous = if (index > 0) list.model.getElementAt(index - 1) else null
        if (index >= 0 && choice.section != previous?.section) {
            separator { text = choice.section.orEmpty() } // a plain line when leaving the last section
        }
    }

    fun open(project: Project) {
        val cached = cache(project).orgs
        if (cached != null) showPicker(project, cached) else loadOrgs(project)
    }

    private fun loadOrgs(project: Project) {
        val cache = cache(project)
        if (cache.loading) return // a second click while it is still loading
        cache.loading = true
        ActiveOrgWidget.update(project)
        val toast = Notification("Salesforce", "Loading your Salesforce orgs...", NotificationType.INFORMATION)
        toast.notify(project)

        object : Task.Backgroundable(project, "Loading Salesforce orgs", true) {
            private var orgs: List<SfOrg> = emptyList()

            override fun run(indicator: ProgressIndicator) {
                indicator.isIndeterminate = true
                val command = Sf.commandLine(project, listOf("org", "list", "--json", "--skip-connection-status"))
                val output = CapturingProcessHandler(command).runProcessWithProgressIndicator(indicator, TIMEOUT_MS)
                indicator.checkCanceled()
                if (output.isTimeout) throw ExecutionException("sf org list timed out")
                orgs = SfOrgs.parse(output.stdout)
            }

            override fun onSuccess() {
                cache(project).orgs = orgs
                showPicker(project, orgs)
            }

            override fun onFinished() {
                cache.loading = false
                toast.expire()
                ActiveOrgWidget.update(project)
            }

            override fun onThrowable(error: Throwable) {
                Messages.showErrorDialog(project, "Could not load orgs: ${error.message}", "Switch Org")
                enterManually(project)
            }
        }.queue()
    }

    private fun showPicker(project: Project, orgs: List<SfOrg>) {
        // Mark the current org from the config files, since it may have changed after the list was loaded
        val active = ActiveOrg.read(project)?.username
        val current = SfOrgs.arrange(orgs.map { it.copy(isDefault = it.username == active) })
        val choices = listOf(Choice.Add) + current.map { Choice.Org(it) } + Choice.Refresh + Choice.Manual
        JBPopupFactory.getInstance()
            .createPopupChooserBuilder(choices)
            .setTitle("Switch Org")
            .setRenderer(renderer())
            .setNamerForFiltering { it.searchText }
            .setFilterAlwaysVisible(true) // search box above the list
            .setSelectedValue(choices.firstOrNull { it is Choice.Org } ?: Choice.Add, true)
            .setItemChosenCallback { choice ->
                when (choice) {
                    is Choice.Org -> switchTo(project, choice.org.username)
                    Choice.Add -> addOrg(project)
                    Choice.Refresh -> loadOrgs(project)
                    Choice.Manual -> enterManually(project)
                }
            }
            .createPopup()
            .showCenteredInCurrentWindow(project)
    }

    private fun enterManually(project: Project) {
        val target = Messages.showInputDialog(project, "Org alias or username:", "Switch Org", null)
        if (!target.isNullOrBlank()) switchTo(project, target.trim())
    }

    /** Logs in through the browser. The new org becomes this project's active org. */
    private fun addOrg(project: Project) {
        val alias = Messages.showInputDialog(project, "Alias for this org:", "Add New Org", null)
        if (alias.isNullOrBlank()) return
        val sandbox = Messages.showYesNoCancelDialog(project, "Is this a sandbox?", "Add New Org", null)
        if (sandbox == Messages.CANCEL) return
        val args = mutableListOf("org", "login", "web", "--alias", alias.trim(), "--set-default")
        if (sandbox == Messages.YES) args += listOf("--instance-url", "https://test.salesforce.com")
        Sf.run(project, "SF: Add Org", args, "${alias.trim()}, log in with your browser") {
            cache(project).orgs = null // reload the list next time, so it includes this org
        }
    }

    private fun switchTo(project: Project, target: String) {
        Sf.run(project, "SF: Switch Org", listOf("config", "set", "target-org", target), target)
    }

    private fun cache(project: Project) = project.getService(SfOrgCache::class.java)

    private const val TIMEOUT_MS = 120_000
}
