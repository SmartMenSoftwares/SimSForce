package com.simsforce.sftools

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class MenuTest : BasePlatformTestCase() {

    fun testItemsAreDirectlyInTheRightClickMenus() {
        val manager = ActionManager.getInstance()
        val group = manager.getAction("SfTools.Menu") as DefaultActionGroup
        assertFalse(group.isPopup)
        val items = group.getChildren(manager).filter { it !is Separator }.map { it.templatePresentation.text }
        assertEquals(listOf("SF: New", "SF: Execute", "SF: Deploy", "SF: Retrieve", "SF: Diff", "SF: Run Test", "SF: Delete"), items)
        val new = manager.getAction("SfTools.New") as DefaultActionGroup
        assertTrue(new.isPopup)
        assertEquals(NewComponent.entries.map { "${it.title}..." } + "SOQL Query..." + "Execute Anonymous..." + "Salesforce Project...",
            new.getChildren(manager).filter { it !is Separator }.map { it.templatePresentation.text })
        for (menu in listOf("ProjectViewPopupMenu", "EditorPopupMenu")) {
            assertTrue(menu, group in (manager.getAction(menu) as DefaultActionGroup).getChildren(manager))
        }
    }

    fun testIconsFollowTheActiveOrgInTheStatusBar() {
        val factories = StatusBarWidgetFactory.EP_NAME.extensionList
        val activeOrg = factories.indexOfFirst { it.id == ActiveOrgWidget.ID }
        assertTrue(activeOrg >= 0)
        assertEquals(listOf(OpenOrgWidget.ID, NewWidget.ID), factories.subList(activeOrg + 1, activeOrg + 3).map { it.id })
        assertEquals(16, OpenOrgWidget(project).getIcon().iconWidth)
        assertNotNull(ActionManager.getInstance().getAction("SfTools.Open")) // still available for a shortcut
    }

    fun testOpenPassesOnlySupportedFiles() {
        fun args(path: String) =
            OpenAction.sourceFileArgs(project, arrayOf(myFixture.addFileToProject(path, "").virtualFile))
        assertEquals(emptyList<String>(), args("classes/Foo.cls"))
        assertEquals("--source-file", args("flows/My.flow-meta.xml").first())
        assertTrue(args("pages/My.page").last().endsWith("pages/My.page"))
        assertEquals(emptyList<String>(), OpenAction.sourceFileArgs(project, emptyArray()))
    }

    fun testRunTestIsShownOnlyForTestClasses() {
        assertTrue(runTestShownFor("classes/A.cls", "@isTest\nprivate class A {}"))
        assertTrue(runTestShownFor("classes/B.cls", "@IsTest(SeeAllData=true) private class B {}"))
        assertFalse(runTestShownFor("classes/C.cls", "public class C {}"))
        assertFalse(runTestShownFor("classes/D.cls", "// @isTest\npublic class D { String s = '@isTest'; }"))
        assertFalse(runTestShownFor("classes/E.cls-meta.xml", "<a>@isTest</a>"))
        assertFalse(runTestShownFor("lwc/f/f.js", "// @isTest"))
    }

    private fun runTestShownFor(path: String, text: String): Boolean {
        val file = myFixture.addFileToProject(path, text).virtualFile
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, arrayOf(file))
            .build()
        val action = RunTestAction()
        val event = TestActionEvent.createTestEvent(action, context)
        action.update(event)
        return event.presentation.isEnabledAndVisible
    }
}
