package com.simsforce.sftools

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import com.simsforce.sftools.apex.ApexGotoDeclarationHandler
import com.simsforce.sftools.apex.ApexResolver

// ---------- Go to Declaration (Ctrl+Click, Ctrl+B) from an {expression} in an LWC template ----------

class LwcGotoDeclarationHandler : GotoDeclarationHandler {
    override fun getGotoDeclarationTargets(element: PsiElement?, offset: Int, editor: Editor?): Array<PsiElement>? {
        if (element == null || !LwcTemplate.contains(element)) return null
        // onclick={...} and style={...} are parsed as JavaScript and CSS inside the HTML
        val injection = InjectedLanguageManager.getInstance(element.project)
        val hostOffset = if (injection.isInjectedFragment(element.containingFile)) {
            injection.injectedToHost(element, offset)
        } else offset
        val template = injection.getTopLevelFile(element) ?: return null
        return LwcResolver.resolve(template, hostOffset)?.let { arrayOf(it) }
    }
}

/**
 * Go to Declaration from the path of an import in a component's script: "c/myModule",
 * "@salesforce/apex/MyClass.myMethod" and "@salesforce/schema/Object__c.Field__c".
 * Also from the names imported out of "c/myModule".
 */
class LwcImportGotoDeclarationHandler : GotoDeclarationHandler {
    override fun getGotoDeclarationTargets(element: PsiElement?, offset: Int, editor: Editor?): Array<PsiElement>? {
        val script = element?.containingFile?.originalFile?.virtualFile ?: return null
        if (script.extension !in SCRIPT_TYPES) return null
        if (generateSequence(script.parent) { it.parent }.none { it.name == "lwc" }) return null
        val project = element.project

        SALESFORCE.matchEntire(element.text)?.let { match ->
            if (DumbService.isDumb(project)) return null
            val path = match.groupValues[2].split('.')
            val found = when {
                match.groupValues[1] == "schema" -> ApexResolver.schema(element.containingFile, path)
                // A namespace can come first: ns.MyClass.myMethod
                path.size > 1 -> ApexResolver.methods(element.containingFile, path[path.size - 2], path.last())
                else -> emptyList()
            }
            return ApexGotoDeclarationHandler.asTargets(found)
        }

        val targets = MODULE.matchEntire(element.text)?.let { LwcModules.component(project, script, it.groupValues[1]) }
            ?: return importedName(element)?.let { arrayOf(it) }
        return targets.mapNotNull { PsiManager.getInstance(project).findFile(it) }
            .takeIf { it.isNotEmpty() }?.toTypedArray()
    }

    /** Where a name from import { name } from "c/myModule" is defined, for the import itself and for uses of the name. */
    private fun importedName(element: PsiElement): PsiElement? {
        val file = element.containingFile
        if (!NAME.matches(element.text) || "c/" !in file.text) return null
        val offset = element.textRange.startOffset
        val script = LwcScript(file.text)
        for (statement in script.imports) {
            if (!statement.source.startsWith("c/")) continue
            val name = statement.names.firstOrNull { offset == it.offset || offset == it.localOffset }
                ?: statement.names.firstOrNull { it.local == element.text }
                    ?.takeIf { !script.isProperty(offset) && refersToImport(element, statement.range) }
                ?: continue
            return LwcModules.definition(file, statement.source, name.name)
        }
        return null
    }

    /** False for declarations and object keys, and for a local variable or parameter that has the same name. */
    private fun refersToImport(element: PsiElement, statement: IntRange): Boolean {
        val references = element.parent?.references.orEmpty()
        val targets = references.flatMap { reference ->
            if (reference is PsiPolyVariantReference) reference.multiResolve(false).mapNotNull { it.element }
            else listOfNotNull(reference.resolve())
        }
        return references.isNotEmpty() &&
            targets.none { it.containingFile == element.containingFile && it.textRange.startOffset !in statement }
    }

    private companion object {
        val SCRIPT_TYPES = LwcModules.SCRIPT_TYPES
        val SALESFORCE = Regex("""['"]@salesforce/(apex|apexContinuation|schema)/([\w.]+)['"]""")
        val MODULE = Regex("""['"]c/(\w+)['"]""")
        val NAME = Regex("""[\w$]+""")
    }
}

/** Finds the scripts that imports refer to, and the names they export. */
object LwcModules {
    val SCRIPT_TYPES = listOf("js", "ts")
    private const val MAX_DEPTH = 8

