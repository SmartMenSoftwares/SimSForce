package com.simsforce.sftools

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class LwcNavigationTest : BasePlatformTestCase() {

    private val script = """
        import { LightningElement, api, wire } from 'lwc';
        const accountName = 'not this one';
        class Helper { recordId; }
        export default class MyCard extends NavigationMixin(LightningElement) {
            @api recordId
            @api
            title = `a ${'$'}{ { x: '}' }.x } b`;
            pattern = /[/{'"]/g;
            rows = [{ accountName: 1 }]
            get = 1;
            @wire(getAccount, { recordId: '${'$'}recordId' }) wiredAccount;
            // accountName;
            set accountName(value) { this._name = value; }
            get accountName() { return this._name; }
            arrow = () => {
                const rowStyle = 1;
            }
            async handleClick(event) { if (event) { this.late = 2; } }
            get rowStyle() { return ''; }
        }
    """.trimIndent()

    fun testComponentMembers() {
        assertEquals("recordId\n", target("<p>{recor|dId}</p>", 9))
        assertEquals("title = `", target("<c-a label={ti|tle}></c-a>", 9))
        assertEquals("rows = [{", target("<template for:each={ro|ws} for:item=\"rows\"></template>", 9))
        assertEquals("wiredAccount;", target("<template lwc:if={wired|Account.data}></template>", 13))
        assertEquals("arrow = ()", target("<p>Hi {title}, {arr|ow}</p>", 10))
        assertEquals("late = 2", target("<p>{la|te}</p>", 8))
    }

    fun testGetterIsPreferredOverSetter() {
        assertEquals("accountName() {", target("<p>{account|Name}</p>", 15))
    }

    fun testCaretAtEitherEndOfTheName() {
        assertEquals("title", target("<p>{|title}</p>", 5))
        assertEquals("title", target("<p>{title|}</p>", 5))
    }

    fun testEventHandlersAndStyles() {
        assertEquals("handleClick(", target("<p onclick={handle|Click}></p>", 12))
        assertEquals("rowStyle() {", target("<p style={row|Style}></p>", 12))
    }

    fun testLoopVariables() {
        assertEquals("row\" for:index", target("""<template for:each={rows} for:item="row" for:index="i"><p key={r|ow.id}></p></template>""", 14))
        assertEquals("i\"><p>", target("""<template for:each={rows} for:item="row" for:index="i"><p>{|i}</p></template>""", 6))
        assertEquals("iterator:it=", target("""<template iterator:it={rows}><p>{i|t.value.id}</p></template>""", 12))
    }

    fun testNothingToOpen() {
        assertNull(target("<p>{title.len|gth}</p>", 1)) // property of data
        assertNull(target("<p>{unkn|own}</p>", 1))
        assertNull(target("<p>ti|tle</p>", 1)) // plain text
        assertNull(target("<p>{ti|tle}</p>", 1, folder = "pages/myCard"))
    }

    fun testSecondTemplateUsesTheComponentClass() {
        assertEquals("title", target("<p>{ti|tle}</p>", 5, template = "compact"))
    }

    fun testTypeScript() {
        val offset = LwcScript("export default class A { private count: number = 0\n total?: Map<string, number>; b(): void {} }").run {
            listOf(find("count"), find("total"), find("b"), find("number"))
        }
        assertEquals(listOf(33, 52, 81, null), offset)
    }

    /** The first [length] characters at the place opened from the | in [html]. */
    private fun target(html: String, length: Int, folder: String = "lwc/myCard", template: String = "myCard"): String? {
        val file = { path: String, text: String ->
            myFixture.tempDirFixture.getFile(path)?.also { existing ->
                com.intellij.openapi.application.WriteAction.run<Throwable> { com.intellij.openapi.vfs.VfsUtil.saveText(existing, text) }
                com.intellij.psi.PsiDocumentManager.getInstance(project).commitAllDocuments()
            } ?: myFixture.addFileToProject(path, text).virtualFile
        }
        file("$folder/myCard.js", script)
        val source = "<template>$html</template>"
        myFixture.configureFromExistingVirtualFile(file("$folder/$template.html", source.replace("|", "")))
        val target = GotoDeclarationAction.findTargetElement(project, myFixture.editor, source.indexOf('|')) ?: return null
        return target.containingFile.text.substring(target.textOffset).take(length)
    }
}
