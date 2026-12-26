package com.simsforce.sftools.apex

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

/**
 * What a single Apex file declares: classes, methods, fields, parameters and local variables.
 *
 * This is pattern matching over the lexer's tokens, not a real parser. For example, a type followed by
 * a name and then `=`, `;`, `,`, `)`, `:` or `{` is a variable. It copes with half-typed code.
 * All positions named "index" are token indexes; [Token.offset] is the position in the text.
 * @param isQuery the whole text is a SOQL query, as in a .soql file
 */
class ApexOutline(text: CharSequence, private val isQuery: Boolean = false) {

    class Token(val type: IElementType, val text: String, val offset: Int) {
        val end get() = offset + text.length
        val isWord get() = type !in NOT_WORDS
        fun matches(other: String) = text.equals(other, ignoreCase = true)
    }

    enum class Kind { CLASS, METHOD, CONSTRUCTOR, VARIABLE }

    /**
     * @property type variable type, method return type, or the parent class of a class
     * @property owner the class this is a member of; null for locals, parameters and top-level classes
     * @property scope token range where the name is visible (for a class: its body)
     */
    class Declaration(
        val kind: Kind,
        val name: String,
        val index: Int,
        val type: String?,
        val owner: Declaration?,
        val scope: IntRange,
        val parameterCount: Int = 0,
    )

    val tokens: List<Token> = tokenize(text)

    /** For each bracket, the index of its partner, or -1. */
    private val partner = IntArray(tokens.size) { -1 }

    /** For each token, the index of the innermost bracket around it, or -1. */
    private val around = IntArray(tokens.size) { -1 }

    init {
        matchBrackets()
        matchGenerics()
    }

    val classes: List<Declaration> = findClasses()
    val declarations: List<Declaration> = if (isQuery) emptyList() else classes + findMembersAndVariables()

    // ---------- Queries ----------

    fun indexAt(offset: Int): Int = tokens.binarySearch { t ->
        if (t.end <= offset) -1 else if (t.offset > offset) 1 else 0
    }

    fun text(index: Int): String? = tokens.getOrNull(index)?.text

    /** Index of the innermost bracket around a token, or -1. */
    fun bracketAround(index: Int): Int = around.getOrElse(index) { -1 }

    /** Index of the first word in a dotted chain: `a` when [index] is at `c` in `a.b.c`. */
    fun startOfChain(index: Int): Int {
        var i = index
        while (text(i - 1) == "." && tokens.getOrNull(i - 2)?.isWord == true) i -= 2
        return i
    }

    fun partnerOf(index: Int): Int = partner.getOrElse(index) { -1 }

    fun classAround(index: Int): Declaration? = classes.filter { index in it.scope }.maxByOrNull { it.scope.first }

    fun membersOf(owner: Declaration): List<Declaration> = declarations.filter { it.owner === owner }

    /** The nearest local variable or parameter with this name that is visible at [index]. */
    fun localAt(index: Int, name: String): Declaration? = declarations.lastOrNull {
        it.kind == Kind.VARIABLE && it.owner == null && index in it.scope && it.name.equals(name, ignoreCase = true)
    }

    /** Number of arguments in the bracket pair opening at [open]. */
    fun argumentCount(open: Int): Int {
        val close = partnerOf(open)
        if (close < 0 || close == open + 1) return 0
        return 1 + (open + 1 until close).count { tokens[it].text == "," && around[it] == open }
    }

    /** The opening `[` of the SOQL query around [index], or -1. */
    fun queryAround(index: Int): Int {
        var open = around.getOrElse(index) { -1 }
        while (open >= 0) {
            if (tokens[open].text == "[" && tokens.getOrNull(open + 1)?.let { it.matches("select") || it.matches("find") } == true) return open
            open = around[open]
        }
        return -1
    }

    fun inQuery(index: Int): Boolean = isQuery || queryAround(index) >= 0

