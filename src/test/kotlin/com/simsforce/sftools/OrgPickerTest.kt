package com.simsforce.sftools

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.GroupHeaderSeparator
import com.intellij.ui.components.JBList
import com.intellij.ui.speedSearch.FilteringListModel
import com.intellij.ui.speedSearch.SpeedSearch
import com.intellij.util.ui.UIUtil
import com.simsforce.sftools.OrgPicker.Choice
import javax.swing.DefaultListModel
import javax.swing.JComponent

class OrgPickerTest : BasePlatformTestCase() {

    private val choices = listOf(Choice.Add) + listOf(
        SfOrg("me@acme.com.uat", "uat", OrgType.SANDBOX, isDefault = true),
        SfOrg("me@acme.com", "acme", OrgType.PRODUCTION),
        SfOrg("me@globex.com", "globex", OrgType.PRODUCTION),
        SfOrg("me@acme.com.qa", "acme-qa", OrgType.SANDBOX),
        SfOrg("me@play.com", "play", OrgType.DEVELOPER),
    ).map { Choice.Org(it) } + Choice.Refresh + Choice.Manual

    fun testEachSectionHasOneHeading() {
        assertEquals(
            listOf(null, "Current", "Production", null, "Sandbox", "Developer", "", null),
            rows("").map { it.second },
        )
    }

    fun testSearchByTypeKeepsHeadings() {
        assertEquals(listOf("uat" to "Current", "acme-qa" to "Sandbox"), rows("sandbox"))
        assertEquals(listOf("acme" to "Production", "globex" to null), rows("prod"))
    }

    fun testSearchByTypeAndNameInEitherOrder() {
        assertEquals(listOf("acme-qa" to "Sandbox"), rows("sandbox acme-qa"))
        assertEquals(listOf("acme-qa" to "Sandbox"), rows("acme-qa sandbox"))
    }

    /** The rows left after typing [search], each with the heading drawn above it. */
    private fun rows(search: String): List<Pair<String, String?>> {
        val speedSearch = SpeedSearch().apply { updatePattern(search) }
        val model = FilteringListModel(DefaultListModel<Choice>().apply { choices.forEach { addElement(it) } })
        model.setFilter { speedSearch.shouldBeShowing(it.searchText) }
        val list = JBList(model)
        val renderer = OrgPicker.renderer()
        return (0 until model.size).map { i ->
            val choice = model.getElementAt(i)
            val row = renderer.getListCellRendererComponent(list, choice, i, false, false) as JComponent
            val heading = UIUtil.findComponentsOfType(row, GroupHeaderSeparator::class.java).firstOrNull { it.isVisible }
            ((choice as? Choice.Org)?.org?.alias ?: choice.label) to heading?.let { it.caption.orEmpty() }
        }
    }
}
