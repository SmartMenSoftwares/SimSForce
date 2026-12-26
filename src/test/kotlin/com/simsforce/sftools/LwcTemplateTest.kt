package com.simsforce.sftools

import com.intellij.codeInspection.ex.InspectionToolRegistrar
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class LwcTemplateTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        val checks = setOf(
            "HtmlUnknownTag", "HtmlUnknownAttribute", "HtmlUnknownBooleanAttribute", "HtmlUnknownTarget",
            "XmlUnboundNsPrefix", "JSUnresolvedReference", "JSUnusedExpression",
        )
        InspectionToolRegistrar.getInstance().createTools()
            .filter { it.shortName in checks }
            .forEach { myFixture.enableInspections(it.tool) }
    }

    private val validTemplate = """
        <template>
            <template lwc:if={isReady}><c-my-card record-id={recordId} lwc:ref="card"></c-my-card></template>
            <template lwc:elseif={isLoading}><lightning-spinner></lightning-spinner></template>
            <template lwc:else><p>None</p></template>
            <template if:true={rows}>
                <template for:each={rows} for:item="row" for:index="i">
                    <div key={row.id} style={row.style} onclick={handleClick}>{row.name}</div>
                </template>
            </template>
            <template if:false={rows}><img src={logo} alt="Logo"><a href={url}>Open</a></template>
            <template iterator:it={rows}><p key={it.value.id}>{it.value.name}</p></template>
            <div lwc:dom="manual" lwc:spread={props}></div>
        </template>
    """.trimIndent()

    fun testValidTemplateHasNoProblems() {
        assertEquals(emptyList<String>(), problems("lwc/myCard/myCard.html", validTemplate))
    }

    fun testMistakesAreStillReported() {
        val found = problems("lwc/a/a.html", "<template><template lwc:iff={x}></template><notatag></notatag></template>")
        assertTrue(found.toString(), found.any { "lwc:iff" in it })
        assertTrue(found.toString(), found.any { "notatag" in it })
    }

    fun testOtherHtmlFilesAreNotAffected() {
        assertTrue(problems("pages/myCard.html", validTemplate).isNotEmpty())
    }

    private fun problems(path: String, text: String): List<String> {
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject(path, text).virtualFile)
        return myFixture.doHighlighting(HighlightSeverity.WEAK_WARNING).map { it.description.orEmpty() }
    }
}
