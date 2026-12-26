package com.simsforce.sftools.apex

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.ColorUtil
import java.awt.Color

class ApexHighlightingTest : BasePlatformTestCase() {

    private val source = """
        // a comment
        public class Foo {
            String name = 'hello';
            void run() { insert rows; go(); }
        }
    """.trimIndent()

    fun testClsAndTriggerFilesAreApex() {
        assertSame(ApexFileType, myFixture.configureByText("Foo.cls", source).fileType)
        assertSame(ApexFileType, myFixture.configureByText("Foo.trigger", source).fileType)
    }

    fun testEditorAssignsApexColorKeys() {
        myFixture.configureByText("Foo.cls", source)
        assertKeyAt("// a comment", ApexColors.LINE_COMMENT)
        assertKeyAt("public", ApexColors.KEYWORD)
        assertKeyAt("class", ApexColors.KEYWORD)
        assertKeyAt("Foo", ApexColors.CLASS_NAME)
        assertKeyAt("String", ApexColors.TYPE)
        assertKeyAt("'hello'", ApexColors.STRING)
        assertKeyAt("insert", ApexColors.DML)
    }

    fun testColorsApplyInBaseThemesAndThemesBuiltOnThem() {
        val manager = EditorColorsManager.getInstance()
        val bases = listOf("Default", "Darcula").map { manager.getScheme(it)!! }
        // Themes such as Islands Dark inherit from these and restyle the generic keys
        val children = bases.map { base ->
            EditorColorsSchemeImpl(base).apply {
                name = "Child of ${base.name}"
                val plain = TextAttributes().apply { foregroundColor = Color.GRAY }
                setAttributes(DefaultLanguageHighlighterColors.CLASS_NAME, plain)
                setAttributes(DefaultLanguageHighlighterColors.FUNCTION_CALL, plain)
                setAttributes(DefaultLanguageHighlighterColors.IDENTIFIER, plain)
            }
        }
        for (scheme in bases + children) {
            val dark = ColorUtil.isDark(scheme.defaultBackground)
            fun check(key: TextAttributesKey, darkColor: Int, lightColor: Int) = assertEquals(
                "${key.externalName} in ${scheme.name}",
                Color(if (dark) darkColor else lightColor),
                scheme.getAttributes(key).foregroundColor,
            )
            check(ApexColors.KEYWORD, 0x569CD6, 0x0000FF)
            check(ApexColors.TYPE, 0x569CD6, 0x0000FF)
            check(ApexColors.CONTROL, 0xC586C0, 0xAF00DB)
            check(ApexColors.CLASS_NAME, 0x4EC9B0, 0x267F99)
            check(ApexColors.CUSTOM_OBJECT, 0x4EC9B0, 0x267F99)
            check(ApexColors.COLLECTION, 0xD7BA7D, 0xAF6E00)
            check(ApexColors.FIELD, 0x4FC1FF, 0x0070C1)
            check(ApexColors.QUERY_FIELD, 0x569CD6, 0x0000FF)
            check(ApexColors.SOQL, 0xD4D4D4, 0x000000)
            check(ApexColors.METHOD_CALL, 0xDCDCAA, 0x795E26)
            check(ApexColors.IDENTIFIER, 0x9CDCFE, 0x001080)
        }
    }

    fun testMethodNamesAreToldApartFromConstructorsAndStatements() {
        val code = "void makeData() { Database.insert(x); insert y; new Foo(z); new ApexPages.Bar(z); if (a) {} }"
        assertEquals(listOf("makeData", "insert"), wordsColored(ApexColors.METHOD_CALL, code))
    }

    fun testFieldsInCodeAndInQueriesHaveDifferentColors() {
        val code = """
            void run(Period__c p) {
                p.Status__c = p.Name;
                List<Period__c> l = [SELECT Id, Start__c, Owner__r.Name FROM Period__c WHERE End__c = :p.Due__c LIMIT 1];
                l[0].Legal__c = new Period__c(Name = 'a', Year__c = 1).Id;
                ApexPages.StandardSetController sc = new ApexPages.StandardSetController(l);
                Map<Id, Schema.SObjectField> m; if (a == b) {}
                Order ord = null;
            }
        """.trimIndent()
        assertEquals(listOf("Status__c", "Name", "Due__c", "Legal__c", "Name", "Year__c", "Id"), wordsColored(ApexColors.FIELD, code))
        assertEquals(listOf("Id", "Start__c", "Owner__r", "Name", "End__c"), wordsColored(ApexColors.QUERY_FIELD, code))
        assertEquals(listOf("Order"), wordsColored(ApexColors.CLASS_NAME, code))
    }

    fun testQueryWordsThatAlsoExistInCode() {
        val code = """
            void run() {
                for (A__c a : [SELECT Id FROM A__c WHERE Key__c = :strKey WITH USER_MODE LIMIT 1 FOR UPDATE]) { update a; }
                Database.query(q, AccessLevel.USER_MODE);
            }
        """.trimIndent()
        assertEquals(listOf("WITH", "FOR", "UPDATE"), wordsColored(ApexColors.SOQL, code))
        assertEquals(listOf("USER_MODE"), wordsColored(ApexColors.KEYWORD, code))
        // The bound variable is code, and so are `for` and `update` outside the query
        assertFalse("strKey" in wordsColored(ApexColors.QUERY_FIELD, code))
    }

    private fun wordsColored(key: TextAttributesKey, code: String): List<String> {
        myFixture.configureByText("Foo.cls", code)
        return myFixture.doHighlighting()
            .filter { it.forcedTextAttributesKey == key }
            .sortedBy { it.startOffset }
            .map { code.substring(it.startOffset, it.endOffset) }
    }

    fun testFileIconLoads() {
        assertEquals(16, ApexFileType.icon.iconWidth)
    }

    fun testMethodCallIsAnnotated() {
        myFixture.configureByText("Foo.cls", source)
        val offset = source.indexOf("go()")
        assertTrue(myFixture.doHighlighting().any {
            it.startOffset == offset && it.forcedTextAttributesKey == ApexColors.METHOD_CALL
        })
    }

    private fun assertKeyAt(text: String, expected: TextAttributesKey) {
        val iterator = (myFixture.editor as EditorEx).highlighter.createIterator(source.indexOf(text))
        assertTrue(
            "'$text' should be $expected but was ${iterator.textAttributesKeys.toList()}",
            iterator.textAttributesKeys.contains(expected),
        )
    }
}
