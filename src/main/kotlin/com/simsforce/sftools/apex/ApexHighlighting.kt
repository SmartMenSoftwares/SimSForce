package com.simsforce.sftools.apex

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lexer.Lexer
import com.intellij.lexer.LexerBase
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as D
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

// ---------- Lexer: splits text into words and classifies each one ----------

class ApexLexer : LexerBase() {
    private var buffer: CharSequence = ""
    private var end = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var tokenType: IElementType? = null

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        this.end = endOffset
        this.tokenEnd = startOffset
        advance()
    }

    override fun getState() = 0
    override fun getTokenType() = tokenType
    override fun getTokenStart() = tokenStart
    override fun getTokenEnd() = tokenEnd
    override fun getBufferSequence() = buffer
    override fun getBufferEnd() = end

    override fun advance() {
        tokenStart = tokenEnd
        if (tokenStart >= end) { tokenType = null; return }

        val c = buffer[tokenStart]
        var i = tokenStart + 1

        when {
            c.isWhitespace() -> {
                while (i < end && buffer[i].isWhitespace()) i++
                tokenType = TokenType.WHITE_SPACE
            }
            c == '/' && peek(i) == '/' -> {
                while (i < end && buffer[i] != '\n') i++
                tokenType = ApexTokens.LINE_COMMENT
            }
            c == '/' && peek(i) == '*' -> {
                i++
                while (i < end && !(buffer[i] == '*' && peek(i + 1) == '/')) i++
                i = minOf(i + 2, end)
                tokenType = ApexTokens.BLOCK_COMMENT
            }
            c == '\'' -> {
                while (i < end && buffer[i] != '\'' && buffer[i] != '\n') {
                    if (buffer[i] == '\\') i++
                    i++
                }
                i = minOf(i + 1, end)
                tokenType = ApexTokens.STRING
            }
            c.isDigit() -> {
                while (i < end && (buffer[i].isLetterOrDigit() || buffer[i] == '.')) i++
                tokenType = ApexTokens.NUMBER
            }
            c == '@' && i < end && isWordChar(buffer[i]) -> {
                while (i < end && isWordChar(buffer[i])) i++
                tokenType = ApexTokens.ANNOTATION
            }
            isWordChar(c) -> {
                while (i < end && isWordChar(buffer[i])) i++
                tokenType = classify(buffer.subSequence(tokenStart, i).toString())
            }
            else -> tokenType = ApexTokens.OPERATOR // one punctuation char per token
        }
        tokenEnd = i
    }

    private fun peek(pos: Int): Char? = if (pos < end) buffer[pos] else null
    private fun isWordChar(ch: Char) = ch.isLetterOrDigit() || ch == '_'

    private fun classify(word: String): IElementType {
        val w = word.lowercase()
        return when {
            w in ApexWords.LITERALS -> ApexTokens.LITERAL
            w in ApexWords.DML -> ApexTokens.DML
            w in ApexWords.SOQL -> ApexTokens.SOQL
            w in ApexWords.CONTROL -> ApexTokens.CONTROL
            w in ApexWords.KEYWORDS -> ApexTokens.KEYWORD
            w in ApexWords.COLLECTIONS -> ApexTokens.COLLECTION
            w in ApexWords.TYPES -> ApexTokens.TYPE
            w in ApexWords.PLATFORM -> ApexTokens.PLATFORM
            ApexWords.CUSTOM_SUFFIXES.any { w.endsWith(it) } -> ApexTokens.CUSTOM_FIELD
            word.length > 1 && word.none { it.isLowerCase() } && word.any { it.isLetter() } -> ApexTokens.CONSTANT
            word[0].isUpperCase() -> ApexTokens.CLASS_NAME
            else -> ApexTokens.IDENTIFIER
        }
    }
}

// ---------- Color keys (each appears as a row on the Apex color settings page) ----------
// Default colors are in resources/colorSchemes. The fallback here applies to keys not listed there.