    /** The script of c/[name], preferring the lwc folder that [from] is in. */
    fun component(project: Project, from: VirtualFile, name: String): List<VirtualFile> {
        val lwc = generateSequence(from.parent) { it.parent }.firstOrNull { it.name == "lwc" }
        val nearby = lwc?.findChild(name)?.let { folder -> SCRIPT_TYPES.firstNotNullOfOrNull { folder.findChild("$name.$it") } }
        if (nearby != null) return listOf(nearby)
        // A project can have several package folders, each with its own lwc folder
        if (DumbService.isDumb(project)) return emptyList()
        return SCRIPT_TYPES
            .flatMap { FilenameIndex.getVirtualFilesByName("$name.$it", GlobalSearchScope.projectScope(project)) }
            .filter { it.parent?.name == name && it.parent?.parent?.name == "lwc" }
    }

    /** Where [name], imported by [from] out of [source], is defined. Follows names that a module passes on from another. */
    fun definition(from: PsiFile, source: String, name: String, depth: Int = 0): PsiElement? {
        if (depth > MAX_DEPTH) return null
        val psiManager = PsiManager.getInstance(from.project)
        return scripts(from, source).mapNotNull { psiManager.findFile(it) }.firstNotNullOfOrNull { module ->
            val script = LwcScript(module.text)
            script.exportedDeclaration(name)?.let { return@firstNotNullOfOrNull module.findElementAt(it) }

            val passedOn = script.exports.firstNotNullOfOrNull { list -> list.names.firstOrNull { it.local == name }?.let { list to it } }
            if (passedOn != null) {
                val (list, export) = passedOn
                val original = if (list.source.isNotEmpty()) definition(module, list.source, export.name, depth + 1)
                else script.declaration(export.name)?.let { module.findElementAt(it) }
                    ?: script.imports.firstNotNullOfOrNull { statement ->
                        statement.names.firstOrNull { it.local == export.name }
                            ?.let { definition(module, statement.source, it.name, depth + 1) }
                    }
                return@firstNotNullOfOrNull original ?: module.findElementAt(export.offset)
            }
            script.exportAll.firstNotNullOfOrNull { definition(module, it, name, depth + 1) }
        }
    }

    private fun scripts(from: PsiFile, source: String): List<VirtualFile> {
        val file = from.originalFile.virtualFile ?: return emptyList()
        if (source.startsWith("c/")) return component(from.project, file, source.removePrefix("c/"))
        if (!source.startsWith(".")) return emptyList()
        return (listOf("") + SCRIPT_TYPES.map { ".$it" })
            .mapNotNull { file.parent?.findFileByRelativePath(source + it) }
            .filter { !it.isDirectory }.take(1)
    }
}

object LwcResolver {
    fun resolve(template: PsiFile, offset: Int): PsiElement? {
        val name = rootNameAt(template.text, offset) ?: return null
        return loopVariable(template, offset, name) ?: componentMember(template, name)
    }

    /** True when an {expression} in [template] reads [name] from the component, not from a loop variable. */
    fun readsMember(template: PsiFile, name: String): Boolean {
        val text = template.text
        return generateSequence(text.indexOf(name)) { text.indexOf(name, it + name.length) }
            .takeWhile { it >= 0 }
            .any { offset ->
                rootNameAt(text, offset) == name &&
                    PsiTreeUtil.getParentOfType(template.findElementAt(offset), PsiComment::class.java, false) == null &&
                    loopVariable(template, offset, name) == null
            }
    }

    /**
     * The name at [offset] if it is the first one in an {expression}: `row` in {row.name}.
     * Later names, such as `name`, are properties of data that the template and component do not declare.
     */
    private fun rootNameAt(text: String, offset: Int): String? {
        if (offset !in 0..text.length) return null
        var start = offset
        var end = offset
        while (start > 0 && isNamePart(text[start - 1])) start--
        while (end < text.length && isNamePart(text[end])) end++
        if (start == end || text[start].isDigit()) return null

        val open = text.lastIndexOfAny(charArrayOf('{', '}'), start - 1)
        val close = text.indexOfAny(charArrayOf('{', '}'), end)
        if (open < 0 || text[open] != '{' || close < 0 || text[close] != '}') return null
        if (text.substring(open, start).trimEnd().endsWith('.')) return null
        return text.substring(start, end)
    }

