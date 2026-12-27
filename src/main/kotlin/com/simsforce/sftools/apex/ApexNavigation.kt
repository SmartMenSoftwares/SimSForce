package com.simsforce.sftools.apex

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.FakePsiElement
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.simsforce.sftools.apex.ApexOutline.Declaration
import com.simsforce.sftools.apex.ApexOutline.Kind

// ---------- Go to Declaration (Ctrl+Click, Ctrl+B) ----------

class ApexGotoDeclarationHandler : GotoDeclarationHandler {
    override fun getGotoDeclarationTargets(element: PsiElement?, offset: Int, editor: Editor?): Array<PsiElement>? {
        val file = element?.containingFile as? ApexFile ?: return null
        return asTargets(ApexResolver.resolve(file, element.textRange.startOffset))
    }

    companion object {
        fun asTargets(found: List<PsiElement>): Array<PsiElement>? = when (found.size) {
            0 -> null
            1 -> arrayOf(found.single())
            else -> found.map { ApexChoice(it) }.toTypedArray() // the IDE shows a list to choose from
        }
    }
}

/** A row in the list shown when there are several possible declarations. */
private class ApexChoice(private val target: PsiElement) : FakePsiElement() {
    private val file: PsiFile = target.containingFile

    override fun getParent(): PsiElement = target
    override fun getName(): String = presentableText
    override fun getNavigationElement(): PsiElement = target
    override fun navigate(requestFocus: Boolean) = (target as Navigatable).navigate(requestFocus)

    override fun getPresentableText(): String {
        if (target is PsiFile) return file.name
        val outline = ApexResolver.outline(file)
        val index = outline.indexAt(target.textRange.startOffset)
        val close = if (outline.text(index + 1) == "(") outline.partnerOf(index + 1) else -1
        if (close < 0) return target.text
        return file.text.substring(target.textRange.startOffset, outline.tokens[close].end).replace(Regex("\\s+"), " ")
    }

    override fun getLocationString(): String =
        // For fields: the object's folder, as in objects/Foo__c/fields/Bar__c.field-meta.xml
        if (target is PsiFile) file.virtualFile?.parent?.parent?.name.orEmpty() else file.name
}

object ApexResolver {
    /** A class and the file that contains it. */
    private class ClassRef(val file: PsiFile, val declaration: Declaration)

    /** A declaration and the file that contains it. */
    private class Found(val file: PsiFile, val declaration: Declaration)

    /** A type name, and the place it was written, which decides which inner classes it can see. */
    private class TypeRef(val name: String, val file: PsiFile, val index: Int)

    fun outline(file: PsiFile): ApexOutline = CachedValuesManager.getCachedValue(file) {
        CachedValueProvider.Result.create(ApexOutline(file.text, isQuery = file is SoqlFile), file)
    }

    fun resolve(file: PsiFile, offset: Int): List<PsiElement> {
        val outline = outline(file)
        val index = outline.indexAt(offset)
        val token = outline.tokens.getOrNull(index)?.takeIf { it.isWord } ?: return emptyList()
        val afterDot = outline.text(index - 1) == "."
        if (!afterDot && token.type in setOf(ApexTokens.KEYWORD, ApexTokens.CONTROL, ApexTokens.LITERAL)) return emptyList()

        // Clicking a declaration itself: stay there
        if (outline.declarations.any { it.index == index }) return listOfNotNull(file.findElementAt(offset))

        if (token.type == ApexTokens.CUSTOM_FIELD) return resolveCustomName(file, index)

        // Plain words in a SOQL query are standard fields or objects; only :bound values are Apex
        if (outline.inQuery(index) && outline.text(outline.startOfChain(index) - 1) != ":") {
            return if (outline.text(index - 1).equals("from", ignoreCase = true)) objectFiles(file, token.text) else emptyList()
        }

        val found = resolveName(file, index, 0)
        if (found.isNotEmpty()) return found.mapNotNull { it.file.findElementAt(outline(it.file).tokens[it.declaration.index].offset) }
        return if (!afterDot && outline.text(index + 1) != "(") objectFiles(file, token.text) else emptyList()
    }

    // ---------- Names in LWC imports ----------

    /** The methods called [method] in the project's class [className], for @salesforce/apex/Class.method. */
    fun methods(from: PsiFile, className: String, method: String): List<PsiElement> {
        val owner = classIn(projectFiles(from, "$className.cls"), className) ?: return emptyList()
        return members(owner, method).filter { it.declaration.kind == Kind.METHOD }
            .mapNotNull { it.file.findElementAt(outline(it.file).tokens[it.declaration.index].offset) }
    }

