package com.simsforce.sftools

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class MetadataXmlTest : BasePlatformTestCase() {

    fun testSalesforceNamespaceIsNotAnError() {
        assertEquals(emptyList<String>(), errors("http://soap.sforce.com/2006/04/metadata"))
    }

    /** Shows that the check above would notice the error. */
    fun testOtherUnknownNamespacesAreStillReported() {
        assertTrue(errors("http://example.com/unknown").any { "URI is not registered" in it })
    }

    private fun errors(namespace: String): List<String> {
        myFixture.configureByText(
            "My.flow-meta.xml",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <Flow xmlns="$namespace">
                <actionCalls><name>Start</name><locationX>0</locationX></actionCalls>
            </Flow>
            """.trimIndent(),
        )
        return myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.description.orEmpty() }
    }
}
