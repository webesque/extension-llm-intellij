package com.github.webesque.extensionllmintellij.generation

import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project

object ProjectRelativeFilePath {

    fun fromDocument(project: Project, document: Document): String? {
        val file = FileDocumentManager.getInstance().getFile(document) ?: return null
        return displayPath(
            projectBasePath = project.basePath,
            filePath = file.path,
            fileName = file.name,
        )
    }

    fun displayPath(projectBasePath: String?, filePath: String, fileName: String? = null): String? {
        val normalizedFilePath = normalizePath(filePath)
        val normalizedProjectBasePath = projectBasePath
            ?.let(::normalizePath)
            ?.trimEnd('/')
            ?.takeIf { it.isNotBlank() }

        if (normalizedProjectBasePath != null) {
            val projectPrefix = "$normalizedProjectBasePath/"
            if (normalizedFilePath.startsWith(projectPrefix)) {
                return normalizedFilePath.removePrefix(projectPrefix).takeIf { it.isNotBlank() }
            }
        }

        return fileName
            ?.takeIf { it.isNotBlank() }
            ?: normalizedFilePath.substringAfterLast('/').takeIf { it.isNotBlank() }
    }

    private fun normalizePath(path: String): String =
        path.replace('\\', '/')
}
