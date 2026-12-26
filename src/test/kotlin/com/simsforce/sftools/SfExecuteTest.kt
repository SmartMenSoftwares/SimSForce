package com.simsforce.sftools

import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.simsforce.sftools.apex.ApexColors
import com.simsforce.sftools.apex.Soql
import com.simsforce.sftools.apex.SoqlFileType

class SfExecuteTest : BasePlatformTestCase() {

    fun testShownOnlyForOneScriptOrQuery() {
        fun file(name: String) = myFixture.addFileToProject(name, "").virtualFile
        val apex = file("scripts/apex/hello.apex")
        val soql = file("scripts/soql/account.soql")
        assertTrue(shownFor(apex))
        assertTrue(shownFor(soql))
        assertFalse(shownFor(apex, soql))
        assertFalse(shownFor(file("classes/A.cls")))
        assertFalse(shownFor(soql.parent))
    }

    fun testRunsTheSelectionOrElseTheWholeUnsavedFile() {
        val file = myFixture.configureByText("a.soql", "SELECT Id FROM Account").virtualFile
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.insertString(22, " LIMIT 1") }
        assertEquals("SELECT Id FROM Account LIMIT 1", SfExecute.textToRun(file, myFixture.editor))
        myFixture.editor.selectionModel.setSelection(0, 22)
        assertEquals("SELECT Id FROM Account", SfExecute.textToRun(file, myFixture.editor))
        // A selection in another file does not count
        val other = myFixture.addFileToProject("b.soql", "SELECT Id FROM Case").virtualFile
        assertEquals("SELECT Id FROM Case", SfExecute.textToRun(other, myFixture.editor))
    }

    fun testCommentsAreRemovedBecauseTheOrgRejectsThem() {
        val text = "// Use .soql files\n//  to store queries\n\nSELECT Id /* key */, Name\nFROM Account WHERE Site = 'http://a.b/*c' ;\n"
        assertEquals("SELECT Id  , Name\nFROM Account WHERE Site = 'http://a.b/*c'", Soql.withoutComments(text).replace(",  ", ", "))
    }

    fun testOneQueryAtATime() {
        assertNull(SfExecute.queryProblem("SELECT Id, (SELECT Id FROM Contacts) FROM Account WHERE Id IN (SELECT AccountId FROM Case)"))
        assertNotNull(SfExecute.queryProblem("SELECT Id FROM Account\n\nSELECT Id FROM Case"))
        assertNotNull(SfExecute.queryProblem(Soql.withoutComments("// only a comment")))
    }

    fun testQueryFileHasQueryColors() {
        val code = "// note\nSELECT Id, Owner.Name, Rate__c, COUNT(Id) FROM Invoice__c WHERE Name LIKE 'a%' AND CreatedDate = TODAY LIMIT 5"
        assertSame(SoqlFileType, myFixture.configureByText("a.soql", code).fileType)
        assertEquals(listOf("Id", "Owner", "Name", "Rate__c", "Id", "Name", "CreatedDate"), annotated(ApexColors.QUERY_FIELD, code))
        assertEquals(listOf("Invoice__c"), annotated(ApexColors.CUSTOM_OBJECT, code))
        // From the lexer. These would be ordinary names in Apex code.
        for ((word, key) in listOf("// note" to ApexColors.LINE_COMMENT, "SELECT" to ApexColors.SOQL, "'a%'" to ApexColors.STRING)) {
            val at = (myFixture.editor as EditorEx).highlighter.createIterator(code.indexOf(word))
            assertTrue(word, key in at.textAttributesKeys)
        }
        assertEquals(emptyList<String>(), annotated(ApexColors.IDENTIFIER, code))
    }

    fun testNewQueryFile() {
        val root = myFixture.addFileToProject("p/sfdx-project.json", "{}").virtualFile.parent
        assertNull(SoqlScripts.newFileProblem(root, "big accounts"))
        val file = SoqlScripts.save(root, "big accounts", NewQueryAction.TEMPLATE)
        assertTrue(file.path.endsWith("p/scripts/soql/big accounts.soql"))
        assertSame(SoqlFileType, file.fileType)
        assertTrue(shownFor(file))
        assertNull(SfExecute.queryProblem(Soql.withoutComments(NewQueryAction.TEMPLATE)))
        // Never replaces a query
        assertTrue("already exists" in SoqlScripts.newFileProblem(root, "big accounts.soql")!!)
        for (bad in listOf("", "../a", "a/b", "a.apex")) assertNotNull(bad, SoqlScripts.newFileProblem(root, bad))
    }

    fun testCommentShortcutAndGoToField() {
        myFixture.configureByText("a.soql", "SELECT Id<caret> FROM Account")
        myFixture.performEditorAction("CommentByLineComment")
        assertTrue(myFixture.editor.document.text, myFixture.editor.document.text.startsWith("//"))

        for (name in listOf("Period__c", "Other__c")) {
            myFixture.addFileToProject("objects/$name/fields/Status__c.field-meta.xml", "<x/>")
        }
        myFixture.configureByText("b.soql", "SELECT Sta<caret>tus__c FROM Period__c")
        val target = com.simsforce.sftools.apex.ApexResolver.resolve(myFixture.file, myFixture.caretOffset - 3).single()
        assertTrue(target.containingFile.virtualFile.path.contains("/Period__c/"))
    }

    private fun annotated(key: TextAttributesKey, code: String) = myFixture.doHighlighting()
        .filter { it.forcedTextAttributesKey == key }.sortedBy { it.startOffset }.map { code.substring(it.startOffset, it.endOffset) }

    private fun shownFor(vararg files: VirtualFile): Boolean {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, arrayOf(*files))
            .build()
        val action = ExecuteFileAction()
        val event = TestActionEvent.createTestEvent(action, context)
        action.update(event)
        return event.presentation.isEnabledAndVisible
    }
}