    /**
     * The metadata file for @salesforce/schema/Object, Object.Field or Object.Lookup__r.Field. Opens the object
     * when the field has no file, as for standard fields. The object that a lookup points to is not known.
     */
    fun schema(from: PsiFile, path: List<String>): List<PsiElement> {
        if (path.size == 1) return objectFiles(from, path[0])
        val fields = projectFiles(from, "${path.last()}.field-meta.xml")
        if (path.size > 2) return fields
        return fields.filter { it.virtualFile?.parent?.parent?.name.equals(path[0], ignoreCase = true) }
            .ifEmpty { objectFiles(from, path[0]) }
    }

    // ---------- Names in Apex code ----------

    private fun resolveName(file: PsiFile, index: Int, depth: Int): List<Found> {
        if (depth > MAX_DEPTH) return emptyList()
        val outline = outline(file)
        val name = outline.text(index) ?: return emptyList()
        val isCall = outline.text(index + 1) == "("

        val chainStart = outline.startOfChain(index)
        if (outline.text(chainStart - 1).equals("new", ignoreCase = true) && outline.text(chainStart - 2) != ".") {
            val typeName = (chainStart..index).joinToString("") { outline.text(it)!! }
            val type = findClass(TypeRef(typeName, file, index)) ?: return emptyList()
            val constructors = members(type, name).filter { it.declaration.kind == Kind.CONSTRUCTOR }
            if (isCall && constructors.isNotEmpty()) return byArgumentCount(constructors, outline, index)
            return listOf(Found(type.file, type.declaration))
        }

        if (outline.text(index - 1) == ".") {
            val member = receiverClass(file, index - 2, depth + 1)
                ?.let { pickMember(members(it, name), isCall, outline, index) }.orEmpty()
            if (member.isNotEmpty() || isCall) return member
            // A namespaced type, such as ApexPages.StandardSetController
            val typeName = (chainStart..index).joinToString("") { outline.text(it)!! }
            return listOfNotNull(findClass(TypeRef(typeName, file, index))?.let { Found(it.file, it.declaration) })
        }

        if (isCall) {
            for (owner in enclosingClasses(file, index)) {
                val methods = pickMember(members(owner, name), true, outline, index)
                if (methods.isNotEmpty()) return methods
            }
            return emptyList()
        }

        // Apex ignores case, so `QueryService queryService` makes both spellings match the variable.
        // Prefer the variable only when the spelling matches, or when there is no such class.
        val variable = findVariable(file, index, name)
        if (variable != null && variable.declaration.name == name) return listOf(variable)
        val type = findClass(TypeRef(name, file, index))
        return listOfNotNull(type?.let { Found(it.file, it.declaration) } ?: variable)
    }

    private fun findVariable(file: PsiFile, index: Int, name: String): Found? {
        outline(file).localAt(index, name)?.let { return Found(file, it) }
        return enclosingClasses(file, index).firstNotNullOfOrNull { owner ->
            members(owner, name).firstOrNull { it.declaration.kind == Kind.VARIABLE }
        }
    }

    private fun pickMember(members: List<Found>, isCall: Boolean, outline: ApexOutline, index: Int): List<Found> =
        if (isCall) byArgumentCount(members.filter { it.declaration.kind == Kind.METHOD }, outline, index)
        else members.filter { it.declaration.kind == Kind.VARIABLE || it.declaration.kind == Kind.CLASS }.take(1)

    private fun byArgumentCount(overloads: List<Found>, outline: ApexOutline, index: Int): List<Found> {
        val count = outline.argumentCount(index + 1)
        return overloads.filter { it.declaration.parameterCount == count }.ifEmpty { overloads }
    }

    // ---------- Types ----------

    /** The class of the expression that ends at token [end], for example `foo`, `this`, `a.b()` or `list[0]`. */
    private fun receiverClass(file: PsiFile, end: Int, depth: Int): ClassRef? {
        val outline = outline(file)
        val token = outline.tokens.getOrNull(end) ?: return null
        val enclosing = enclosingClasses(file, end).firstOrNull()
        if (token.matches("this")) return enclosing
        if (token.matches("super")) return enclosing?.let { parentOf(it) }
        if (token.isWord) {
            // A class used directly, as in TestDataFactory.create()
            resolveName(file, end, depth).firstOrNull { it.declaration.kind == Kind.CLASS }
                ?.let { return ClassRef(it.file, it.declaration) }
        }
        return expressionType(file, end, depth)?.let { findClass(it) }
    }

    private fun expressionType(file: PsiFile, end: Int, depth: Int): TypeRef? {
        if (depth > MAX_DEPTH) return null
        val outline = outline(file)
        val token = outline.tokens.getOrNull(end) ?: return null
        return when {
            token.isWord -> resolveName(file, end, depth + 1).firstOrNull()?.let { typeOf(it) }
            token.text == "]" -> expressionType(file, outline.partnerOf(end) - 1, depth + 1)?.let { elementType(it) }
            token.text == ")" -> {
                val name = outline.partnerOf(end) - 1
                val nameToken = outline.tokens.getOrNull(name)?.takeIf { it.isWord } ?: return null
                // someList.get(0) and someMap.get(key)
                val element = if (nameToken.matches("get") && outline.text(name - 1) == ".") {
                    expressionType(file, name - 2, depth + 1)?.let { elementType(it) }
                } else null
                element ?: resolveName(file, name, depth + 1).firstOrNull()?.let { typeOf(it) }
            }
            else -> null
        }
    }

