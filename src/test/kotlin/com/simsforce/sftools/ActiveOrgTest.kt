package com.simsforce.sftools

import junit.framework.TestCase
import java.nio.file.Files
import java.nio.file.Path

class ActiveOrgTest : TestCase() {
    private lateinit var root: Path
    private val home get() = root.resolve("home")
    private val projectDir get() = root.resolve("project")

    override fun setUp() {
        root = Files.createTempDirectory("active-org-test")
        write(home.resolve(".sfdx/alias.json"), """{"orgs": {"dev": "dev@x.com", "qa": "qa@x.com"}}""")
    }

    override fun tearDown() {
        root.toFile().deleteRecursively()
    }

    fun testNoOrgConfigured() {
        assertNull(ActiveOrg.read(projectDir, home))
    }

    fun testGlobalOrgIsUsedWhenProjectHasNone() {
        write(home.resolve(".sf/config.json"), """{"target-org": "dev"}""")
        assertEquals(ActiveOrg("dev", "dev@x.com", false), ActiveOrg.read(projectDir, home))
    }

    fun testProjectOrgWinsAndUsernameResolvesToAlias() {
        write(home.resolve(".sf/config.json"), """{"target-org": "dev"}""")
        write(projectDir.resolve(".sf/config.json"), """{"target-org": "qa@x.com"}""")
        assertEquals(ActiveOrg("qa", "qa@x.com", true), ActiveOrg.read(projectDir, home))
    }

    fun testOrgWithoutAliasShowsUsername() {
        write(projectDir.resolve(".sf/config.json"), """{"target-org": "solo@x.com"}""")
        assertEquals("solo@x.com", ActiveOrg.read(projectDir, home)?.name)
    }

    fun testBrokenConfigIsIgnored() {
        write(projectDir.resolve(".sf/config.json"), "{")
        assertNull(ActiveOrg.read(projectDir, home))
    }

    private fun write(file: Path, text: String) {
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }
}
