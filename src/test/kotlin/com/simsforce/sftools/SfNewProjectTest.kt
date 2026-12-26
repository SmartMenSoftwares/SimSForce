package com.simsforce.sftools

import junit.framework.TestCase
import java.nio.file.Files
import java.nio.file.Path

class SfNewProjectTest : TestCase() {
    private lateinit var root: Path

    override fun setUp() {
        root = Files.createTempDirectory("new project test") // with spaces, like a OneDrive folder
    }

    override fun tearDown() {
        root.toFile().deleteRecursively()
    }

    fun testCommand() {
        assertEquals(
            "template generate project --name my-app --template standard --manifest",
            NewSfProject.arguments("my-app", "standard", true).joinToString(" "),
        )
        assertFalse("--manifest" in NewSfProject.arguments("a", "empty", false))
    }

    fun testNames() {
        for (good in listOf("app", "my-app_2")) assertNull(good, NewSfProject.nameProblem(good))
        for (bad in listOf("", "my app", "a&b", "../a", "-x", "a/b")) assertNotNull(bad, NewSfProject.nameProblem(bad))
    }

    fun testLocations() {
        assertNull(NewSfProject.locationProblem(root.toString(), "app"))
        Files.createDirectory(root.resolve("app"))
        assertTrue("already exists" in NewSfProject.locationProblem(root.toString(), "app")!!)
        for (bad in listOf("", "relative", root.resolve("missing").toString())) {
            assertNotNull(bad, NewSfProject.locationProblem(bad, "app"))
        }
        // Not inside another Salesforce project
        Files.writeString(root.resolve("sfdx-project.json"), "{}")
        assertTrue("outside" in NewSfProject.locationProblem(root.resolve("app").toString(), "new")!!)
    }
}