    private fun typeOf(found: Found): TypeRef? = when (found.declaration.kind) {
        Kind.CLASS, Kind.CONSTRUCTOR -> TypeRef(found.declaration.name, found.file, found.declaration.index)
        else -> found.declaration.type?.let { TypeRef(it, found.file, found.declaration.index) }
    }

    /** Foo for List<Foo> and Foo[]; the value type for Map<Id, Foo>. */
    private fun elementType(type: TypeRef): TypeRef? {
        val name = type.name
        if (name.endsWith("[]")) return TypeRef(name.removeSuffix("[]"), type.file, type.index)
        val start = name.indexOf('<')
        if (start < 0) return null
        var arguments = name.substring(start + 1, name.length - 1)
        if (name.startsWith("Map<", ignoreCase = true)) arguments = arguments.substringAfter(',') // keys are never generic
        return TypeRef(arguments, type.file, type.index)
    }

    private fun findClass(type: TypeRef): ClassRef? {
        if (type.name.endsWith("[]")) return null
        val parts = type.name.substringBefore('<').split('.')
        var current = enclosingClasses(type.file, type.index).firstNotNullOfOrNull { outer ->
            if (outer.declaration.name.equals(parts[0], ignoreCase = true)) outer else innerClass(outer, parts[0])
        } ?: classIn(projectFiles(type.file, "${parts[0]}.cls"), parts[0])
            ?: standardClass(type.file, "System", parts[0])
        for (part in parts.drop(1)) current = current?.let { innerClass(it, part) }
        return current ?: when (parts.size) {
            1 -> standardClass(type.file, "Schema", parts[0])
            2 -> standardClass(type.file, parts[0], parts[1])
            else -> null
        }
    }

    private fun innerClass(outer: ClassRef, name: String): ClassRef? =
        members(outer, name).firstOrNull { it.declaration.kind == Kind.CLASS }?.let { ClassRef(it.file, it.declaration) }

    /**
     * A built-in Salesforce class. The Salesforce extension for VS Code generates declarations for these in
     * .sfdx/tools/<api version>/StandardApexLibrary/<namespace>/<class>.cls
     */
    private fun standardClass(from: PsiFile, namespace: String, name: String): ClassRef? {
        val location = "/StandardApexLibrary/$namespace/$name.cls"
        val files = filesNamed(from, "$name.cls") { it.path.endsWith(location, ignoreCase = true) }
        return classIn(files.sortedByDescending { it.virtualFile.path }, name) // newest API version first
    }

    private fun classIn(files: List<PsiFile>, name: String): ClassRef? =
        files.firstNotNullOfOrNull { file ->
            outline(file).classes.firstOrNull { it.owner == null && it.name.equals(name, ignoreCase = true) }
                ?.let { ClassRef(file, it) }
        }

    /** Members with this name in the class, or else in the nearest parent class that has any. */
    private fun members(owner: ClassRef, name: String): List<Found> {
        var current: ClassRef? = owner
        repeat(MAX_DEPTH) {
            val ref = current ?: return emptyList()
            val matches = outline(ref.file).membersOf(ref.declaration).filter { it.name.equals(name, ignoreCase = true) }
            if (matches.isNotEmpty()) return matches.map { Found(ref.file, it) }
            current = parentOf(ref)
        }
        return emptyList()
    }

    private fun parentOf(ref: ClassRef): ClassRef? {
        val parent = ref.declaration.type ?: return null
        // Look from outside the class body, so a class is not searched for its own parent
        return findClass(TypeRef(parent, ref.file, ref.declaration.index))
            ?.takeIf { it.declaration !== ref.declaration }
    }

    private fun enclosingClasses(file: PsiFile, index: Int): List<ClassRef> =
        generateSequence(outline(file).classAround(index)) { it.owner }.map { ClassRef(file, it) }.toList()

    // ---------- Custom objects and fields (metadata files) ----------

