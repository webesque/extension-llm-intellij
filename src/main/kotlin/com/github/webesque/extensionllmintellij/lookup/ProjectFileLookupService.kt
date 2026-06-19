package com.github.webesque.extensionllmintellij.lookup

import com.github.webesque.extensionllmintellij.generation.ProjectRelativeFilePath
import com.github.webesque.extensionllmintellij.llm.LlmPromptStrings
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.search.UsageSearchContext
import java.util.LinkedHashMap

@Service(Service.Level.PROJECT)
class ProjectFileLookupService(private val project: Project) {

    fun getFileForModel(path: String, indicator: ProgressIndicator): String =
        ProjectFileLookupToolOutput.toJson(getFile(path, indicator))

    fun getFile(path: String, indicator: ProgressIndicator): ProjectFileLookupResponse {
        val requestedPath = ProjectRelativeLookupPath.text(path)
        if (requestedPath.isBlank()) {
            return ProjectFileLookupResponse(
                path = requestedPath,
                error = LlmPromptStrings.PROJECT_FILE_PATH_BLANK_ERROR,
            )
        }
        if (!ProjectRelativeLookupPath.isValid(requestedPath)) {
            return ProjectFileLookupResponse(
                path = requestedPath,
                error = LlmPromptStrings.PROJECT_FILE_PATH_OUTSIDE_PROJECT_ERROR,
            )
        }
        val normalizedPath = ProjectRelativeLookupPath.normalize(requestedPath)

        val lookupRoots = projectLookupRoots()
        if (lookupRoots.isEmpty()) {
            return ProjectFileLookupResponse(
                path = normalizedPath,
                error = LlmPromptStrings.PROJECT_CONTENT_ROOT_UNAVAILABLE_ERROR,
            )
        }

        return ApplicationManager.getApplication().runReadAction(
            Computable<ProjectFileLookupResponse> {
                indicator.checkCanceled()
                val exactMatches = lookupRoots
                    .asSequence()
                    .mapNotNull { VfsUtilCore.findRelativeFile(normalizedPath, it) }
                    .filter { !it.isDirectory && isProjectContentFile(it) }
                    .distinctBy { it.path }
                    .toList()
                when (exactMatches.size) {
                    1 -> return@Computable fileLookupResponse(normalizedPath, exactMatches.single(), lookupRoots)
                    in 2..Int.MAX_VALUE -> {
                        return@Computable ProjectFileLookupResponse(
                            path = normalizedPath,
                            error = LlmPromptStrings.PROJECT_FILE_PATH_AMBIGUOUS_ERROR,
                            candidates = exactMatches.map { projectRelativePath(it, lookupRoots) },
                        )
                    }
                }

                fuzzyFileLookup(normalizedPath, lookupRoots, indicator)
            },
        )
    }

    private fun fuzzyFileLookup(
        normalizedPath: String,
        lookupRoots: List<VirtualFile>,
        indicator: ProgressIndicator,
    ): ProjectFileLookupResponse {
        val matches = lookupProjectFiles(normalizedPath, lookupRoots, indicator)
        return when (matches.size) {
            0 -> ProjectFileLookupResponse(
                path = normalizedPath,
                error = LlmPromptStrings.PROJECT_FILE_NOT_FOUND_ERROR,
            )
            1 -> fileLookupResponse(normalizedPath, matches.single(), lookupRoots)
            else -> ProjectFileLookupResponse(
                path = normalizedPath,
                error = LlmPromptStrings.PROJECT_FILE_PATH_AMBIGUOUS_ERROR,
                candidates = matches.map { projectRelativePath(it, lookupRoots) },
            )
        }
    }

    private fun lookupProjectFiles(
        normalizedPath: String,
        lookupRoots: List<VirtualFile>,
        indicator: ProgressIndicator,
    ): List<VirtualFile> =
        linkedSetOf<VirtualFile>().apply {
            addAll(matchingProjectFiles(normalizedPath, lookupRoots, indicator))
            if (size < ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES) {
                lookupPathVariants(normalizedPath).forEach { variant ->
                    addAll(matchingProjectFiles(variant, lookupRoots, indicator))
                    if (size >= ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES) {
                        return@apply
                    }
                }
            }
            if (size < ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES) {
                addAll(filenameIndexMatches(normalizedPath, indicator))
            }
            if (size < ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES) {
                addAll(symbolIndexMatches(normalizedPath, indicator))
            }
        }.toList().take(ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES)

