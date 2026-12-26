package com.simsforce.sftools

import com.intellij.codeInspection.ex.InspectionToolRegistrar
import com.intellij.ide.highlighter.HtmlFileType
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class SalesforceMarkupTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        InspectionToolRegistrar.getInstance().createTools()
            .filter { it.shortName.startsWith("Html") || it.shortName.startsWith("Xml") || it.shortName == "JSUnresolvedReference" }
            .forEach { myFixture.enableInspections(it.tool) }
    }

    private val component = """
        <aura:component implements="force:appHostable" controller="Foo">
            <aura:attribute name="rows" type="List" default="[]"/>
            <aura:handler name="init" value="{!this}" action="{!c.doInit}"/>
            <aura:if isTrue="{!v.rows.length > 0 &amp;&amp; !v.busy}">
                <div aura:id="box" class="{!v.open ? 'slds-show' : 'slds-hide'}" onclick="{!c.toggle}">{!v.title}</div>
                <a href="{!v.url}">Open</a>
            </aura:if>
            <c:myCard record="{#v.record}" onsave="{!c.save}"/>
        </aura:component>
    """.trimIndent()

    private val page = """
        <apex:page controller="Foo" showHeader="false">
            <apex:includeScript value="{!URLFOR(${'$'}Resource.JSForce)}" />
            <style>.a { color: red; }</style>
            <apex:form><apex:commandButton action="{!save}" value="Save" rendered="{!count > 1}"/></apex:form>
            <script>
                var id = '{!JSENCODE(record.Id)}';
                var total = {!total};
                show(id, total);
            </script>
        </apex:page>
    """.trimIndent()

    fun testAllExtensionsOpenAsHtml() {
        for (extension in SalesforceMarkup.EXTENSIONS) {
            assertSame(extension, HtmlFileType.INSTANCE, myFixture.configureByText("a.$extension", "<p/>").fileType)
        }
    }

    fun testValidFilesHaveNoProblems() {
        assertEquals(emptyList<String>(), problems("Foo.cmp", component))
        assertEquals(emptyList<String>(), problems("Foo.page", page))
        assertEquals(emptyList<String>(), problems("Foo.email",
            "<messaging:emailTemplate subject=\"Hi {!recipient.Name}\"><messaging:htmlEmailBody><p>Hi</p><a href=\"{2}\">Open</a></messaging:htmlEmailBody></messaging:emailTemplate>"))
    }

    fun testMistakesAreStillReported() {
        // Inside a div, because the IDE does not check what is directly inside a tag it does not know
        fun check(name: String, content: String, mistake: String) {
            val found = problems(name, "<aura:component><div>$content</div></aura:component>")
            assertTrue("$mistake in $found", found.any { mistake in it })
        }
        check("Foo.cmp", "<notatag></notatag>", "notatag")
        check("Foo.page", "<p wrongattr=\"a\"></p>", "wrongattr")
        check("Foo.page", "<a href=\"missing.html\">x</a>", "missing.html")
    }

    fun testOtherHtmlFilesAreNotAffected() {
        assertTrue(problems("foo.html", component).isNotEmpty())
        assertFalse(colored("<p>{!v.name}</p>", "foo.html").any { it.first == "name" })
    }

    fun testExpressionColors() {
        val found = colored("<p title=\"{!IF(v.count > 5, 'many', \$Label.c.few)}\">{!v.name}</p><!-- {!v.old} -->", "a.cmp")
        for (expected in listOf(
            "{!" to DefaultLanguageHighlighterColors.KEYWORD, "IF" to DefaultLanguageHighlighterColors.FUNCTION_CALL,
            "count" to DefaultLanguageHighlighterColors.INSTANCE_FIELD, "5" to DefaultLanguageHighlighterColors.NUMBER,
            "'many'" to DefaultLanguageHighlighterColors.STRING, "\$Label" to DefaultLanguageHighlighterColors.INSTANCE_FIELD,
            "name" to DefaultLanguageHighlighterColors.INSTANCE_FIELD,
        )) assertTrue("$expected in $found", expected in found)
        assertFalse(found.any { it.first == "old" })
    }

    private fun colored(text: String, name: String) = myFixture.configureByText(name, text).let {
        myFixture.doHighlighting().mapNotNull { info -> info.forcedTextAttributesKey?.let { info.text to it } }
    }

    private fun problems(name: String, text: String): List<String> {
        myFixture.configureByText(name, text)
        return myFixture.doHighlighting(HighlightSeverity.WEAK_WARNING).map { "${it.text}: ${it.description}" }
    }
}
