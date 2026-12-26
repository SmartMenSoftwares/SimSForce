package com.simsforce.sftools

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class SfCompareTest : BasePlatformTestCase() {

    fun testMatchesFilesWithTheOrgsVersion() {
        val local = "app/force-app/main/default"
        val same = file("$local/classes/utils/Foo.cls", "a\r\nb\n")
        val card = file("$local/lwc/card/card.js", "new")
        val localOnly = file("$local/lwc/card/util.js", "x")
        file("$local/lwc/card/__tests__/card.test.js", "x")
        val org = "org/force-app/main/default"
        val orgClass = file("$org/classes/Foo.cls", "a\nb")
        file("$org/classes/Foo.cls-meta.xml", "x")
        val orgCard = file("$org/lwc/card/card.js", "old")
        val orgOnly = file("$org/lwc/card/card.css", "x")
        file("$org/lwc/other/util.js", "x") // the same name in another component
        val retrieved = orgClass.parent.parent.parent.parent

        assertEquals(listOf(FilePair(same, orgClass)), FilePair.match(listOf(same), retrieved))
        assertTrue(FilePair(same, orgClass).isSame())

        val pairs = FilePair.match(listOf(card.parent), retrieved)
        assertEquals(setOf(FilePair(card, orgCard), FilePair(localOnly, null), FilePair(null, orgOnly)), pairs.toSet())
        assertTrue(pairs.none { it.isSame() })
    }

    fun testRetrieveProblems() {
        assertNull(OrgDiff.problemIn("""{"status": 0, "result": {"success": true, "messages": [{"problem": "not found"}]}}"""))
        assertEquals("No access", OrgDiff.problemIn("""{"status": 1, "message": "No access"}"""))
        assertEquals("not json", OrgDiff.problemIn("not json"))
    }

    fun testDeleteQuestionNamesTheOrgAndFiles() {
        val file = file("a/lwc/card/card.js", "")
        val text = DeleteAction.question(listOf(file, file.parent), ActiveOrg("qa", "qa@x.com", true), OrgType.PRODUCTION)
        for (part in listOf("qa (qa@x.com)", "card.js\n", "card (folder, 1 files)", "PRODUCTION")) assertTrue(text, part in text)
        assertFalse("PRODUCTION" in DeleteAction.question(listOf(file), ActiveOrg(null, "qa@x.com", true), null))
    }

    private fun file(path: String, text: String) = myFixture.addFileToProject(path, text).virtualFile
}
