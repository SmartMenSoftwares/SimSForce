package com.simsforce.sftools

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class LwcImportTest : BasePlatformTestCase() {

    fun testOpensTheModuleNextToTheComponent() {
        myFixture.addFileToProject("app/lwc/revenueUtility/revenueUtility.js", "export const TRUE = true;")
        myFixture.addFileToProject("other/lwc/revenueUtility/revenueUtility.js", "export const TRUE = true;")
        val expected = "app/lwc/revenueUtility/revenueUtility.js"
        assertOpens(expected, "app/lwc/card/card.js", "import {\n    TRUE\n} from \"c/revenue|Utility\";")
        assertOpens(expected, "app/lwc/card/__tests__/card.test.js", "import { TRUE } from '|c/revenueUtility';")
    }

    fun testOpensTheModuleInAnotherPackage() {
        myFixture.addFileToProject("base/lwc/shared/shared.ts", "export const A = 1;")
        myFixture.addFileToProject("base/classes/shared/shared.js", "")
        assertOpens("base/lwc/shared/shared.ts", "app/lwc/card/card.js", "import { A } from 'c/sha|red';")
    }

    fun testOtherImportsAreNotAffected() {
        myFixture.addFileToProject("app/lwc/shared/shared.js", "export const A = 1;")
        assertOpens(null, "app/lwc/card/card.js", "import { A } from 'c/miss|ing';")
        assertOpens(null, "app/lwc/card2/card2.js", "import { A } from 'lightning/sha|red';")
        assertOpens(null, "pages/card.js", "import { A } from 'c/sha|red';")
    }

    fun testApexMethods() {
        myFixture.addFileToProject(
            "classes/Utility.cls",
            "public class Utility {\n  // searchRecords\n  @AuraEnabled public static String searchRecords(String s) { return s; }\n}",
        )
        val method = "searchRecords(String s)"
        assertOpens("classes/Utility.cls", "app/lwc/a/a.js", "import x from \"@salesforce/apex/Utility.search|Records\";", method)
        assertOpens("classes/Utility.cls", "app/lwc/b/b.js", "import x from '@salesforce/apex/ns.Uti|lity.searchRecords';", method)
        assertOpens("classes/Utility.cls", "app/lwc/c/c.js", "import x from '@salesforce/apexContinuation/Utility.search|Records';", method)
        assertOpens(null, "app/lwc/d/d.js", "import x from '@salesforce/apex/Utility.miss|ing';")
    }

    fun testSchema() {
        for (path in listOf(
            "Hold__c/Hold__c.object", "Hold__c/fields/Contract__c.field", "Other__c/fields/Contract__c.field",
        )) myFixture.addFileToProject("objects/$path-meta.xml", "<x/>")
        val field = "objects/Hold__c/fields/Contract__c.field-meta.xml"
        val holdObject = "objects/Hold__c/Hold__c.object-meta.xml"
        assertOpens(field, "app/lwc/a/a.js", "import F from '@salesforce/schema/Hold__c.Contr|act__c';")
        assertOpens(holdObject, "app/lwc/b/b.js", "import F from '@salesforce/schema/Hol|d__c';")
        assertOpens(holdObject, "app/lwc/d/d.js", "import F from '@salesforce/schema/Hold__c.Na|me';")
        assertOpens(null, "app/lwc/e/e.js", "import F from '@salesforce/schema/Account.Na|me';")
    }

    fun testImportedNames() {
        myFixture.addFileToProject("app/lwc/util/util.js", """
            import { deep } from './more';
            // export const showToast
            const HIDDEN = 1, LOCAL = { showToast: 1 };
            const helper = () => { const showToast = 2; }
            export const TRUE = true, FALSE = false;
            export function showToast(title) { return title; }
            export async function load() {}
            export const { A, b: C } = LOCAL
            export { LOCAL as RENAMED, deep };
            export * from './more';
            export { shared as passedOn } from 'c/base';
        """.trimIndent())
        myFixture.addFileToProject("app/lwc/util/more.js", "export const deep = 1;\nexport class Extra {}")
        myFixture.addFileToProject("app/lwc/base/base.js", "export let shared = 1;")
        val util = "app/lwc/util/util.js"
        val more = "app/lwc/util/more.js"
        var count = 0
        fun check(expected: String?, names: String, at: String = "", code: String = "") =
            assertOpens(expected, "app/lwc/n${++count}/n$count.js", "import {\n $names\n} from \"c/util\";\n$code", at)

        check(util, "TRUE, show|Toast", "showToast(title)")
        check(util, "FA|LSE", "FALSE = false")
        check(util, "lo|ad", "load()")
        check(util, "|C", "C } = LOCAL")
        check(util, "RENA|MED", "LOCAL = {")
        check(more, "de|ep", "deep = 1")
        check(more, "Ext|ra", "Extra {}")
        check("app/lwc/base/base.js", "passed|On", "shared = 1")
        check(util, "showToast as to|ast", "showToast(title)")
        check(null, "HID|DEN")

        check(util, "showToast", "showToast(title)", "function f() { show|Toast('a'); }")
        check(util, "showToast as toast", "showToast(title)", "function f() { to|ast('a'); }")
        check(util, "TRUE", "TRUE = true", "export default class A { x = 1; f() { this.x = TR|UE; } }")
    }

    fun testOtherNamesAreLeftToTheIde() {
        myFixture.addFileToProject("app/lwc/util/util.js", "export function showToast() {}")
        val import = "import { showToast } from 'c/util';\n"
        for ((i, code) in listOf(
            "function f(showToast) { show|Toast(); }",
            "function f() { const showToast = 1; return show|Toast; }",
            "function f(a) { a.show|Toast(); }",
            "export default class A { show|Toast() {} }",
        ).withIndex()) {
            val source = import + code
            val path = "app/lwc/o$i/o$i.js"
            myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject(path, source.replace("|", "")).virtualFile)
            val offset = source.indexOf('|')
            val target = LwcImportGotoDeclarationHandler()
                .getGotoDeclarationTargets(myFixture.file.findElementAt(offset), offset, myFixture.editor)
            assertNull(code, target)
        }
    }

    private fun assertOpens(expected: String?, path: String, source: String, at: String = "") {
        val file = myFixture.addFileToProject(path, source.replace("|", "")).virtualFile
        myFixture.configureFromExistingVirtualFile(file)
        val target = GotoDeclarationAction.findTargetElement(project, myFixture.editor, source.indexOf('|'))
        val opened = target?.containingFile?.virtualFile?.path
        if (expected == null) return assertNull(opened, target)
        assertTrue("$opened", opened.orEmpty().endsWith("/$expected"))
        assertTrue(target!!.containingFile.text.substring(target.textOffset).startsWith(at))
    }
}