    private fun matchingProjectFiles(
        normalizedPath: String,
        lookupRoots: List<VirtualFile>,
        indicator: ProgressIndicator,
    ): List<VirtualFile> {
        val matches = mutableListOf<VirtualFile>()
        val fileIndex = ProjectFileIndex.getInstance(project)
        fileIndex.iterateContent { virtualFile ->
            indicator.checkCanceled()
            if (
                !virtualFile.isDirectory &&
                isProjectContentFile(virtualFile) &&
                ProjectRelativeLookupPath.matches(projectRelativePath(virtualFile, lookupRoots), normalizedPath)
            ) {
                matches += virtualFile
            }
            matches.size < ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES
        }

        return matches
    }

    private fun filenameIndexMatches(
        normalizedPath: String,
        indicator: ProgressIndicator,
    ): List<VirtualFile> {
        val filenameCandidates = lookupFilenameCandidates(normalizedPath)
        if (filenameCandidates.isEmpty()) {
            return emptyList()
        }

        val matches = linkedSetOf<VirtualFile>()
        val searchScope = GlobalSearchScope.projectScope(project)
        filenameCandidates.forEach { candidate ->
            indicator.checkCanceled()
            FilenameIndex.getVirtualFilesByName(candidate, searchScope)
                .filter { virtualFile ->
                    !virtualFile.isDirectory &&
                        isProjectContentFile(virtualFile) &&
                        filenameMatches(virtualFile.name, candidate)
                }
                .forEach { virtualFile ->
                    matches += virtualFile
                    if (matches.size >= ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES) {
                        return matches.toList()
                    }
                }
        }

        return matches.toList()
    }

    private fun symbolIndexMatches(
        normalizedPath: String,
        indicator: ProgressIndicator,
    ): List<VirtualFile> {
        val symbols = lookupSymbolCandidates(normalizedPath)
        if (symbols.isEmpty()) {
            return emptyList()
        }

        return symbolSearchIndexMatches(symbols, indicator)
    }

    private fun symbolSearchIndexMatches(
        symbols: List<String>,
        indicator: ProgressIndicator,
    ): List<VirtualFile> {
        val matches = linkedSetOf<VirtualFile>()
        val searchHelper = PsiSearchHelper.getInstance(project)
        val searchScope = GlobalSearchScope.projectScope(project)
        symbols.forEach { symbol ->
            indicator.checkCanceled()
            searchHelper.processCandidateFilesForText(
                searchScope,
                UsageSearchContext.ANY,
                true,
                symbol,
            ) { virtualFile ->
                indicator.checkCanceled()
                if (
                    !virtualFile.isDirectory &&
                    isProjectContentFile(virtualFile) &&
                    contentDeclaresSymbol(fileContent(virtualFile), symbol)
                ) {
                    matches += virtualFile
                }
                matches.size < ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES
            }
            if (matches.size >= ProjectLookupLimits.MAX_FILE_MATCH_CANDIDATES) {
                return matches.toList()
            }
        }

        return matches.toList()
    }

    private fun fileLookupResponse(
        requestedPath: String,
        virtualFile: VirtualFile,
        lookupRoots: List<VirtualFile>,
    ): ProjectFileLookupResponse {
        if (lookupRoots.none { VfsUtilCore.isAncestor(it, virtualFile, false) }) {
            return ProjectFileLookupResponse(
                path = requestedPath,
                error = LlmPromptStrings.PROJECT_FILE_PATH_MUST_STAY_INSIDE_PROJECT_ERROR,
            )
        }
        if (virtualFile.isDirectory) {
            return ProjectFileLookupResponse(
                path = requestedPath,
                error = LlmPromptStrings.PROJECT_LOOKUP_DIRECTORY_ERROR,
            )
        }
        if (!isProjectContentFile(virtualFile)) {
            return ProjectFileLookupResponse(
                path = requestedPath,
                error = LlmPromptStrings.PROJECT_LOOKUP_NOT_READABLE_TEXT_FILE_ERROR,
            )
        }

        val content = fileContent(virtualFile)
        val truncated = content.length > ProjectLookupLimits.MAX_FILE_CHARS
        return ProjectFileLookupResponse(
            path = projectRelativePath(virtualFile, lookupRoots),
            content = content.take(ProjectLookupLimits.MAX_FILE_CHARS),
            truncated = truncated,
        )
    }

