package com.simsforce.sftools

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class GithubWorkflowTest : BasePlatformTestCase() {

    private val workflow = """
        jobs:
          validate:
            runs-on: ubuntu-latest
            steps:
              - name: Generate package.xml
                run: |
                  # Compare to the target branch
                  git diff --name-only origin/${'$'}{{ github.base_ref }}...HEAD > changes.txt

                  if [ "${'$'}{{ matrix.org_label }}" == "QA NON MC" ]; then
                      python rr_sfdc_automation.py DEPLOY
                  else
                      python rr_sfdc_automation.py
                  fi
              - run: echo ${'$'}{{ vars.NAME }}
              - shell: pwsh
                run: Write-Host hi
          windows:
            runs-on: windows-latest
            steps:
              - run: dir hi
    """.trimIndent()

    fun testRunBlocksAreShell() {
        open(".github/workflows/a.yml")
        val script = injected("git diff")!!
        assertEquals("Shell Script", script.first)
        assertEquals(
            """
            # Compare to the target branch
            git diff --name-only origin/expression...HEAD > changes.txt

            if [ "expression" == "QA NON MC" ]; then
                python rr_sfdc_automation.py DEPLOY
            else
                python rr_sfdc_automation.py
            fi
            """.trimIndent(),
            script.second.trim(),
        )
        assertEquals("Shell Script" to "echo expression", injected("echo"))
        assertNull(injected("Write-Host"))
        assertNull(injected("dir hi"))
        assertNull(injected("Generate"))
    }

    fun testHeredocEndsWhereItShould() {
        val source = "jobs:\n  a:\n    steps:\n      - run: |\n          cat <<EOF\n            text\n          EOF\n          ${'$'}{{ vars.CMD }} now\n          if true; then echo; fi\n"
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject(".github/workflows/h.yml", source).virtualFile)
        val script = InjectedLanguageManager.getInstance(project).findInjectedElementAt(myFixture.file, source.indexOf("cat"))!!
        assertEquals("cat <<EOF\n  text\nEOF\nexpression now\nif true; then echo; fi", script.containingFile.text.trim())
        val found = myFixture.doHighlighting()
        assertTrue(found.none { it.severity >= HighlightSeverity.ERROR })
        assertTrue(found.any { it.text == "if" && it.startOffset == source.indexOf("if true") })
    }

    fun testNoErrorsAndExpressionsAreColored() {
        open(".github/workflows/a.yml")
        val found = myFixture.doHighlighting()
        assertEquals(emptyList<String>(), found.filter { it.severity >= HighlightSeverity.ERROR }.map { "${it.text}: ${it.description}" })
        val colored = found.filter { it.forcedTextAttributesKey == DefaultLanguageHighlighterColors.INSTANCE_FIELD }.map { it.text.trim() }
        assertEquals(listOf("github.base_ref", "matrix.org_label", "vars.NAME"), colored)
        // The shell keywords are colored too
        assertTrue(found.any { it.text == "if" && it.startOffset == workflow.indexOf("if [") })
    }

    fun testOtherYamlFilesAreNotAffected() {
        open("config/a.yml")
        assertNull(injected("git diff"))
        assertTrue(myFixture.doHighlighting().none { it.forcedTextAttributesKey == DefaultLanguageHighlighterColors.INSTANCE_FIELD })
    }

    private fun open(path: String) =
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject(path, workflow).virtualFile)

    /** The language and text that the script around [text] is read as. */
    private fun injected(text: String): Pair<String, String>? {
        val manager = InjectedLanguageManager.getInstance(project)
        val file = manager.findInjectedElementAt(myFixture.file, workflow.indexOf(text) + 1)?.containingFile ?: return null
        return file.language.id to file.text
    }
}
