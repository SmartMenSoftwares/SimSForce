package com.simsforce.sftools.apex

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.ASTNode
import com.intellij.lang.Commenter
import com.intellij.lang.Language
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import javax.swing.Icon

// ---------- Language + file type (*.cls, *.trigger, *.apex) ----------

object ApexLanguage : Language("Apex")

object ApexFileType : LanguageFileType(ApexLanguage) {
    override fun getName() = "Apex"
    override fun getDescription() = "Salesforce Apex"
    override fun getDefaultExtension() = "cls"
    private val cloud = IconLoader.getIcon("/icons/apex.svg", ApexFileType::class.java)
    override fun getIcon(): Icon = cloud
}

// ---------- Token types (one per color category) ----------

class ApexTokenType(debugName: String) : IElementType(debugName, ApexLanguage)

object ApexTokens {
    val KEYWORD = ApexTokenType("KEYWORD")
    val CONTROL = ApexTokenType("CONTROL")
    val TYPE = ApexTokenType("TYPE")
    val COLLECTION = ApexTokenType("COLLECTION")
    val DML = ApexTokenType("DML")
    val SOQL = ApexTokenType("SOQL")
    val PLATFORM = ApexTokenType("PLATFORM")
    val ANNOTATION = ApexTokenType("ANNOTATION")
    val LITERAL = ApexTokenType("LITERAL")
    val CONSTANT = ApexTokenType("CONSTANT")
    val CUSTOM_FIELD = ApexTokenType("CUSTOM_FIELD")
    val METHOD_CALL = ApexTokenType("METHOD_CALL")
    val CLASS_NAME = ApexTokenType("CLASS_NAME")
    val IDENTIFIER = ApexTokenType("IDENTIFIER")
    val STRING = ApexTokenType("STRING")
    val NUMBER = ApexTokenType("NUMBER")
    val LINE_COMMENT = ApexTokenType("LINE_COMMENT")
    val BLOCK_COMMENT = ApexTokenType("BLOCK_COMMENT")
    val OPERATOR = ApexTokenType("OPERATOR")

    val COMMENTS: TokenSet = TokenSet.create(LINE_COMMENT, BLOCK_COMMENT)
    val STRINGS: TokenSet = TokenSet.create(STRING)
}

// ---------- Word lists (lowercase; Apex is case-insensitive) ----------

object ApexWords {
    val KEYWORDS = setOf(
        "abstract", "after", "before", "class", "enum", "extends", "final", "global", "implements",
        "inherited", "instanceof", "interface", "on", "override", "private", "protected", "public",
        "sharing", "static", "super", "testmethod", "this", "transient", "trigger", "virtual", "void",
        "webservice", "with", "without"
    )
    val CONTROL = setOf(
        "break", "catch", "continue", "do", "else", "finally", "for", "if", "new", "return", "switch",
        "system_mode", "throw", "try", "user_mode", "when", "while"
    )
    val TYPES = setOf(
        "blob", "boolean", "date", "datetime", "decimal", "double", "exception", "id", "integer",
        "long", "object", "sobject", "sobjecttype", "string", "time"
    )
    val COLLECTIONS = setOf("list", "map", "set")
    val DML = setOf("insert", "update", "delete", "upsert", "merge", "undelete")
    val SOQL = setOf(
        "select", "from", "where", "and", "or", "not", "in", "like", "limit", "offset", "order", "by",
        "group", "having", "asc", "desc", "nulls", "first", "last", "includes", "excludes", "typeof",
        "end", "using", "scope", "rollup", "cube", "count"
    )
    /** Part of a query only inside one, as in WITH, FOR UPDATE and TYPEOF ... WHEN ... THEN. */
    val QUERY_ONLY = setOf("with", "for", "update", "when", "then", "else")
    val QUERY_MODES = setOf("user_mode", "system_mode", "security_enforced")
    val PLATFORM = setOf(
        "system", "database", "schema", "test", "apexpages", "limits", "math", "json", "http",
        "httprequest", "httpresponse", "userinfo", "messaging", "approval", "crypto", "encodingutil",
        "eventbus", "search", "flow", "auth", "cache"
    )
    val LITERALS = setOf("null", "true", "false")
    val CUSTOM_SUFFIXES = listOf(
        "__c", "__r", "__mdt", "__e", "__x", "__b", "__kav", "__share", "__history", "__feed", "__pc", "__pr"
    )
}

// ---------- Minimal parser (flat tree; only needed so the IDE treats files as Apex) ----------

open class ApexFile(viewProvider: FileViewProvider, language: Language = ApexLanguage) : PsiFileBase(viewProvider, language) {
    override fun getFileType(): FileType = ApexFileType
}

open class ApexParserDefinition : ParserDefinition {
    override fun createLexer(project: Project?): Lexer = ApexLexer()
    override fun createParser(project: Project?): PsiParser = PsiParser { root, builder ->
        val marker = builder.mark()
        while (!builder.eof()) builder.advanceLexer()
        marker.done(root)
        builder.treeBuilt
    }
    override fun getFileNodeType(): IFileElementType = FILE
    override fun getCommentTokens(): TokenSet = ApexTokens.COMMENTS
    override fun getStringLiteralElements(): TokenSet = ApexTokens.STRINGS
    override fun createElement(node: ASTNode): PsiElement = ASTWrapperPsiElement(node)
    override fun createFile(viewProvider: FileViewProvider): PsiFile = ApexFile(viewProvider)

    companion object {
        val FILE = IFileElementType(ApexLanguage)
    }
}

// ---------- Ctrl+/ and Ctrl+Shift+/ comments ----------

class ApexCommenter : Commenter {
    override fun getLineCommentPrefix() = "//"
    override fun getBlockCommentPrefix() = "/*"
    override fun getBlockCommentSuffix() = "*/"
    override fun getCommentedBlockCommentPrefix(): String? = null
    override fun getCommentedBlockCommentSuffix(): String? = null
}