    private fun isNamePart(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'

    /** A name that an enclosing tag declares with for:item, for:index, iterator:name or lwc:slot-data. */
    private fun loopVariable(template: PsiFile, offset: Int, name: String): PsiElement? {
        val leaf = template.findElementAt(offset) ?: return null
        var tag = PsiTreeUtil.getParentOfType(leaf, XmlTag::class.java)
        // The list itself, as in for:each={rows}, is read outside the loop
        val attribute = PsiTreeUtil.getParentOfType(leaf, XmlAttribute::class.java)?.name.orEmpty()
        if (attribute == "for:each" || attribute.startsWith("iterator:")) tag = tag?.parentTag

        for (scope in generateSequence(tag) { it.parentTag }) {
            for (declared in scope.attributes) {
                val target = when {
                    declared.name in VARIABLE_DIRECTIVES && declared.value == name -> declared.valueElement?.valueTextRange
                    // HTML ignores case in attribute names
                    declared.name.equals("iterator:$name", ignoreCase = true) -> declared.nameElement.textRange
                    else -> null
                } ?: continue
                return template.findElementAt(target.startOffset)
            }
        }
        return null
    }

    private fun componentMember(template: PsiFile, name: String): PsiElement? {
        val file = template.originalFile.virtualFile ?: return null
        val folder = file.parent ?: return null
        // A component can have several templates, but its class is always named after the folder
        val script = listOf(file.nameWithoutExtension, folder.name)
            .flatMap { listOf("$it.js", "$it.ts") }
            .firstNotNullOfOrNull { folder.findChild(it) } ?: return null
        val source = PsiManager.getInstance(template.project).findFile(script) ?: return null
        return LwcScript(source.text).find(name)?.let { source.findElementAt(it) }
    }

    private val VARIABLE_DIRECTIVES = setOf("for:item", "for:index", "lwc:slot-data")
}

/** Finds the members of the component class, and the imports and exports, in a JavaScript or TypeScript file, by reading code patterns. */
class LwcScript(private val source: String) {
    private class Token(val text: String, val offset: Int, val startsLine: Boolean) {
        val isWord get() = text[0].isLetter() || text[0] == '_' || text[0] == '$' || text[0] == '#'
    }

    private class Member(val name: String, val offset: Int, val isSetter: Boolean)

    private val tokens = tokenize()
    private val partners = matchBrackets()
    private val members = classBody()?.let { readMembers(it) }.orEmpty()

    /** `name as local`; without `as`, both are the same. */
    class ImportedName(val name: String, val offset: Int, val local: String, val localOffset: Int)

    /** The names in the { } of an import or export, and the module after `from`, or "" when there is none. */
    class NameList(val names: List<ImportedName>, val source: String, val range: IntRange)

    val imports = mutableListOf<NameList>()
    val exports = mutableListOf<NameList>()

    /** Modules in export * from "module". */
    val exportAll = mutableListOf<String>()
    private val declared = mutableMapOf<String, Int>()
    private val exportedNames = mutableSetOf<String>()

    init {
        readModule()
    }

    /** Where a top-level variable, function or class is declared. */
    fun declaration(name: String): Int? = declared[name]

    fun exportedDeclaration(name: String): Int? = declared[name].takeIf { name in exportedNames }

    /** True for the name in object.name, but not in ...name. */
    fun isProperty(offset: Int): Boolean {
        val index = tokens.indexOfFirst { it.offset == offset }
        return text(index - 1) == "." && text(index - 2) != "."
    }

    private fun readModule() {
        var exported = false
        fun declare(index: Int) {
            val token = tokens.getOrNull(index)?.takeIf { it.isWord } ?: return
            declared.putIfAbsent(token.text, token.offset)
            if (exported) exportedNames += token.text
        }
        var i = 0
        while (i < tokens.size) {
            when (text(i)) {
                "import" -> if (text(i + 1) != "(" && text(i + 1) != ".") {
                    var end = i + 1
                    var names = emptyList<ImportedName>()
                    while (end < tokens.size && text(end) != "from" && text(end) != ";" && !isString(end)) {
                        if (text(end) == "{") names = namesIn(end)
                        end = if (text(end) == "{") after(end) else end + 1
                    }
                    if (text(end) == "from") imports += nameList(names, i, end)
                    i = end
                }
                "export" -> {
                    exported = text(i + 1) != "default"
                    if (text(i + 1) == "{") {
                        exports += nameList(namesIn(i + 1), i, after(i + 1))
                        exported = false
                    } else if (text(i + 1) == "*") {
                        if (text(i + 2) == "from") exportAll += unquoted(i + 3)
                        exported = false
                    }
                }
                "const", "let", "var" -> {
                    i = readVariables(i + 1) { declare(it) }
                    exported = false
                    continue
                }
                "function", "class" -> {
                    declare(if (text(i + 1) == "*") i + 2 else i + 1)
                    exported = false
                }
            }
            i = if (text(i) in OPENING) after(i) else i + 1
        }
    }

