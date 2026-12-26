package com.simsforce.sftools.apex

import com.intellij.icons.AllIcons
import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IFileElementType
import javax.swing.Icon

// ---------- Query files (*.soql) ----------

/** A dialect of Apex, so the lexer, colors, comments and Go to Declaration of Apex apply to it too. */
object SoqlLanguage : Language(ApexLanguage, "SalesforceSOQL") {
    override fun getDisplayName() = "SOQL"
}

object SoqlFileType : LanguageFileType(SoqlLanguage) {
    override fun getName() = "Salesforce SOQL"
    override fun getDescription() = "Salesforce SOQL query"
    override fun getDefaultExtension() = "soql"
    override fun getIcon(): Icon = AllIcons.Nodes.DataTables
}

class SoqlFile(viewProvider: FileViewProvider) : ApexFile(viewProvider, SoqlLanguage) {
    override fun getFileType() = SoqlFileType
}

class SoqlParserDefinition : ApexParserDefinition() {
    override fun getFileNodeType(): IFileElementType = FILE
    override fun createFile(viewProvider: FileViewProvider): PsiFile = SoqlFile(viewProvider)

    companion object {
        val FILE = IFileElementType(SoqlLanguage)
    }
}

object Soql {
    /** The query as the org accepts it: without comments, which it rejects, and without a final semicolon. */
    fun withoutComments(text: CharSequence): String {
        val result = StringBuilder()
        val lexer = ApexLexer()
        lexer.start(text, 0, text.length, 0)
        while (true) {
            val type = lexer.tokenType ?: break
            result.append(if (type in ApexTokens.COMMENTS) " " else lexer.tokenText)
            lexer.advance()
        }
        return result.toString().trim().removeSuffix(";").trimEnd()
    }

    /** How many separate queries there are. Subqueries are in brackets, so they do not count. */
    fun count(text: CharSequence): Int {
        val outline = ApexOutline(text, isQuery = true)
        return outline.tokens.indices.count { outline.tokens[it].matches("select") && outline.bracketAround(it) < 0 }
    }
}