    /** The object named in the FROM clause that applies at [index], inside a SOQL query. */
    fun queriedObject(index: Int): String? {
        val level = around.getOrElse(index) { -1 }
        if (level < 0 && !isQuery) return null
        val close = partner.getOrNull(level)?.takeIf { it >= 0 } ?: tokens.size
        val from = (level + 1 until close).firstOrNull { around[it] == level && tokens[it].matches("from") } ?: return null
        return text(from + 1)
    }

    // ---------- Building ----------

    private fun tokenize(text: CharSequence): List<Token> {
        val result = ArrayList<Token>()
        val lexer = ApexLexer()
        lexer.start(text, 0, text.length, 0)
        while (true) {
            val type = lexer.tokenType ?: break
            if (type != TokenType.WHITE_SPACE && type !in ApexTokens.COMMENTS) {
                result += Token(type, text.subSequence(lexer.tokenStart, lexer.tokenEnd).toString(), lexer.tokenStart)
            }
            lexer.advance()
        }
        return result
    }

    private fun matchBrackets() {
        val open = ArrayDeque<Int>()
        tokens.forEachIndexed { i, token ->
            val closes = CLOSING[token.text]
            if (closes != null) {
                // Skip unclosed brackets of another kind, so one typo does not break the rest of the file
                val start = open.indexOfLast { tokens[it].text == closes }
                if (start >= 0) {
                    while (open.size > start + 1) open.removeLast()
                    val o = open.removeLast()
                    partner[o] = i
                    partner[i] = o
                }
            }
            around[i] = open.lastOrNull() ?: -1
            if (token.text in OPENING) open.addLast(i)
        }
    }

    /** Pairs up the `<` and `>` of generic types such as Map<Id, List<Foo>>, but not comparisons. */
    private fun matchGenerics() {
        for (start in tokens.indices) {
            if (tokens[start].text != "<" || partner[start] >= 0 || start == 0 || !tokens[start - 1].isWord) continue
            val open = ArrayDeque<Int>()
            var i = start
            while (i < tokens.size) {
                val t = tokens[i]
                when {
                    t.text == "<" -> open.addLast(i)
                    t.text == ">" -> {
                        val o = open.removeLast()
                        partner[o] = i
                        partner[i] = o
                        if (open.isEmpty()) break
                    }
                    t.text == "," -> around[i] = open.last()
                    !t.isWord && t.text !in GENERIC_PUNCTUATION -> break
                }
                i++
            }
            if (open.isNotEmpty()) { // a comparison after all
                for (j in start until minOf(i, tokens.size)) {
                    if (tokens[j].text == "<" || tokens[j].text == ">") partner[j] = -1
                    if (tokens[j].text == ",") around[j] = around[start]
                }
            }
        }
    }

    private fun findClasses(): List<Declaration> {
        val result = ArrayList<Declaration>()
        for (i in tokens.indices) {
            if (tokens[i].text.lowercase() !in CLASS_WORDS || text(i - 1) == ".") continue
            val name = tokens.getOrNull(i + 1)?.takeIf { it.isWord } ?: continue
            val open = (i + 2 until minOf(i + 200, tokens.size)).firstOrNull { tokens[it].text == "{" } ?: continue
            val extends = (i + 2 until open).firstOrNull { tokens[it].matches("extends") }
            result += Declaration(
                kind = Kind.CLASS,
                name = name.text,
                index = i + 1,
                type = extends?.let { typeStartingAt(it + 1) },
                owner = result.filter { i in it.scope }.maxByOrNull { it.scope.first },
                scope = open..closeOf(open),
            )
        }
        return result
    }

