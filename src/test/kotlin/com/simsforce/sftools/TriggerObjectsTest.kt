package com.simsforce.sftools

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class TriggerObjectsTest : BasePlatformTestCase() {

    private val objects = listOf(
        TriggerObject("AccountChangeEvent", "Account Change Event"), TriggerObject("Order", "Order"),
        TriggerObject("Bill_Account__c", "Billing Record"), TriggerObject("Account", "Account"),
    )

    fun testParse() {
        val json = """Warning: update {"status": 0}""".substringBefore("{") +
            """{"status": 0, "result": {"records": [{"QualifiedApiName": "Foo__c", "Label": "Foo"}, {"QualifiedApiName": "Bar", "Label": null}]}}"""
        assertEquals(listOf(TriggerObject("Foo__c", "Foo"), TriggerObject("Bar")), TriggerObjects.parse(json))
        val error = runCatching { TriggerObjects.parse("""{"status": 1, "message": "Expired token"}""") }.exceptionOrNull()
        assertEquals("Expired token", error?.message)
    }

    fun testSearch() {
        fun found(query: String) = TriggerObjects.search(objects, query).map { it.name }
        assertEquals(listOf("Account", "AccountChangeEvent", "Bill_Account__c"), found("acc"))
        assertEquals(listOf("Bill_Account__c"), found("record billing")) // by label, in any order
        assertEquals(listOf("Account", "Bill_Account__c", "Order", "AccountChangeEvent"), found(""))
        assertEquals(emptyList<String>(), found("zzz"))
    }

    fun testListKeepsSearchAndSelectionWhenTheOrgsObjectsArrive() {
        var chosen = ""
        val panel = ObjectList { chosen = it }
        panel.show(listOf(TriggerObject("Order"), TriggerObject("OrderItem")), "Loading")
        panel.search.text = "ord"
        assertEquals("Order", panel.list.selectedValue.name)
        panel.list.selectedIndex = 1

        panel.show(listOf(TriggerObject("Order"), TriggerObject("OrderHistory__c"), TriggerObject("OrderItem"), TriggerObject("Lead")), "Loaded")
        assertEquals(3, panel.list.itemsCount)
        panel.choose()
        assertEquals("OrderItem", chosen)

        panel.search.text = "My_Object__c" // not in the list
        panel.choose()
        assertEquals("My_Object__c", chosen)
    }

    fun testKnownObjectsIncludeTheProjectsOwn() {
        myFixture.addFileToProject("objects/Hold__c/Hold__c.object-meta.xml", "<x/>")
        myFixture.addFileToProject("objects/Setting__mdt/Setting__mdt.object-meta.xml", "<x/>")
        val names = project.getService(TriggerObjects::class.java).known().map { it.name }
        assertTrue("Account" in names && "Hold__c" in names)
        assertFalse("Setting__mdt" in names)
    }
}
