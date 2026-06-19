package com.github.webesque.extensionllmintellij.scope

import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace

data class CodeScope(
    val startOffset: Int,
    val endOffset: Int,
    val insertionOffset: Int,
    val insertionMode: ScopeInsertionMode = ScopeInsertionMode.BeforeClosingBoundary,
    val closingBoundaryOffset: Int = endOffset,
)

enum class ScopeInsertionMode {
    BeforeClosingBoundary,
    AfterScopeLine,
}

object CodeScopeDetector {

    fun findClosestScope(project: Project, document: Document, offset: Int): CodeScope? {
        val text = document.charsSequence
        if (text.isEmpty()) {
            return null
        }

        val safeOffset = offset.coerceIn(0, text.length)
        val file = PsiDocumentManager
            .getInstance(project)
            .getPsiFile(document)
            ?: return null

        return findClosestPsiScope(file, text, safeOffset)
    }

    private fun findClosestPsiScope(file: PsiFile, text: CharSequence, offset: Int): CodeScope? {
        val lookupOffset = if (offset == text.length) {
            offset - 1
        } else {
            offset
        }.coerceIn(0, text.length - 1)
        val leaf = file.findElementAt(lookupOffset)
            ?: file.findElementAt((lookupOffset - 1).coerceAtLeast(0))
            ?: return null

        return generateSequence(leaf) { it.parent }
            .mapNotNull { scopeFromPsiElement(it, text, offset) }
            .firstOrNull()
    }

    private fun scopeFromPsiElement(element: PsiElement, text: CharSequence, offset: Int): CodeScope? {
        if (element is PsiFile || element is PsiWhiteSpace || element is PsiComment || !element.isValid) {
            return null
        }
        if (!element.hasStructuralChildren()) {
            return null
        }

        val range = element.textRange ?: return null
        val safeRange = range.intersection(TextRange(0, text.length)) ?: return null
        val safeOffset = offset.coerceIn(0, text.length)
        if (safeRange.length <= 0 || safeOffset < safeRange.startOffset || safeOffset > safeRange.endOffset) {
            return null
        }
        if (!text.hasLineBreak(safeRange.startOffset, safeRange.endOffset)) {
            return null
        }

        val shape = scopeShape(text, safeRange.startOffset, safeRange.endOffset) ?: return null
        return CodeScope(
            startOffset = safeRange.startOffset,
            endOffset = shape.endOffset,
            insertionOffset = shape.insertionOffset,
            insertionMode = shape.insertionMode,
            closingBoundaryOffset = shape.closingBoundaryOffset,
        )
    }

    private fun PsiElement.hasStructuralChildren(): Boolean {
        var child = firstChild
        while (child != null) {
            if (child !is PsiWhiteSpace && child !is PsiComment) {
                return true
            }
            child = child.nextSibling
        }

        return false
    }

    private fun scopeShape(text: CharSequence, startOffset: Int, endOffset: Int): ScopeShape? {
        val firstLine = firstNonBlankLine(text, startOffset, endOffset) ?: return null
        val lastLine = lastNonBlankLine(text, startOffset, endOffset) ?: return null
        if (firstLine.startOffset == lastLine.startOffset) {
            return null
        }

        val bodyIndent = firstBodyLineIndent(text, firstLine.endOffset, lastLine.startOffset)
        val hasClosingBoundaryLine = bodyIndent != null &&
            lastLine.indent.length <= firstLine.indent.length &&
            bodyIndent.length > lastLine.indent.length

        return if (hasClosingBoundaryLine) {
            ScopeShape(
                endOffset = lastLine.contentEndOffset,
                insertionOffset = lastLine.startOffset,
                insertionMode = ScopeInsertionMode.BeforeClosingBoundary,
                closingBoundaryOffset = lastLine.contentStartOffset,
            )
        } else {
            ScopeShape(
                endOffset = lastLine.contentEndOffset,
                insertionOffset = lastLine.contentEndOffset,
                insertionMode = ScopeInsertionMode.AfterScopeLine,
                closingBoundaryOffset = lastLine.contentEndOffset,
            )
        }
    }

    private fun firstBodyLineIndent(text: CharSequence, afterOffset: Int, beforeOffset: Int): String? {
        var lineStart = nextLineStartOffset(text, afterOffset) ?: return null
        while (lineStart < beforeOffset) {
            val line = lineSlice(text, lineStart)
            if (line.contentStartOffset < line.contentEndOffset) {
                return line.indent
            }
            lineStart = nextLineStartOffset(text, line.endOffset) ?: return null
        }

        return null
    }

    private fun firstNonBlankLine(text: CharSequence, startOffset: Int, endOffset: Int): ScopeLine? {
        var lineStart = lineStartOffset(text, startOffset)
        while (lineStart < endOffset) {
            val line = lineSlice(text, lineStart)
            if (line.contentStartOffset < line.contentEndOffset) {
                return line
            }
            lineStart = nextLineStartOffset(text, line.endOffset) ?: return null
        }

        return null
    }

    private fun lastNonBlankLine(text: CharSequence, startOffset: Int, endOffset: Int): ScopeLine? {
        var lineStart = lineStartOffset(text, (endOffset - 1).coerceAtLeast(startOffset))
        while (lineStart >= startOffset) {
            val line = lineSlice(text, lineStart)
            if (line.contentStartOffset < line.contentEndOffset) {
                return line
            }
            if (lineStart == 0) {
                return null
            }
            lineStart = lineStartOffset(text, lineStart - 1)
            if (lineStart == 0 && startOffset > 0) {
                return null
            }
        }

        return null
    }

    private fun lineSlice(text: CharSequence, lineStart: Int): ScopeLine {
        val lineEnd = lineEndOffset(text, lineStart)
        var contentStart = lineStart
        while (contentStart < lineEnd && (text[contentStart] == ' ' || text[contentStart] == '\t')) {
            contentStart++
        }

        var contentEnd = lineEnd
        while (contentEnd > contentStart && (text[contentEnd - 1] == ' ' || text[contentEnd - 1] == '\t')) {
            contentEnd--
        }

        return ScopeLine(
            startOffset = lineStart,
            endOffset = lineEnd,
            contentStartOffset = contentStart,
            contentEndOffset = contentEnd,
            indent = text.subSequence(lineStart, contentStart).toString(),
        )
    }

    private fun lineStartOffset(text: CharSequence, offset: Int): Int {
        var index = (offset - 1).coerceAtMost(text.length - 1)
        while (index >= 0) {
            if (text[index] == '\n') {
                return index + 1
            }
            index--
        }
        return 0
    }

    private fun lineEndOffset(text: CharSequence, offset: Int): Int {
        var index = offset
        while (index < text.length && text[index] != '\n' && text[index] != '\r') {
            index++
        }
        return index
    }

    private fun nextLineStartOffset(text: CharSequence, offset: Int): Int? {
        var index = offset
        while (index < text.length) {
            if (text[index] == '\n') {
                return index + 1
            }
            index++
        }
        return null
    }

    private fun CharSequence.hasLineBreak(startOffset: Int, endOffset: Int): Boolean {
        var index = startOffset
        while (index < endOffset) {
            if (this[index] == '\n' || this[index] == '\r') {
                return true
            }
            index++
        }
        return false
    }

    private data class ScopeShape(
        val endOffset: Int,
        val insertionOffset: Int,
        val insertionMode: ScopeInsertionMode,
        val closingBoundaryOffset: Int,
    )

    private data class ScopeLine(
        val startOffset: Int,
        val endOffset: Int,
        val contentStartOffset: Int,
        val contentEndOffset: Int,
        val indent: String,
    )
}