    /** Reads `a = 1, { b, c: d } = e` from [start] and returns the index after it. */
    private fun readVariables(start: Int, declare: (Int) -> Unit): Int {
        var i = start
        var atName = true
        while (i < tokens.size) {
            val token = tokens[i]
            if (token.text == ";") return i + 1
            if (!atName && token.startsLine && token.isWord && !continues(i - 1)) return i
            if (atName && token.text in OPENING) {
                (i + 1 until after(i) - 1).filter { text(it - 1) in BEFORE_VARIABLE && text(it + 1) != ":" }.forEach(declare)
            } else if (atName) {
                declare(i)
            }
            atName = token.text == ","
            i = if (token.text in OPENING) after(i) else i + 1
        }
        return i
    }

    private fun namesIn(open: Int): List<ImportedName> {
        val names = mutableListOf<ImportedName>()
        var i = open + 1
        while (i < after(open) - 1) {
            val name = tokens[i]
            val local = if (text(i + 1) == "as") tokens.getOrNull(i + 2) ?: name else name
            if (name.isWord) names += ImportedName(name.text, name.offset, local.text, local.offset)
            i += if (local !== name) 3 else 1
        }
        return names
    }

    /** [from] is where the word `from` is, if there is one. */
    private fun nameList(names: List<ImportedName>, start: Int, from: Int): NameList {
        val source = if (text(from) == "from") unquoted(from + 1) else ""
        val end = tokens.getOrNull(from)?.offset ?: this.source.length
        return NameList(names, source, tokens[start].offset..end)
    }

    private fun isString(index: Int) = text(index)?.let { it[0] == '"' || it[0] == '\'' } == true

    private fun unquoted(index: Int) = text(index)?.takeIf { isString(index) }?.trim('"', '\'').orEmpty()

    /** Where [name] is declared. For a getter and setter pair, the getter, since that is what a template reads. */
    fun find(name: String): Int? {
        val matches = members.filter { it.name == name }
        return (matches.firstOrNull { !it.isSetter } ?: matches.firstOrNull())?.offset ?: assignment(name)
    }

    /** True when the name at [offset] declares a member of the component class, or is a field set with this.name = ... */
    fun isMember(offset: Int): Boolean = members.any { it.offset == offset } ||
        tokens.indexOfFirst { it.offset == offset }.let { it >= 0 && text(it - 1) == "." && text(it - 2) == "this" }

    /** A field that is only set, as in this.total = 0. */
    private fun assignment(name: String): Int? = tokens.indices.firstOrNull { i ->
        tokens[i].text == name && text(i - 1) == "." && text(i - 2) == "this" && text(i + 1) == "=" &&
            text(i + 2) != "="
    }?.let { tokens[it].offset }

    private fun text(index: Int) = tokens.getOrNull(index)?.text

    /** The index of the { that opens the component class. */
    private fun classBody(): Int? {
        val classes = tokens.indices.filter { text(it) == "class" && text(it - 1) != "." && tokens.getOrNull(it + 1)?.text != ":" }
        val exported = tokens.indices.firstOrNull { text(it) == "export" && text(it + 1) == "default" }?.let { text(it + 2) }
        var i = classes.firstOrNull { text(it - 1) == "default" }
            ?: classes.firstOrNull { text(it + 1) == exported }
            ?: classes.firstOrNull() ?: return null
        while (i < tokens.size && text(i) != "{") i = if (text(i) == "(") after(i) else i + 1
        return i.takeIf { it < tokens.size }
    }

    private fun readMembers(open: Int): List<Member> {
        val end = partners[open] ?: tokens.size
        val found = mutableListOf<Member>()
        var i = open + 1
        while (i < end) {
            // Decorators: @api, @wire(getRecord, { ... })
            while (text(i) == "@") {
                i += 2
                while (text(i) == ".") i += 2
                if (text(i) == "(") i = after(i)
            }
            // A word such as `get` is a modifier only when a name follows it
            var isSetter = false
            while (i + 1 < end && text(i) in MODIFIERS && (tokens[i + 1].isWord || text(i + 1) in NAME_STARTS)) {
                isSetter = text(i) == "set"
                i++
            }
            if (text(i) == "*") i++
            val token = tokens.getOrNull(i)?.takeIf { i < end } ?: break
            if (token.isWord) found += Member(token.text, token.offset, isSetter)
            i = endOfMember(i, end)
        }
        return found
    }