    private fun resolveCustomName(file: PsiFile, index: Int): List<PsiElement> {
        val outline = outline(file)
        val afterDot = outline.text(index - 1) == "."
        val name = outline.text(index)!!.replace(Regex("__r$", RegexOption.IGNORE_CASE), "__c")

        if (!afterDot) {
            objectFiles(file, name).takeIf { it.isNotEmpty() }?.let { return it }
            customMetadataRecords(file, name).takeIf { it.isNotEmpty() }?.let { return it }
        }

        val fields = projectFiles(file, "$name.field-meta.xml")
        val owner = when {
            afterDot -> receiverObject(file, index - 2)
            outline.inQuery(index) -> outline.queriedObject(index)
            // Named argument: new Foo__c(Bar__c = 1)
            outline.text(index + 1) == "=" -> constructedObject(outline, index)
            else -> null
        }
        val fieldMatches = fields.filter { owner == null || it.virtualFile?.parent?.parent?.name.equals(owner, ignoreCase = true) }
        if (fieldMatches.isNotEmpty()) return fieldMatches
        if (afterDot) {
            objectFiles(file, name).takeIf { it.isNotEmpty() }?.let { return it }
            customMetadataRecords(file, name).takeIf { it.isNotEmpty() }?.let { return it }
        }
        return objectFiles(file, name).ifEmpty { customMetadataRecords(file, name) }
    }

    /** The object type of the expression before the dot, or null when it is not known. */
    private fun receiverObject(file: PsiFile, end: Int): String? {
        val token = outline(file).tokens.getOrNull(end) ?: return null
        if (token.type == ApexTokens.CUSTOM_FIELD) {
            if (outline(file).text(end - 1) == "." || token.text.endsWith("__r", ignoreCase = true)) return null
            return token.text // Foo__c.Bar__c
        }
        return expressionType(file, end, 0)?.name?.takeIf { type ->
            '<' !in type && '[' !in type && !type.equals("SObject", ignoreCase = true)
        }
    }

    private fun constructedObject(outline: ApexOutline, index: Int): String? {
        var i = index
        while (i >= 0) {
            when (outline.text(i)) {
                ")", "]", "}" -> i = outline.partnerOf(i)
                "(" -> return outline.text(i - 1)?.takeIf { outline.text(i - 2).equals("new", ignoreCase = true) }
                "{", ";" -> return null
            }
            i--
        }
        return null
    }

    private fun objectFiles(from: PsiFile, name: String) = projectFiles(from, "$name.object-meta.xml")

    /** Custom metadata type/record files for __mdt names (objects/...__mdt.object-meta.xml or customMetadata/...md-meta.xml). */
    private fun customMetadataRecords(from: PsiFile, name: String): List<PsiElement> {
        if (!name.endsWith("__mdt", ignoreCase = true)) return emptyList()
        val project = from.project
        val scope = GlobalSearchScope.projectScope(project)
        val manager = PsiManager.getInstance(project)
        val out = linkedSetOf<PsiFile>()

        fun add(vf: VirtualFile) {
            if (TOOL_FOLDERS.any { it in vf.path }) return
            manager.findFile(vf)?.let { out += it }
        }

        // Type definition can also live as <name>.md-meta.xml in some layouts.
        for (vf in FilenameIndex.getVirtualFilesByName("$name.md-meta.xml", false, scope)) add(vf)

        // Records live as customMetadata/<Type>.<Record>.md-meta.xml.
        val prefix = "$name."
        for (root in com.intellij.openapi.roots.ProjectRootManager.getInstance(project).contentRoots) {
            collectMdtRecords(root, prefix, out, manager)
        }
        return out.toList()
    }

    private fun collectMdtRecords(root: VirtualFile, prefix: String, out: MutableSet<PsiFile>, manager: PsiManager) {
        if (!root.isValid) return
        val name = root.name
        if (name.startsWith(".")) return
        if (root.isDirectory) {
            if (name == "customMetadata") {
                for (child in root.children) {
                    if (!child.isDirectory && child.name.startsWith(prefix, ignoreCase = true) && child.name.endsWith(".md-meta.xml", ignoreCase = true)) {
                        if (TOOL_FOLDERS.any { it in child.path }) continue
                        manager.findFile(child)?.let { out += it }
                    }
                }
                return
            }
            for (child in root.children) collectMdtRecords(child, prefix, out, manager)
        }
    }

    /** Source files with this name, ignoring the copies that tools keep in hidden folders. */
    private fun projectFiles(from: PsiFile, name: String): List<PsiFile> =
        filesNamed(from, name) { file -> TOOL_FOLDERS.none { it in file.path } }

    private fun filesNamed(from: PsiFile, name: String, accept: (VirtualFile) -> Boolean): List<PsiFile> {
        val project = from.project
        val scope = GlobalSearchScope.projectScope(project)
        fun find(caseSensitive: Boolean): List<VirtualFile> =
            FilenameIndex.getVirtualFilesByName(name, caseSensitive, scope).filter(accept)
        val files = find(true).ifEmpty { find(false) }
        return files.mapNotNull { PsiManager.getInstance(project).findFile(it) }
    }

    private const val MAX_DEPTH = 12
    private val TOOL_FOLDERS = listOf("/.sfdx/", "/.sf/", "/.history/")
}