    private fun projectRelativePath(virtualFile: VirtualFile, lookupRoots: List<VirtualFile>): String =
        lookupRoots
            .asSequence()
            .mapNotNull { root ->
                ProjectRelativeFilePath.displayPath(
                    projectBasePath = root.path,
                    filePath = virtualFile.path,
                    fileName = virtualFile.name,
                )
            }
            .filter { it != virtualFile.name }
            .minByOrNull { it.length }
            ?: virtualFile.name

    private fun isProjectContentFile(virtualFile: VirtualFile): Boolean {
        if (!virtualFile.isValid || virtualFile.fileType.isBinary) {
            return false
        }

        val fileIndex = ProjectFileIndex.getInstance(project)
        return fileIndex.isInContent(virtualFile) && !fileIndex.isExcluded(virtualFile)
    }

    private fun projectLookupRoots(): List<VirtualFile> {
        val roots = LinkedHashMap<String, VirtualFile>()
        ProjectRootManager.getInstance(project).contentRoots
            .filter { it.isValid && it.isDirectory }
            .forEach { roots[it.path] = it }

        projectBaseDirectory()
            ?.takeIf { it.isValid && it.isDirectory }
            ?.let { roots.putIfAbsent(it.path, it) }

        return roots.values.toList()
    }

    private fun projectBaseDirectory(): VirtualFile? {
        val basePath = project.basePath ?: return null
        val baseFile = LocalFileSystem.getInstance().findFileByPath(basePath) ?: return null
        return if (baseFile.isDirectory) baseFile else baseFile.parent
    }

    private fun lookupPathVariants(normalizedPath: String): List<String> {
        val variants = linkedSetOf<String>()
        val path = normalizedPath.trim('/')
        val slashifiedSymbol = dottedSymbolPath(path)
        val basePaths = linkedSetOf(path, slashifiedSymbol)
            .filter { it.isNotBlank() }
        basePaths.forEach { base ->
            variants += base
            if (!hasFileExtension(base)) {
                ProjectLookupLimits.SOURCE_FILE_EXTENSIONS.forEach { extension ->
                    variants += "$base.$extension"
                }
            }
        }

        lookupFilenameCandidates(path).forEach { filename ->
            variants += filename
        }

        return variants
            .filter { ProjectRelativeLookupPath.isValid(it) }
            .map { ProjectRelativeLookupPath.normalize(it) }
            .filter { it != normalizedPath }
            .distinct()
    }

    private fun lookupFilenameCandidates(normalizedPath: String): List<String> {
        val candidates = linkedSetOf<String>()
        val lastPathSegment = normalizedPath.substringAfterLast('/')
        val symbolName = lookupSymbolCandidates(normalizedPath).firstOrNull()
        listOf(lastPathSegment, symbolName.orEmpty()).forEach { value ->
            val filename = value.trim().trim('`', '"', '\'')
            if (filename.isBlank()) {
                return@forEach
            }
            candidates += filename
            val stem = filenameWithoutExtension(filename)
            if (stem.isNotBlank()) {
                candidates += stem
                ProjectLookupLimits.SOURCE_FILE_EXTENSIONS.forEach { extension ->
                    candidates += "$stem.$extension"
                }
            }
        }

        return candidates.filter { it.isNotBlank() }.distinct()
    }

    private fun lookupSymbolCandidates(normalizedPath: String): List<String> {
        val identifiers = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
            .findAll(normalizedPath)
            .map { it.value }
            .filter { it !in ProjectLookupLimits.NON_SYMBOL_PATH_SEGMENTS }
            .toList()
        val filenameStem = filenameWithoutExtension(normalizedPath.substringAfterLast('/'))
            .takeIf { ProjectLookupLimits.SYMBOL_IDENTIFIER.matches(it) }
        return (listOfNotNull(filenameStem) + identifiers.asReversed())
            .filter { ProjectLookupLimits.SYMBOL_IDENTIFIER.matches(it) }
            .distinct()
    }

    private fun dottedSymbolPath(path: String): String {
        if (path.contains('/') || !path.contains('.')) {
            return ""
        }
        val parts = path.split('.')
        if (parts.size < 2 || parts.any { it.isBlank() }) {
            return ""
        }

        return parts.joinToString("/")
    }

