package com.simsforce.sftools

import com.intellij.codeInsight.highlighting.HighlightErrorFilter
import com.intellij.codeInspection.InspectionSuppressor
import com.intellij.codeInspection.SuppressQuickFix
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag

/**
 * Lightning Web Component templates are HTML plus directives (lwc:if, for:each), {expressions} and
 * custom tags. The IDE checks them as plain HTML, so this recognizes the parts that are valid LWC.
 * Anything else, such as a misspelled directive, is still reported.
 */
object LwcTemplate {
    private val DIRECTIVES = setOf(
        "key", "if:true", "if:false", "for:each", "for:item", "for:index",
        "lwc:if", "lwc:elseif", "lwc:else", "lwc:ref", "lwc:spread", "lwc:on", "lwc:dom", "lwc:is", "lwc:external",
        "lwc:inner-html", "lwc:slot-bind", "lwc:slot-data", "lwc:render-mode", "lwc:preserve-comments",
    )

    fun isDirective(name: String) = name.lowercase() in DIRECTIVES || name.startsWith("iterator:")

    /** Components always have a dash in their tag: lightning-button, c-my-component. */
    fun isComponent(tag: XmlTag) = '-' in tag.name

    fun contains(element: PsiElement): Boolean {
        val file = InjectedLanguageManager.getInstance(element.project).getTopLevelFile(element) ?: return false
        val path = file.originalFile.virtualFile?.path ?: return false
        return "/lwc/" in path && path.endsWith(".html")
    }

    /** The attribute around an element, even when its value is parsed as another language (style, onclick). */
    fun attributeAround(element: PsiElement): XmlAttribute? =
        PsiTreeUtil.getParentOfType(element, XmlAttribute::class.java, false)
            ?: InjectedLanguageManager.getInstance(element.project).getInjectionHost(element)
                ?.let { PsiTreeUtil.getParentOfType(it, XmlAttribute::class.java, false) }

    /** True inside an attribute such as style={cardStyle}. */
    fun isInExpression(element: PsiElement): Boolean {
        val value = attributeAround(element)?.value?.trim() ?: return false
        return value.startsWith("{") && value.endsWith("}")
    }
}

/** Hides inspection results that do not apply to LWC templates. */
class LwcInspectionSuppressor : InspectionSuppressor {
    override fun isSuppressedFor(element: PsiElement, toolId: String): Boolean {
        if (!LwcTemplate.contains(element)) return false
        val attribute = LwcTemplate.attributeAround(element)
        return when (toolId) {
            "HtmlUnknownTag" ->
                PsiTreeUtil.getParentOfType(element, XmlTag::class.java, false)?.let { LwcTemplate.isComponent(it) } == true
            "HtmlUnknownAttribute", "HtmlUnknownBooleanAttribute", "XmlUnboundNsPrefix" ->
                attribute != null && LwcTemplate.isDirective(attribute.name)
            else -> LwcTemplate.isInExpression(element)
        }
    }

    override fun getSuppressActions(element: PsiElement?, toolId: String): Array<SuppressQuickFix> =
        SuppressQuickFix.EMPTY_ARRAY
}

/** Hides "unused" warnings on members of a component class that one of its templates reads, as in onclick={handleClick}. */
class LwcUnusedMemberSuppressor : InspectionSuppressor {
    override fun isSuppressedFor(element: PsiElement, toolId: String): Boolean {
        if (toolId != "JSUnusedGlobalSymbols" && toolId != "JSUnusedLocalSymbols") return false
        val source = element.containingFile?.originalFile ?: return false
        val script = source.virtualFile ?: return false
        val folder = script.parent ?: return false
        if ("/lwc/" !in script.path || script.extension !in setOf("js", "ts") || script.nameWithoutExtension != folder.name) {
            return false
        }
        // For a whole method or field, textOffset is where its name starts
        val offset = element.textOffset
        val name = source.text.drop(offset).takeWhile { it.isLetterOrDigit() || it == '_' || it == '$' }
        if (name.isEmpty() || !LwcScript(source.text).isMember(offset)) return false
        val psiManager = PsiManager.getInstance(element.project)
        return folder.children.filter { it.extension == "html" }
            .mapNotNull { psiManager.findFile(it) }
            .any { LwcResolver.readsMember(it, name) }
    }

    override fun getSuppressActions(element: PsiElement?, toolId: String): Array<SuppressQuickFix> =
        SuppressQuickFix.EMPTY_ARRAY
}

/** Hides syntax errors from reading {expressions} as CSS or JavaScript. */
class LwcErrorFilter : HighlightErrorFilter() {
    override fun shouldHighlightErrorElement(element: PsiErrorElement): Boolean =
        !(LwcTemplate.contains(element) && LwcTemplate.isInExpression(element))
}
