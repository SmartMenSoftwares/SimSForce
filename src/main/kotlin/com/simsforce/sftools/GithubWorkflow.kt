package com.simsforce.sftools

import com.intellij.lang.Language
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.util.TextRange
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLanguageInjectionHost
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLScalar

// ---------- GitHub workflows: .github/workflows/*.yml and composite actions ----------

object GithubWorkflow {
    /** ${{ github.ref }}, which GitHub replaces before the shell sees the script. */
    val EXPRESSION = Regex("""\$\{\{.*?}}""")

    fun contains(element: PsiElement): Boolean {
        val file = element.containingFile?.originalFile?.virtualFile ?: return false
        return "/.github/" in file.path && file.extension in setOf("yml", "yaml")
    }

    /** True for the script of a step that runs in bash or sh. */
    fun isShellScript(scalar: YAMLScalar): Boolean {
        val run = scalar.parent as? YAMLKeyValue ?: return false
        if (run.keyText != "run" || run.value !== scalar) return false
        val step = run.parentMapping ?: return false
        val shell = step.getKeyValueByKey("shell")?.valueText
        if (shell != null) return shell.substringBefore(' ') in setOf("bash", "sh")
        // Windows runners use PowerShell unless the step says otherwise
        val runner = generateSequence(step as PsiElement) { it.parent }.filterIsInstance<YAMLMapping>()
            .firstNotNullOfOrNull { it.getKeyValueByKey("runs-on") }
        return runner?.valueText?.contains("windows", ignoreCase = true) != true
    }
}

/** Reads the script in run: as shell, for highlighting. */
class GithubRunInjector : MultiHostInjector {
    override fun elementsToInjectIn() = listOf(YAMLScalar::class.java)

    override fun getLanguagesToInject(registrar: MultiHostRegistrar, context: PsiElement) {
        val scalar = context as? YAMLScalar ?: return
        val host = scalar as? PsiLanguageInjectionHost ?: return
        if (!host.isValidHost || !GithubWorkflow.contains(scalar) || !GithubWorkflow.isShellScript(scalar)) return
        val shell = Language.findLanguageByID("Shell Script") ?: return

        // Leave out the YAML indentation, and put a plain word in place of each ${{ }}, which is not valid shell
        val script = ElementManipulators.getValueTextRange(host)
        val cuts = indentation(host.text).map { it to "" } +
            GithubWorkflow.EXPRESSION.findAll(host.text).map { TextRange(it.range.first, it.range.last + 1) to "expression" }

        registrar.startInjecting(shell)
        var start = script.startOffset
        var prefix = ""
        for ((cut, replacement) in cuts.sortedBy { it.first.startOffset }) {
            if (cut.endOffset <= start || cut.endOffset > script.endOffset) continue
            if (cut.startOffset > start) {
                registrar.addPlace(prefix, null, host, TextRange(start, cut.startOffset))
                prefix = ""
            }
            prefix += replacement
            start = cut.endOffset
        }
        registrar.addPlace(prefix, null, host, TextRange(start, script.endOffset))
        registrar.doneInjecting()
    }

    /** The indentation that YAML removes from each line of a | or > block. */
    private fun indentation(block: String): List<TextRange> {
        if (block.firstOrNull() !in setOf('|', '>')) return emptyList()
        val lines = Regex("""(?<=\n) *(?=(.?))""").findAll(block).toList()
        val width = lines.filter { it.groupValues[1].isNotBlank() }.minOfOrNull { it.value.length } ?: return emptyList()
        return lines.map { TextRange.from(it.range.first, minOf(width, it.value.length)) }.filter { !it.isEmpty }
    }
}

/** Colors each ${{ }}, wherever it is in the workflow. */
class GithubExpressionAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element !is YAMLScalar || !GithubWorkflow.contains(element)) return
        val start = element.textRange.startOffset
        for (match in GithubWorkflow.EXPRESSION.findAll(element.text)) {
            val from = start + match.range.first
            val to = start + match.range.last + 1
            fun color(range: TextRange, key: TextAttributesKey) =
                holder.newSilentAnnotation(HighlightSeverity.INFORMATION).range(range).textAttributes(key).create()
            color(TextRange(from, from + 3), DefaultLanguageHighlighterColors.KEYWORD)
            if (to - from > 5) color(TextRange(from + 3, to - 2), DefaultLanguageHighlighterColors.INSTANCE_FIELD)
            color(TextRange(to - 2, to), DefaultLanguageHighlighterColors.KEYWORD)
        }
    }
}