object ApexColors {
    val KEYWORD = createTextAttributesKey("APEX_KEYWORD", D.KEYWORD)
    val CONTROL = createTextAttributesKey("APEX_CONTROL", D.KEYWORD)
    val TYPE = createTextAttributesKey("APEX_TYPE", D.CLASS_REFERENCE)
    val COLLECTION = createTextAttributesKey("APEX_COLLECTION", D.CLASS_REFERENCE)
    val DML = createTextAttributesKey("APEX_DML", D.STATIC_METHOD)
    val SOQL = createTextAttributesKey("APEX_SOQL", D.LABEL)
    val PLATFORM = createTextAttributesKey("APEX_PLATFORM", D.PREDEFINED_SYMBOL)
    val ANNOTATION = createTextAttributesKey("APEX_ANNOTATION", D.METADATA)
    val LITERAL = createTextAttributesKey("APEX_LITERAL", D.KEYWORD)
    val CONSTANT = createTextAttributesKey("APEX_CONSTANT", D.CONSTANT)
    val CUSTOM_OBJECT = createTextAttributesKey("APEX_CUSTOM_OBJECT", D.CLASS_NAME)
    val FIELD = createTextAttributesKey("APEX_FIELD", D.INSTANCE_FIELD)
    val QUERY_FIELD = createTextAttributesKey("APEX_QUERY_FIELD", D.INSTANCE_FIELD)
    val METHOD_CALL = createTextAttributesKey("APEX_METHOD_CALL", D.FUNCTION_CALL)
    val CLASS_NAME = createTextAttributesKey("APEX_CLASS_NAME", D.CLASS_NAME)
    val IDENTIFIER = createTextAttributesKey("APEX_IDENTIFIER", D.IDENTIFIER)
    val STRING = createTextAttributesKey("APEX_STRING", D.STRING)
    val NUMBER = createTextAttributesKey("APEX_NUMBER", D.NUMBER)
    val LINE_COMMENT = createTextAttributesKey("APEX_LINE_COMMENT", D.LINE_COMMENT)
    val BLOCK_COMMENT = createTextAttributesKey("APEX_BLOCK_COMMENT", D.BLOCK_COMMENT)
    val OPERATOR = createTextAttributesKey("APEX_OPERATOR", D.OPERATION_SIGN)
}

class ApexSyntaxHighlighter : SyntaxHighlighterBase() {
    private val map: Map<IElementType, TextAttributesKey> = mapOf(
        ApexTokens.KEYWORD to ApexColors.KEYWORD,
        ApexTokens.CONTROL to ApexColors.CONTROL,
        ApexTokens.TYPE to ApexColors.TYPE,
        ApexTokens.COLLECTION to ApexColors.COLLECTION,
        ApexTokens.DML to ApexColors.DML,
        ApexTokens.SOQL to ApexColors.SOQL,
        ApexTokens.PLATFORM to ApexColors.PLATFORM,
        ApexTokens.ANNOTATION to ApexColors.ANNOTATION,
        ApexTokens.LITERAL to ApexColors.LITERAL,
        ApexTokens.CONSTANT to ApexColors.CONSTANT,
        ApexTokens.CUSTOM_FIELD to ApexColors.CUSTOM_OBJECT,
        ApexTokens.CLASS_NAME to ApexColors.CLASS_NAME,
        ApexTokens.IDENTIFIER to ApexColors.IDENTIFIER,
        ApexTokens.STRING to ApexColors.STRING,
        ApexTokens.NUMBER to ApexColors.NUMBER,
        ApexTokens.LINE_COMMENT to ApexColors.LINE_COMMENT,
        ApexTokens.BLOCK_COMMENT to ApexColors.BLOCK_COMMENT,
        ApexTokens.OPERATOR to ApexColors.OPERATOR,
    )

    override fun getHighlightingLexer(): Lexer = ApexLexer()
    override fun getTokenHighlights(tokenType: IElementType?): Array<TextAttributesKey> =
        pack(map[tokenType])
}

class ApexSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
        ApexSyntaxHighlighter()
}

// ---------- Colors that depend on the surrounding code: methods, fields and queries ----------
// Done as an annotator (not in the lexer) so it updates correctly while typing.

class ApexContextAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element.node?.elementType !is ApexTokenType) return
        val file = element.containingFile as? ApexFile ?: return
        val outline = ApexResolver.outline(file)
        val key = colorOf(outline, outline.indexAt(element.textRange.startOffset)) ?: return
        holder.newSilentAnnotation(HighlightSeverity.INFORMATION).textAttributes(key).create()
    }

    /** The color for a word when its context changes it, or null to keep the lexer's color. */
    private fun colorOf(outline: ApexOutline, index: Int): TextAttributesKey? {
        val token = outline.tokens.getOrNull(index)?.takeIf { it.isWord } ?: return null
        val start = outline.startOfChain(index)
        val afterDot = outline.text(index - 1) == "."
        val inQuery = outline.inQuery(index) && outline.text(start - 1) != ":" // :bound values are code

        if (outline.text(index + 1) == "(") {
            // After a dot, reserved words are method names too: Database.insert(...), list.sort(...)
            val isMethod = (afterDot || token.type in NAMES) && !outline.text(start - 1).equals("new", ignoreCase = true)
            return if (isMethod) ApexColors.METHOD_CALL else null
        }
        if (inQuery) return when {
            // Words with another meaning, and so another color, in Apex code
            !afterDot && token.text.lowercase() in ApexWords.QUERY_ONLY -> ApexColors.SOQL
            !afterDot && token.text.lowercase() in ApexWords.QUERY_MODES -> ApexColors.KEYWORD
            token.type !in FIELD_NAMES -> null
            outline.text(index - 1).equals("from", ignoreCase = true) -> ApexColors.CUSTOM_OBJECT
            else -> ApexColors.QUERY_FIELD
        }
        if (afterDot) return if (isField(outline, index, start)) ApexColors.FIELD else null
        if (token.type in FIELD_NAMES && isNamedArgument(outline, index)) return ApexColors.FIELD
        if (token.type == ApexTokens.SOQL) { // outside a query these are ordinary names
            val isType = outline.tokens.getOrNull(index + 1)?.isWord == true || outline.text(index + 1) == ">"
            return if (isType) ApexColors.CLASS_NAME else ApexColors.IDENTIFIER
        }
        return null
    }

    /** Tells record.Name apart from a dotted type such as ApexPages.StandardSetController. */
    private fun isField(outline: ApexOutline, index: Int, start: Int): Boolean {
        val token = outline.tokens[index]
        if (token.type !in FIELD_NAMES && token.type != ApexTokens.SOQL) return false
        val next = outline.tokens.getOrNull(index + 1) ?: return true
        val beforeChain = outline.text(start - 1)?.lowercase()
        val isType = beforeChain == "new" || beforeChain == "extends" || beforeChain == "implements" ||
            next.type in NAMES || next.type == ApexTokens.CONSTANT || // a declaration: Outer.Inner name
            next.text in setOf("<", ">") && outline.partnerOf(index + 1) >= 0 ||
            next.text == "," && outline.text(outline.bracketAround(index + 1)) == "<" ||
            next.text == "[" && outline.text(index + 2) == "]" ||
            // System.Label.x: the middle of a chain that starts with a class
            next.text == "." && outline.tokens[start].type in setOf(ApexTokens.CLASS_NAME, ApexTokens.PLATFORM) &&
            token.type != ApexTokens.CUSTOM_FIELD
        return !isType
    }

    /** True for Name in `new Account(Name = 'x')`. */
    private fun isNamedArgument(outline: ApexOutline, index: Int): Boolean {
        if (outline.text(index + 1) != "=" || outline.text(index + 2) == "=") return false
        val open = outline.bracketAround(index)
        return outline.text(open) == "(" &&
            outline.text(outline.startOfChain(open - 1) - 1).equals("new", ignoreCase = true)
    }

    private companion object {
        val NAMES = setOf(ApexTokens.IDENTIFIER, ApexTokens.CLASS_NAME)
        val FIELD_NAMES = NAMES + setOf(
            ApexTokens.CUSTOM_FIELD, ApexTokens.TYPE, ApexTokens.PLATFORM, ApexTokens.COLLECTION,
        )
    }
}

