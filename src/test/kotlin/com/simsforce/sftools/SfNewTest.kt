package com.simsforce.sftools

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.simsforce.sftools.apex.ApexColors
import com.simsforce.sftools.apex.ApexFile

class SfNewTest : BasePlatformTestCase() {

    fun testCommands() {
        assertEquals(
            "template generate apex class --name Foo --output-dir a/classes --template Batchable",
            NewComponent.APEX_CLASS.arguments("Foo", "a/classes", "Batchable").joinToString(" "),
        )
        assertEquals(
            "template generate apex trigger --name T --output-dir a/triggers --sobject Account",
            NewComponent.TRIGGER.arguments("T", "a/triggers", sObject = "Account").joinToString(" "),
        )
        assertEquals(
            "template generate lightning component --type lwc --name foo --output-dir a/lwc",
            NewComponent.LWC.arguments("foo", "a/lwc").joinToString(" "),
        )
        assertEquals(
            "template generate visualforce page --name P --output-dir a/pages --label P",
            NewComponent.PAGE.arguments("P", "a/pages").joinToString(" "),
        )
        assertEquals("foo/foo.js", NewComponent.LWC.mainFile("foo"))
        assertEquals("Foo.cls", NewComponent.APEX_CLASS.mainFile("Foo"))
    }

    fun testNames() {
        assertNull(NewComponent.APEX_CLASS.problemWith("Foo_Bar1"))
        for (bad in listOf("", "1a", "a b", "a-b", "a&b", "a_", "a__b", "a".repeat(41))) {
            assertNotNull(bad, NewComponent.APEX_CLASS.problemWith(bad))
        }
        assertNull(NewComponent.LWC.problemWith("myCard"))
        assertNotNull(NewComponent.LWC.problemWith("MyCard"))
    }

    fun testTargetFolder() {
        val project = """{"packageDirectories": [{"path": "other"}, {"path": "force-app", "default": true}]}"""
        val root = file("p/sfdx-project.json", project).parent
        val nested = file("p/force-app/main/default/classes/utils/A.cls")
        val lwc = file("p/force-app/main/default/lwc/card/card.js")
        val other = file("p/other/readme.txt")
        fun folder(type: NewComponent, selected: VirtualFile?) = type.targetFolder(root, selected)

        assertEquals("force-app/main/default/classes/utils", folder(NewComponent.APEX_CLASS, nested))
        assertEquals("force-app/main/default/classes", folder(NewComponent.APEX_CLASS, lwc))
        assertEquals("force-app/main/default/lwc", folder(NewComponent.LWC, lwc))
        assertEquals("force-app/main/default/triggers", folder(NewComponent.TRIGGER, nested))
        assertEquals("other/main/default/classes", folder(NewComponent.APEX_CLASS, other))
        assertEquals("force-app/main/default/pages", folder(NewComponent.PAGE, null))
        assertEquals("force-app/main/default/pages", folder(NewComponent.PAGE, root))
    }

    fun testAnonymousApexIsColoredLikeAClass() {
        val code = "Account a = [SELECT Name FROM Account LIMIT 1];\na.Rating = 'Hot';\nSystem.debug(a.Name);\nupdate a;"
        fun colors() = myFixture.doHighlighting().mapNotNull { info ->
            info.forcedTextAttributesKey?.let { Triple(it, info.startOffset, info.text) }
        }.toSet()

        myFixture.configureByText("Foo.cls", code)
        val inClass = colors()
        assertTrue(inClass.any { it.first == ApexColors.METHOD_CALL && it.third == "debug" })
        assertTrue(inClass.any { it.first == ApexColors.FIELD && it.third == "Rating" })
        assertTrue(inClass.any { it.first == ApexColors.QUERY_FIELD && it.third == "Name" })

        val field = ApexTextField(project, code.replace("\n", "\r\n"))
        val behind = PsiDocumentManager.getInstance(project).getPsiFile(field.document)
        assertTrue("$behind", behind is ApexFile)
        assertEquals(code, field.text)
        myFixture.configureFromExistingVirtualFile(behind!!.virtualFile)
        assertEquals(inClass, colors())
    }

    private fun file(path: String, text: String = "") = myFixture.addFileToProject(path, text).virtualFile
}
