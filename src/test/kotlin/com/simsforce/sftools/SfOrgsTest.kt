package com.simsforce.sftools

import junit.framework.TestCase

class SfOrgsTest : TestCase() {

    fun testMergesDuplicatesAndPutsCurrentOrgFirst() {
        val orgs = SfOrgs.parse(
            """
            Warning: update available
            {"status": 0, "result": {
              "other": [{"username": "b@x.com", "alias": "beta", "isDefaultUsername": false}],
              "sandboxes": [{"username": "z@x.com", "alias": "zeta", "isSandbox": true}],
              "nonScratchOrgs": [
                {"username": "z@x.com", "alias": "zeta", "isSandbox": true, "isDefaultUsername": true},
                {"username": "b@x.com", "alias": "beta"},
                {"username": "a@x.com", "alias": null}
              ],
              "scratchOrgs": []
            }}
            """.trimIndent()
        )
        assertEquals(
            listOf(
                SfOrg("z@x.com", "zeta", OrgType.SANDBOX, isDefault = true),
                SfOrg("a@x.com", null, OrgType.OTHER),
                SfOrg("b@x.com", "beta", OrgType.OTHER),
            ),
            orgs,
        )
        assertEquals("zeta  (z@x.com)  - sandbox", orgs[0].label)
        assertEquals("Current", orgs[0].section)
        assertEquals("a@x.com", orgs[1].label)
    }

    fun testGroupsOrgsByType() {
        val orgs = SfOrgs.parse(
            """
            {"result": {"nonScratchOrgs": [
              {"username": "trial", "orgEdition": "Enterprise Edition", "trailExpirationDate": "2027-04-17T08:57:03.000+0000"},
              {"username": "dev", "orgEdition": "Developer Edition", "trailExpirationDate": null},
              {"username": "box", "orgEdition": "Enterprise Edition", "isSandbox": true},
              {"username": "prod2", "orgEdition": "Unlimited Edition"},
              {"username": "prod1", "orgEdition": "Enterprise Edition", "isDevHub": true}
            ], "scratchOrgs": [
              {"username": "scratch", "orgEdition": "Developer Edition", "isScratch": true, "trailExpirationDate": "2027-01-18T08:13:21.000+0000"}
            ]}}
            """.trimIndent()
        )
        assertEquals(
            listOf(
                "prod1" to "Production", "prod2" to "Production", "box" to "Sandbox",
                "scratch" to "Scratch", "dev" to "Developer", "trial" to "Trial",
            ),
            orgs.map { it.username to it.section },
        )
        assertEquals("prod1  - dev hub", orgs[0].label)
    }

    fun testReportsCliErrorMessage() {
        try {
            SfOrgs.parse("""{"status": 1, "message": "something broke"}""")
            fail("expected an error")
        } catch (e: IllegalArgumentException) {
            assertEquals("something broke", e.message)
        }
    }

    fun testRejectsNonJsonOutput() {
        try {
            SfOrgs.parse("")
            fail("expected an error")
        } catch (e: IllegalArgumentException) {
            assertEquals("sf returned no JSON", e.message)
        }
    }
}