// ---------- Settings -> Editor -> Color Scheme -> Apex ----------

class ApexColorSettingsPage : ColorSettingsPage {
    private val descriptors = arrayOf(
        AttributesDescriptor("Keyword", ApexColors.KEYWORD),
        AttributesDescriptor("Control keyword (new, if, for, return...)", ApexColors.CONTROL),
        AttributesDescriptor("Type (String, Boolean, Id...)", ApexColors.TYPE),
        AttributesDescriptor("Collection (List, Set, Map)", ApexColors.COLLECTION),
        AttributesDescriptor("DML (insert, update...)", ApexColors.DML),
        AttributesDescriptor("SOQL (SELECT, FROM, WHERE...)", ApexColors.SOQL),
        AttributesDescriptor("Platform class (System, Database...)", ApexColors.PLATFORM),
        AttributesDescriptor("Annotation", ApexColors.ANNOTATION),
        AttributesDescriptor("Literal (null, true, false)", ApexColors.LITERAL),
        AttributesDescriptor("Constant (ALL_CAPS)", ApexColors.CONSTANT),
        AttributesDescriptor("Object (Invoice__c, FROM Account)", ApexColors.CUSTOM_OBJECT),
        AttributesDescriptor("Field in code (inv.Status__c = ...)", ApexColors.FIELD),
        AttributesDescriptor("Field in a query (SELECT Status__c)", ApexColors.QUERY_FIELD),
        AttributesDescriptor("Method call", ApexColors.METHOD_CALL),
        AttributesDescriptor("Class name", ApexColors.CLASS_NAME),
        AttributesDescriptor("Identifier", ApexColors.IDENTIFIER),
        AttributesDescriptor("String", ApexColors.STRING),
        AttributesDescriptor("Number", ApexColors.NUMBER),
        AttributesDescriptor("Line comment", ApexColors.LINE_COMMENT),
        AttributesDescriptor("Block comment", ApexColors.BLOCK_COMMENT),
        AttributesDescriptor("Operator / punctuation", ApexColors.OPERATOR),
    )

    override fun getDisplayName() = "Apex"
    override fun getIcon() = ApexFileType.icon
    override fun getHighlighter(): SyntaxHighlighter = ApexSyntaxHighlighter()
    override fun getAttributeDescriptors() = descriptors
    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
    override fun getAdditionalHighlightingTagToDescriptorMap() = mapOf(
        "call" to ApexColors.METHOD_CALL, "field" to ApexColors.FIELD, "query" to ApexColors.QUERY_FIELD,
    )

    override fun getDemoText() = """
        /* Preview of Apex colors */
        @IsTest
        public with sharing class InvoiceService {
            private static final Integer MAX_ROWS = 200;

            public static void <call>process</call>(Set<Id> ids) {
                // Query and update
                List<Invoice__c> rows = [SELECT <query>Id</query>, <query>Amount__c</query> FROM Invoice__c WHERE <query>Id</query> IN :ids LIMIT 200];
                for (Invoice__c inv : rows) {
                    inv.<field>Status__c</field> = 'Posted';
                }
                update rows;
                Invoice__c next = new Invoice__c(<field>Name</field> = 'Next');
                System.<call>debug</call>(rows.<call>size</call>() > 0 ? true : null);
                Logger.<call>methodExit</call>('InvoiceService', 'process');
            }
        }
    """.trimIndent()
}