package com.simsforce.sftools

import com.intellij.codeInspection.ex.InspectionToolRegistrar
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class LwcUnusedMemberTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        InspectionToolRegistrar.getInstance().createTools()
            .filter { it.shortName == "JSUnusedGlobalSymbols" || it.shortName == "JSUnusedLocalSymbols" }
            .also { assertFalse("The JavaScript plugin is not loaded", it.isEmpty()) }
            .forEach { myFixture.enableInspections(it.tool) }
    }

    private val script = """
        import { LightningElement } from 'lwc';
        export default class MyCard extends LightningElement {
            handleSort(event) { return event; }
            get modalClass() { return ''; }
            get isHolds() { return true; }
            get compactOnly() { return true; }
            get row() { return 1; }
            get commentedOut() { return 1; }
            neverUsed() { return 1; }
        }
    """.trimIndent()

    private val template = """
        <template>
            <!-- {commentedOut} -->
            <template lwc:if={isHolds}><p class={modalClass}>neverUsed</p></template>
            <c-table onsort={handleSort}></c-table>
            <template for:each={rows} for:item="row"><p key={row.id}>{row.name}</p></template>
        </template>
    """.trimIndent()

    fun testOnlyMembersMissingFromTheTemplatesAreUnused() {
        assertEquals(listOf("row", "commentedOut", "neverUsed"), unused("lwc/myCard"))
    }

    fun testOtherFoldersAreNotAffected() {
        val all = listOf("handleSort", "modalClass", "isHolds", "compactOnly", "row", "commentedOut", "neverUsed")
        assertEquals(all, unused("pages/myCard"))
    }

    private fun unused(folder: String): List<String> {
        myFixture.addFileToProject("$folder/myCard.html", template)
        myFixture.addFileToProject("$folder/compact.html", "<template>{compactOnly}</template>")
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject("$folder/myCard.js", script).virtualFile)
        return myFixture.doHighlighting(HighlightSeverity.INFORMATION)
            .filter { it.description.orEmpty().startsWith("Unused") }
            .map { it.text }
            .filter { it != "export default" } // the class itself, which this feature does not cover
    }
}