    private fun findMembersAndVariables(): List<Declaration> {
        val result = ArrayList<Declaration>()
        for (i in tokens.indices) {
            val token = tokens[i]
            if (!token.isWord) continue
            if (token.type in NOT_NAMES && token.text.lowercase() !in ACCESS_MODES) continue
            val next = text(i + 1)
            val container = around[i]
            val owner = classes.firstOrNull { it.scope.first == container }

            // Enum constants: words directly inside the enum's braces
            if (owner != null && tokens[owner.index - 1].matches("enum")) {
                result += Declaration(Kind.VARIABLE, token.text, i, owner.name, owner, owner.scope)
                continue
            }
            if (next == "(" && owner != null && token.matches(owner.name) && typeEndingAt(i - 1) == null) {
                result += Declaration(Kind.CONSTRUCTOR, token.text, i, owner.name, owner, owner.scope, argumentCount(i + 1))
                continue
            }
            if (next != "(" && next !in AFTER_VARIABLE) continue
            if (next == "(" && owner == null) continue
            if (inQuery(i)) continue
            val type = typeEndingAt(i - 1) ?: continue

            result += when {
                next == "(" -> Declaration(Kind.METHOD, token.text, i, type, owner, owner!!.scope, argumentCount(i + 1))
                owner != null -> Declaration(Kind.VARIABLE, token.text, i, type, owner, owner.scope)
                else -> Declaration(Kind.VARIABLE, token.text, i, type, null, i..endOfLocalScope(i))
            }
        }
        return result
    }

    private fun closeOf(open: Int) = partner[open].takeIf { it >= 0 } ?: tokens.lastIndex

    private fun endOfLocalScope(index: Int): Int {
        val open = around[index]
        if (open < 0) return tokens.lastIndex
        if (tokens[open].text != "(") return closeOf(open)
        // Parameter, for-loop or catch variable: visible in the block or statement after the brackets
        val close = closeOf(open)
        if (text(close + 1) == "{") return closeOf(close + 1)
        return (close + 1..tokens.lastIndex).firstOrNull { tokens[it].text == ";" } ?: tokens.lastIndex
    }

    /** The type whose last token is at [end], such as `Map<Id, Foo>`, `Foo[]` or `Outer.Inner`. */
    private fun typeEndingAt(end: Int): String? {
        var i = end
        if (text(i) == "]") i = if (text(i - 1) == "[") i - 2 else return null
        if (text(i) == ">") i = partnerOf(i) - 1
        val word = tokens.getOrNull(i) ?: return null
        if (!word.isWord || word.type in NOT_TYPES && word.text.lowercase() !in RESERVED_TYPES) return null
        while (text(i - 1) == "." && tokens.getOrNull(i - 2)?.isWord == true) i -= 2
        if (word.matches("user") && text(i - 1).equals("as", ignoreCase = true)) return null // insert as user x;
        return (i..end).joinToString("") { tokens[it].text }
    }

    private fun typeStartingAt(start: Int): String {
        var end = start
        while (text(end + 1) == ".") end += 2
        return (start..minOf(end, tokens.lastIndex)).joinToString("") { tokens[it].text }
    }

    private companion object {
        val NOT_WORDS = setOf(
            ApexTokens.OPERATOR, ApexTokens.STRING, ApexTokens.NUMBER, ApexTokens.ANNOTATION, TokenType.BAD_CHARACTER,
        )
        val NOT_TYPES = setOf(
            ApexTokens.KEYWORD, ApexTokens.CONTROL, ApexTokens.DML, ApexTokens.SOQL, ApexTokens.LITERAL,
        )
        val RESERVED_TYPES = setOf("void", "order", "group") // Order and Group are also standard objects
        val NOT_NAMES = setOf(ApexTokens.KEYWORD, ApexTokens.CONTROL)
        val ACCESS_MODES = setOf("user_mode", "system_mode") // constants of AccessLevel
        val OPENING = setOf("(", "[", "{")
        val CLOSING = mapOf(")" to "(", "]" to "[", "}" to "{")
        val GENERIC_PUNCTUATION = setOf(".", ",", "[", "]")
        val CLASS_WORDS = setOf("class", "interface", "enum")
        val AFTER_VARIABLE = setOf("=", ";", ",", ")", ":", "{")
    }
}
