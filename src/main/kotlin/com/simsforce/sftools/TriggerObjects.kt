package com.simsforce.sftools

import com.google.gson.JsonParser
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.search.FilenameIndex
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.ScrollingUtil
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.fields.ExtendableTextComponent
import com.intellij.ui.components.fields.ExtendableTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent

// ---------- The objects that a trigger can be on ----------

data class TriggerObject(val name: String, val label: String = "")

/** Remembers each org's objects while the project is open, because the CLI can take many seconds to list them. */
@Service(Service.Level.PROJECT)
class TriggerObjects(private val project: Project) {
    private val byOrg = ConcurrentHashMap<String, List<TriggerObject>>()

    fun cached(org: ActiveOrg): List<TriggerObject>? = byOrg[org.name]

    /** Objects to show while the org's own list is loading: common ones, and custom ones in the project. */
    fun known(): List<TriggerObject> {
        val custom = if (DumbService.isDumb(project)) emptyList() else {
            FilenameIndex.getAllFilenames(project).filter { it.endsWith(SUFFIX) }.map { it.removeSuffix(SUFFIX) }
                .filter { !it.endsWith("__mdt") }
        }
        return (COMMON + custom).distinct().map { TriggerObject(it) }
    }

    /** Runs `sf`, so call it from a background thread. */
    fun load(org: ActiveOrg): List<TriggerObject> {
        // In a file, so the command line does not have to quote it
        val query = FileUtil.createTempFile("trigger-objects", ".soql", true)
        try {
            query.writeText("SELECT QualifiedApiName, Label FROM EntityDefinition WHERE IsApexTriggerable = true")
            val args = listOf("data", "query", "--file", query.path, "--target-org", org.username ?: org.name, "--json")
            val output = CapturingProcessHandler(Sf.commandLine(project, args)).runProcess(120_000)
            return parse(output.stdout).also { byOrg[org.name] = it }
        } finally {
            query.delete()
        }
    }

    companion object {
        private const val SUFFIX = ".object-meta.xml"
        private val COMMON = listOf(
            "Account", "Asset", "Campaign", "Case", "Contact", "Contract", "Event", "Lead", "Opportunity",
            "OpportunityLineItem", "Order", "OrderItem", "Product2", "Quote", "Task", "User",
        )

        fun parse(output: String): List<TriggerObject> {
            val start = output.indexOf('{') // skip any warning printed before the JSON
            require(start >= 0) { "sf returned no JSON" }
            val root = JsonParser.parseString(output.substring(start)).asJsonObject
            val result = root.get("result")?.takeIf { it.isJsonObject }?.asJsonObject
            val records = result?.get("records")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: throw IllegalArgumentException(root.get("message")?.asString ?: "sf returned no objects")
            return records.map { it.asJsonObject }.map { row ->
                TriggerObject(row.get("QualifiedApiName").asString, row.get("Label")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty())
            }
        }

        /** Objects whose name or label contains every word of [query]; names that start with it come first. */
        fun search(objects: List<TriggerObject>, query: String): List<TriggerObject> {
            val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return objects
                .filter { item -> words.all { item.name.contains(it, true) || item.label.contains(it, true) } }
                .sortedWith(
                    compareBy(
                        { !it.name.equals(query.trim(), true) },
                        { !it.name.startsWith(query.trim(), true) },
                        { it.name.endsWith("ChangeEvent") }, // rarely wanted, and there is one for most objects
                        { it.name.lowercase() },
                    ),
                )
        }
    }
}

// ---------- The dropdown ----------

/** The search box and list inside the dropdown. */
internal class ObjectList(private val onChosen: (String) -> Unit) : JPanel(BorderLayout()) {
    val search = SearchTextField(false)
    val list = JBList(CollectionListModel<TriggerObject>())
    private val status = JBLabel(" ", UIUtil.ComponentStyle.SMALL, UIUtil.FontColor.BRIGHTER)
    private var objects = emptyList<TriggerObject>()