    /** The index after the member whose name is at [start]. */
    private fun endOfMember(start: Int, end: Int): Int {
        if (text(start) == ";") return start + 1
        if (text(start) == "{") return after(start) // static { ... }
        var i = if (text(start) in OPENING) after(start) else start + 1 // [computed]() { ... }
        val isMethod = text(i) == "(" || text(i) == "<"
        while (i < end) {
            val token = tokens[i]
            when {
                token.text == ";" -> return i + 1
                isMethod && token.text == "{" -> return after(i)
                // A field without a semicolon ends where the next line starts a new member
                token.startsLine && (token.isWord || token.text == "@") && !continues(i - 1) -> return i
                else -> i = if (token.text in OPENING) after(i) else i + 1
            }
        }
        return end
    }

    /** True when a line cannot end after this token: `total =` or `a +`. */
    private fun continues(index: Int) = text(index)?.let { it.length == 1 && it[0] in "=+-*/%&|^<>?:,.!~" } == true

    private fun after(open: Int) = (partners[open] ?: tokens.size) + 1

    private fun matchBrackets(): Map<Int, Int> {
        val result = mutableMapOf<Int, Int>()
        val stack = ArrayDeque<Int>()
        tokens.forEachIndexed { i, token ->
            if (token.text in OPENING) stack.addLast(i)
            else if (token.text in CLOSING && stack.isNotEmpty()) result[stack.removeLast()] = i
        }
        return result
    }

    // ---------- Tokens. Comments are dropped; a string, template or regular expression is one token. ----------

    private fun tokenize(): List<Token> {
        val result = mutableListOf<Token>()
        var i = 0
        var startsLine = true
        while (i < source.length) {
            val c = source[i]
            val end = when {
                c == '\n' -> { startsLine = true; i++; continue }
                c.isWhitespace() -> { i++; continue }
                source.startsWith("//", i) -> { i = indexOrEnd("\n", i); continue }
                source.startsWith("/*", i) -> { i = minOf(indexOrEnd("*/", i + 2) + 2, source.length); continue }
                c == '\'' || c == '"' -> endOfString(i)
                c == '`' -> endOfTemplate(i)
                c == '/' && startsRegex(result.lastOrNull()) -> endOfRegex(i)
                isNamePart(c) || c == '#' -> {
                    var j = i + 1
                    while (j < source.length && isNamePart(source[j])) j++
                    j
                }
                else -> i + 1
            }
            result += Token(source.substring(i, end), i, startsLine)
            startsLine = false
            i = end
        }
        return result
    }

    private fun isNamePart(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'

    private fun indexOrEnd(text: String, from: Int) = source.indexOf(text, from).let { if (it < 0) source.length else it }

    private fun endOfString(start: Int): Int {
        var i = start + 1
        while (i < source.length && source[i] != source[start] && source[i] != '\n') i += if (source[i] == '\\') 2 else 1
        return minOf(i + 1, source.length)
    }

    private fun endOfTemplate(start: Int): Int {
        var i = start + 1
        while (i < source.length && source[i] != '`') {
            i = when {
                source[i] == '\\' -> i + 2
                source.startsWith("\${", i) -> endOfPlaceholder(i + 2)
                else -> i + 1
            }
        }
        return minOf(i + 1, source.length)
    }

    private fun endOfPlaceholder(start: Int): Int {
        var i = start
        var depth = 1
        while (i < source.length) {
            when (source[i]) {
                '\'', '"' -> { i = endOfString(i); continue }
                '`' -> { i = endOfTemplate(i); continue }
                '{' -> depth++
                '}' -> if (--depth == 0) return i + 1
            }
            i++
        }
        return source.length
    }

    /** A slash divides after a value, and starts a regular expression anywhere else. */
    private fun startsRegex(previous: Token?): Boolean {
        val text = previous?.text ?: return true
        return text in setOf("return", "typeof", "case") || text.length == 1 && text[0] in "(,=:[!&|?{};+-*%<>~^"
    }

    private fun endOfRegex(start: Int): Int {
        var i = start + 1
        var inBrackets = false
        while (i < source.length && source[i] != '\n') {
            when (source[i]) {
                '\\' -> i++
                '[' -> inBrackets = true
                ']' -> inBrackets = false
                '/' -> if (!inBrackets) return i + 1
            }
            i++
        }
        return minOf(i, source.length)
    }

    private companion object {
        val OPENING = setOf("(", "[", "{")
        val CLOSING = setOf(")", "]", "}")
        val BEFORE_VARIABLE = setOf("{", "[", ",", ":", ".")
        val NAME_STARTS = setOf("*", "[", "{")
        val MODIFIERS = setOf(
            "static", "async", "get", "set",
            "public", "private", "protected", "readonly", "declare", "override", "abstract", "accessor",
        )
    }
}
