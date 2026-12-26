package com.simsforce.sftools.apex

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class ApexNavigationTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        add("classes/BaseService.cls", "public virtual class BaseService { protected void log(String m) {} }")
        add(
            "classes/QueryService.cls",
            """
            public with sharing class QueryService extends BaseService {
                public static final String DEFAULT_NAME = 'x';
                public QueryService(String a) {}
                public QueryService(List<String> a, String b) {}
                public String toSQL() { return null; }
                public QueryService add(Map<Id, String> one) { return this; }
                public QueryService add(String one, String two) { return this; }
                public class Row { public Integer size; }
            }
            """.trimIndent(),
        )
        for ((path, name) in listOf(
            "objects/Period__c/Period__c" to "object",
            "objects/Period__c/fields/Status__c" to "field",
            "objects/Other__c/Other__c" to "object",
            "objects/Other__c/fields/Status__c" to "field",
        )) add("$path.$name-meta.xml", "<x/>")
    }

    fun testClassesAndConstructors() {
        check("Query<caret>Service qs;", "QueryService.cls: public with sharing class QueryService")
        check("new Query<caret>Service('a');", "QueryService.cls: public QueryService(String a)")
        check("new Query<caret>Service(names, 'b');", "QueryService.cls: public QueryService(List<String> a")
        check("List<Query<caret>Service> all;", "QueryService.cls: public with sharing class QueryService")
        check("QueryService.R<caret>ow r;", "QueryService.cls: public class Row")
    }

    fun testMethodsAndFieldsOfOtherClasses() {
        check("QueryService qs; qs.to<caret>SQL();", "QueryService.cls: public String toSQL()")
        check("QueryService qs; qs.a<caret>dd('a', 'b');", "QueryService.cls: public QueryService add(String one")
        check("QueryService qs; qs.add(m).to<caret>SQL();", "QueryService.cls: public String toSQL()")
        check("List<QueryService> l; l[0].to<caret>SQL();", "QueryService.cls: public String toSQL()")
        check("Map<Id, QueryService> m; m.get(k).to<caret>SQL();", "QueryService.cls: public String toSQL()")
        check("QueryService qs; qs.l<caret>og('inherited');", "BaseService.cls: public virtual class BaseService")
        check("String s = QueryService.DEFAULT<caret>_NAME;", "QueryService.cls: public static final String DEFAULT_NAME")
    }

    fun testNamesInTheSameFile() {
        check("hel<caret>per(1);", "Foo.cls: void helper(Integer n)")
        check("Integer x = 1; Integer y = <caret>x;", "Foo.cls: void run() { Integer x")
        check("Integer x; } void other(String x) { use(<caret>x);", "Foo.cls: void run() { Integer x; } void other(String x")
        check("Order ord = null; use(o<caret>rd);", "Foo.cls: void run() { Order ord")
        check("return tot<caret>al;", "Foo.cls: Integer total")
        check("for (Integer i : list) { use(<caret>i); }", "Foo.cls: void run() { for (Integer i")
        check("QueryService queryService; queryServ<caret>ice.toSQL();", "Foo.cls: void run() { QueryService queryService")
        check("List<Period__c> l = [SELECT Id FROM Period__c WHERE Id = :tot<caret>al];", "Foo.cls: Integer total")
    }

    fun testCustomObjectsAndFields() {
        check("Peri<caret>od__c p;", "Period__c.object-meta.xml")
        check("Period__c p; p.Sta<caret>tus__c = 'x';", "Period__c/fields/Status__c.field-meta.xml")
        check("List<Other__c> l; l[0].Sta<caret>tus__c = 'x';", "Other__c/fields/Status__c.field-meta.xml")
        check("Object o = [SELECT Sta<caret>tus__c FROM Other__c];", "Other__c/fields/Status__c.field-meta.xml")
        check("Object o = new Period__c(Sta<caret>tus__c = 'x');", "Period__c/fields/Status__c.field-meta.xml")
        check("Schema.SObjectType.Peri<caret>od__c.getName();", "Period__c.object-meta.xml")
        assertEquals(2, targets("unknown().Sta<caret>tus__c = 'x';").size)
    }

    fun testBuiltInClassesUseSalesforceDeclarations() {
        val library = ".sfdx/tools/66/StandardApexLibrary"
        add("$library/System/Database.cls", "global class Database {\n global static Object insert(SObject r);\n}")
        add("$library/ApexPages/StandardSetController.cls", "global class StandardSetController {\n global void save();\n}")
        add("$library/System/AccessLevel.cls", "global class AccessLevel {\n global static AccessLevel USER_MODE;\n}")
        check("use(AccessLevel.USER<caret>_MODE);", "AccessLevel.cls: global static AccessLevel USER_MODE")
        check("Data<caret>base.insert(a);", "Database.cls: global class Database")
        check("Database.ins<caret>ert(a);", "Database.cls: global static Object insert")
        check("ApexPages.StandardSet<caret>Controller c;", "StandardSetController.cls: global class StandardSetController")
        check("ApexPages.StandardSetController c; c.sa<caret>ve();", "StandardSetController.cls: global void save()")
    }

    fun testCopiesInToolFoldersAreIgnored() {
        add(".sf/orgs/x/classes/QueryService.cls", "class QueryService {}")
        add(".history/classes/OldOnly.cls", "class OldOnly {}")
        check("Query<caret>Service qs;", "QueryService.cls: public with sharing class QueryService")
        assertEmpty(targets("Old<caret>Only o;"))
    }

    fun testUnknownNamesHaveNoTarget() {
        for (code in listOf("Miss<caret>ing m;", "missing.r<caret>un();", "String s = 'Query<caret>Service';", "// Query<caret>Service", "ret<caret>urn;")) {
            assertEmpty(code, targets(code))
        }
    }

    fun testIncompleteCodeDoesNotFail() {
        for (code in listOf("qs<caret>.", "new Foo<caret>(", "a<caret> < b > (", "l[<caret>", "}}} x<caret>()", "List<List<<caret>")) targets(code)
    }

    fun testIdeActionJumpsToTheDeclaration() {
        myFixture.configureByText("Foo.cls", "class Foo {\n  void run() { helper<caret>(1); }\n  void helper(Integer n) {}\n}")
        myFixture.performEditorAction("GotoDeclaration")
        assertEquals(myFixture.editor.document.text.indexOf("helper(Integer"), myFixture.caretOffset)
    }

    private fun add(path: String, text: String) = myFixture.addFileToProject(path, text)

    private fun targets(statement: String): List<PsiElement> {
        val code = "public class Foo {\nInteger total;\nvoid helper(Integer n) {}\nvoid run() { $statement }\n}"
        myFixture.configureByText("Foo.cls", code)
        val element = myFixture.file.findElementAt(myFixture.caretOffset) ?: return emptyList()
        return ApexGotoDeclarationHandler()
            .getGotoDeclarationTargets(element, myFixture.caretOffset, myFixture.editor).orEmpty().toList()
    }

    /** Expects one target, described by its file and the start of its line (or its path, for metadata). */
    private fun check(statement: String, expected: String) {
        val target = assertOneElement(targets(statement))
        if (target is PsiFile) {
            assertTrue("$statement -> ${target.virtualFile.path}", target.virtualFile.path.endsWith("/$expected"))
            return
        }
        val before = target.containingFile.text.substring(0, target.textRange.endOffset)
        val line = target.containingFile.text.substring(before.lastIndexOf('\n') + 1).lineSequence().first().trim()
        val actual = "${target.containingFile.name}: $line"
        assertTrue("$statement -> $actual", actual.startsWith(expected))
        // The target must be the declared name itself, not just something on the right line
        assertTrue("$statement -> ${target.text}", expected.contains(target.text) || target.text == "log")
    }
}