    init {
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.setEmptyText("No match. Press Enter to use this name.")
        list.cellRenderer = object : ColoredListCellRenderer<TriggerObject>() {
            override fun customizeCellRenderer(
                list: JList<out TriggerObject>, value: TriggerObject, index: Int, selected: Boolean, hasFocus: Boolean,
            ) {
                append(value.name)
                if (value.label.isNotEmpty() && value.label != value.name) {
                    append("  ${value.label}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            }
        }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (list.locationToIndex(e.point) >= 0) choose()
            }
        })
        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = refilter(null)
        })
        ScrollingUtil.installActions(list, search.textEditor) // Up, Down, Page Up and Page Down from the search box
        search.textEditor.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode != KeyEvent.VK_ENTER) return
                e.consume()
                choose()
            }
        })
        status.border = JBUI.Borders.empty(3, 6)
        add(search, BorderLayout.NORTH)
        add(JBScrollPane(list), BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
    }

    /** Can be called while the list is open: what was typed and selected stays. */
    fun show(objects: List<TriggerObject>, message: String) {
        this.objects = objects
        status.text = message
        refilter(list.selectedValue?.name)
    }

    fun choose() {
        val name = list.selectedValue?.name ?: search.text.trim()
        if (name.isNotEmpty()) onChosen(name)
    }

    private fun refilter(keep: String?) {
        val found = TriggerObjects.search(objects, search.text)
        (list.model as CollectionListModel<TriggerObject>).replaceAll(found)
        if (found.isEmpty()) return
        list.selectedIndex = found.indexOfFirst { it.name == keep }.coerceAtLeast(0)
        list.ensureIndexIsVisible(list.selectedIndex)
    }
}

/** Shows the chosen object, and opens the searchable list when clicked. */
class TriggerObjectField(private val project: Project) : ExtendableTextField(30) {
    private val service = project.getService(TriggerObjects::class.java)
    private val org = ActiveOrg.read(project)
    private var objects = org?.let { service.cached(it) } ?: service.known()
    private var message = ""
    private var popup: JBPopup? = null
    private var openList: ObjectList? = null

    init {
        isEditable = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        emptyText.text = "Choose an object"
        addExtension(ExtendableTextComponent.Extension.create(AllIcons.General.ArrowDown, "Choose an object") { open() })
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (!e.isConsumed) open()
            }
        })
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode != KeyEvent.VK_DOWN && e.keyCode != KeyEvent.VK_SPACE) return
                e.consume()
                open()
            }

            // Typing starts a search
            override fun keyTyped(e: KeyEvent) {
                if (!e.keyChar.isLetterOrDigit()) return
                e.consume()
                open(e.keyChar.toString())
            }
        })
        when {
            org == null -> message = "No active org. For another object, type its name and press Enter."
            service.cached(org) != null -> message = loaded(org)
            else -> load(org)
        }
    }

    private fun loaded(org: ActiveOrg) = "${objects.size} objects in ${org.name}"

    private fun load(org: ActiveOrg) {
        message = "Loading more objects from ${org.name}..."
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { service.load(org) }
            ApplicationManager.getApplication().invokeLater({
                result.onSuccess {
                    objects = it
                    message = loaded(org)
                }.onFailure {
                    message = "Could not load objects from ${org.name}. Type a name and press Enter."
                    toolTipText = it.message
                }
                openList?.show(objects, message)
            }, ModalityState.any(), project.disposed) // any: the dialog is open
        }
    }

    private fun open(typed: String = "") {
        if (popup?.isVisible == true) return
        val content = ObjectList { name ->
            text = name
            popup?.closeOk(null)
        }
        content.preferredSize = Dimension(maxOf(width, JBUI.scale(380)), JBUI.scale(300))
        content.show(objects, message)
        content.search.text = typed
        openList = content
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(content, content.search.textEditor)
            .setRequestFocus(true)
            .setFocusable(true)
            .setResizable(true)
            .createPopup()
            .also { it.showUnderneathOf(this) }
        content.search.textEditor.caretPosition = typed.length
    }
}