    private fun filenameMatches(actualFilename: String, requestedFilename: String): Boolean =
        actualFilename == requestedFilename ||
            filenameWithoutExtension(actualFilename) == requestedFilename

    private fun filenameWithoutExtension(filename: String): String {
        val lastDot = filename.lastIndexOf('.')
        return if (lastDot > 0) filename.substring(0, lastDot) else filename
    }

    private fun hasFileExtension(path: String): Boolean {
        val filename = path.substringAfterLast('/')
        val lastDot = filename.lastIndexOf('.')
        return lastDot > 0 && lastDot < filename.lastIndex
    }

    private fun fileContent(virtualFile: VirtualFile): String =
        FileDocumentManager.getInstance().getDocument(virtualFile)?.text
            ?: VfsUtilCore.loadText(virtualFile)

    private fun contentDeclaresSymbol(content: String, symbol: String): Boolean {
        val escaped = Regex.escape(symbol)
        val modifiers =
            """(?:(?:public|private|protected|internal|open|final|abstract|sealed|data|enum|annotation|value|inline|lateinit|const|static|readonly|override|external|expect|actual|suspend|tailrec|operator|infix)\s+)*"""
        val typeName = """[A-Za-z_][A-Za-z0-9_<>.,?\[\]\s]*"""
        return listOf(
            Regex("""\b$modifiers(?:class|object|interface|enum|trait)\s+$escaped\b"""),
            Regex("""\b$modifiers(?:fun|function|val|var|const)\s+$escaped\b"""),
            Regex("""\b$modifiers$typeName\s+$escaped\s*(?:=|;)"""),
        ).any { it.containsMatchIn(content) }
    }
}

internal object ProjectRelativeLookupPath {
    fun text(path: String): String =
        path.trim().trim('`', '"', '\'').replace('\\', '/')

    fun normalize(path: String): String =
        path
            .split('/')
            .filter { it.isNotBlank() && it != "." }
            .joinToString("/")

    fun isValid(path: String): Boolean =
        path.isNotBlank() &&
            !path.startsWith("/") &&
            !path.startsWith("~") &&
            !Regex("^[A-Za-z]:").containsMatchIn(path) &&
            path.split('/').none { it == ".." }

    fun matches(candidatePath: String, requestedPath: String): Boolean {
        val candidate = normalize(candidatePath)
        val requested = normalize(requestedPath)
        if (candidate == requested || hasPathPrefix(candidate, requested)) {
            return true
        }

        return candidate
            .split('/')
            .let { segments ->
                segments
                    .indices
                    .asSequence()
                    .map { startIndex -> segments.drop(startIndex).joinToString("/") }
            }
            .any { hasPathPrefix(it, requested) }
    }

    private fun hasPathPrefix(candidate: String, requested: String): Boolean =
        candidate == requested ||
            candidate.startsWith("$requested/") ||
            candidate.startsWith("$requested.")
}

object ProjectLookupLimits {
    const val MAX_FILE_CHARS: Int = 64 * 1024
    const val MAX_FILE_MATCH_CANDIDATES: Int = 10
    val SOURCE_FILE_EXTENSIONS: List<String> = listOf(
        "kt",
        "kts",
        "java",
        "php",
        "xml",
        "properties",
        "json",
        "yml",
        "yaml",
        "txt",
        "md",
    )
    val SYMBOL_IDENTIFIER: Regex = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
    val NON_SYMBOL_PATH_SEGMENTS: Set<String> = (
        SOURCE_FILE_EXTENSIONS +
            listOf("src", "main", "test", "kotlin", "java", "resources", "com", "org", "net")
        ).toSet()
}

data class ProjectFileLookupResponse(
    val path: String,
    val content: String = "",
    val truncated: Boolean = false,
    val error: String? = null,
    val candidates: List<String> = emptyList(),
)

object ProjectFileLookupToolOutput {

    fun toJson(response: ProjectFileLookupResponse): String =
        JsonObject().apply {
            addProperty("path", response.path)
            addProperty("file_path", response.path)
            if (response.error != null) {
                addProperty("error", response.error)
                if (response.candidates.isNotEmpty()) {
                    add(
                        "candidates",
                        JsonArray().apply {
                            response.candidates.forEach { add(it) }
                        },
                    )
                }
            } else {
                addProperty("content", response.content)
                addProperty("truncated", response.truncated)
            }
        }.toString()
}
