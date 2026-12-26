package com.simsforce.sftools

import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.XmlSerializer
import com.simsforce.sftools.apex.ApexFileType

class ExecuteAnonymousTest : BasePlatformTestCase() {

    fun testHistoryIsNewestFirstWithoutRepeats() {
        val memory = AnonymousApex()
        memory.executed("a();", "qa", 1)
        memory.executed("b();", "qa", 2)
        memory.executed("a();\n", "prod", 3)
        assertEquals(listOf("a();\n" to "prod", "b();" to "qa"), memory.history.map { it.code to it.org })
        for (i in 1..60) memory.executed("run($i);", "qa")
        assertEquals(AnonymousApex.MAX_HISTORY, memory.history.size)
        assertEquals("run(60);", memory.history.first().code)
        memory.clearHistory()
        assertTrue(memory.history.isEmpty())
    }

    /** What the IDE does when it closes and opens the project. */
    fun testCodeAndHistorySurviveARestart() {
        val script = "// note\nif (a < b && c) {\n    System.debug('x \"y\"');\n}"
        val before = AnonymousApex()
        before.code = "draft();"
        before.executed(script, "qa", 5)
        val saved = XmlSerializer.serialize(before.state)

        val after = AnonymousApex()
        after.loadState(XmlSerializer.deserialize(saved, AnonymousApex.Memory::class.java))
        assertEquals("draft();", after.code)
        val entry = after.history.single()
        assertEquals(listOf(script, "qa", 5L), listOf(entry.code, entry.org, entry.time))
        assertEquals("if (a < b && c) {", entry.summary())
        after.code = "changed();"
        assertEquals("changed();", after.state.code)
    }

    fun testSaveToFile() {
        val root = myFixture.addFileToProject("p/sfdx-project.json", "{}").virtualFile.parent
        assertNull(ApexScripts.find(root, "fix data"))
        val file = ApexScripts.save(root, "fix data", "a();")
        assertTrue(file.path.endsWith("p/scripts/apex/fix data.apex"))
        assertSame(ApexFileType, file.fileType) // so it is colored too
        assertEquals(file, ApexScripts.find(root, "fix data.apex"))
        ApexScripts.save(root, "fix data.apex", "b();")
        assertEquals("b();", VfsUtil.loadText(file))
    }

    fun testFileNames() {
        for (good in listOf("a", "fix data-1", "a.apex")) assertNull(good, ApexScripts.nameProblem(good))
        for (bad in listOf("", " ", "../a", "a/b", "a:b", "a.cls")) assertNotNull(bad, ApexScripts.nameProblem(bad))
    }
}
