package com.simsforce.sftools

import com.intellij.codeInsight.highlighting.HighlightErrorFilter
import com.intellij.codeInspection.InspectionSuppressor
import com.intellij.codeInspection.SuppressQuickFix
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlComment
import com.intellij.psi.xml.XmlTag

// ---------- Aura, Visualforce and email template files. plugin.xml opens them as HTML. ----------

object SalesforceMarkup {
    /** Keep in step with the HTML file type in plugin.xml. */
    val EXTENSIONS = setOf("cmp", "app", "evt", "intf", "design", "auradoc", "tokens", "page", "component", "email")

    /** {!v.name}, {#v.name} and {!$Label.c.title}. */
    private val EXPRESSION = Regex("""\{[!#][^{}]*}""")

    /** The Salesforce file that contains the element, also when the element is in an embedded script or style. */
    fun fileOf(element: PsiElement): PsiFile? =
        InjectedLanguageManager.getInstance(element.project).getTopLevelFile(element)
            ?.takeIf { it.originalFile.virtualFile?.extension?.lowercase() in EXTENSIONS }

    fun expressions(file: PsiFile): List<TextRange> = CachedValuesManager.getCachedValue(file) {
        val found = EXPRESSION.findAll(file.text).map { TextRange(it.range.first, it.range.last + 1) }.toList()
        CachedValueProvider.Result.create(found, file)
    }

    /** True when the element is part of an expression, contains one, or comes right after one. */
    fun touchesExpression(element: PsiElement, file: PsiFile): Boolean {
        val range = InjectedLanguageManager.getInstance(element.project).injectedToHost(element, element.textRange)
        return expressions(file).any { it.intersects(range) }
    }
}

/** Hides inspection results that do not apply to Salesforce tags and expressions. Mistakes in plain HTML are still reported. */
class SalesforceMarkupSuppressor : InspectionSuppressor {
    override fun isSuppressedFor(element: PsiElement, toolId: String): Boolean {
        val file = SalesforceMarkup.fileOf(element) ?: return false
        val tag = PsiTreeUtil.getParentOfType(element, XmlTag::class.java, false)
        val attribute = PsiTreeUtil.getParentOfType(element, XmlAttribute::class.java, false)
        return when (toolId) {
            "HtmlUnknownTag" -> tag != null && ':' in tag.name
            "HtmlUnknownAttribute", "HtmlUnknownBooleanAttribute", "XmlUnboundNsPrefix" ->
                tag != null && ':' in tag.name || attribute != null && ':' in attribute.name // aura:id on an HTML tag
            // Pages and components are parts of a page that Salesforce builds
            "HtmlRequiredLangAttribute", "HtmlRequiredTitleElement" -> true
            "HtmlUnknownTarget" -> attribute?.value?.contains('{') == true // also {0}, which Apex code fills in
            else -> SalesforceMarkup.touchesExpression(attribute ?: element, file)
        }
    }

    override fun getSuppressActions(element: PsiElement?, toolId: String): Array<SuppressQuickFix> =
        SuppressQuickFix.EMPTY_ARRAY
}

/** Hides syntax errors from reading {!expressions} as HTML, CSS or JavaScript, as in `var id = {!record.Id};`. */
class SalesforceMarkupErrorFilter : HighlightErrorFilter() {
    override fun shouldHighlightErrorElement(element: PsiErrorElement): Boolean {
        val file = SalesforceMarkup.fileOf(element) ?: return true
        return !SalesforceMarkup.touchesExpression(element, file)
    }
}

/** Colors the parts of each {!expression}, wherever it is in the file. */
class SalesforceExpressionAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element !is PsiFile || SalesforceMarkup.fileOf(element) !== element) return
        val text = element.text
        fun color(range: TextRange, key: TextAttributesKey) =
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION).range(range).textAttributes(key).create()

        for (range in SalesforceMarkup.expressions(element)) {
            if (PsiTreeUtil.getParentOfType(element.findElementAt(range.startOffset), XmlComment::class.java, false) != null) continue
            color(TextRange.from(range.startOffset, 2), DefaultLanguageHighlighterColors.KEYWORD)
            color(TextRange(range.endOffset - 1, range.endOffset), DefaultLanguageHighlighterColors.KEYWORD)
            val start = range.startOffset + 2
            for (part in PART.findAll(text.substring(start, range.endOffset - 1))) {
                val key = when {
                    part.value[0] == '\'' || part.value[0] == '"' -> DefaultLanguageHighlighterColors.STRING
                    part.value[0].isDigit() -> DefaultLanguageHighlighterColors.NUMBER
                    part.value.lowercase() in LITERALS -> DefaultLanguageHighlighterColors.KEYWORD
                    part.groupValues[1].isNotEmpty() -> DefaultLanguageHighlighterColors.FUNCTION_CALL
                    else -> DefaultLanguageHighlighterColors.INSTANCE_FIELD
                }
                color(TextRange.from(start + part.range.first, part.value.length), key)
            }
        }
    }

    private companion object {
        /** A string, a function name (group 1), or another name or number. */
        val PART = Regex("""'[^']*'|"[^"]*"|([A-Za-z_]\w*)(?=\s*\()|[$\w]+""")
        val LITERALS = setOf("true", "false", "null")
    }
}
