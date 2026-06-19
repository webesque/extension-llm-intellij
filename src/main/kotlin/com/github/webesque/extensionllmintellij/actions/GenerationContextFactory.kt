package com.github.webesque.extensionllmintellij.actions

import com.github.webesque.extensionllmintellij.generation.ProjectRelativeFilePath
import com.github.webesque.extensionllmintellij.llm.LlmClientException
import com.github.webesque.extensionllmintellij.llm.LlmPromptStrings
import com.github.webesque.extensionllmintellij.scope.CodeScope
import com.github.webesque.extensionllmintellij.scope.CodeScopeDetector
import com.github.webesque.extensionllmintellij.scope.StreamingCodeInsertionPlan
import com.github.webesque.extensionllmintellij.scope.StreamingCodeInsertionPlanner
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project

internal object GenerationContextFactory {
    fun prepareGenerationContext(
        project: Project,
        document: Document,
        targetOffset: Int,
        indicator: ProgressIndicator,
    ): GenerationContext =
        ReadAction.compute<GenerationContext, RuntimeException> {
            indicator.checkCanceled()
            val documentText = document.charsSequence.toString()
            val safeTargetOffset = targetOffset.coerceIn(0, documentText.length)
            val filePath = ProjectRelativeFilePath.fromDocument(project, document)
            val scope = CodeScopeDetector.findClosestScope(project, document, safeTargetOffset)
            val insertionPlan = StreamingCodeInsertionPlanner.planAfterLine(documentText, safeTargetOffset)
            val insertionTarget = buildCodeGenerationInsertionTargetText(documentText, safeTargetOffset, scope)
            val prefixContext = documentTextThroughLineAtOffset(documentText, safeTargetOffset)

            GenerationContext(
                documentText = documentText,
                filePath = filePath,
                prefixContext = prefixContext,
                insertionPlan = insertionPlan,
                insertionTarget = insertionTarget,
                documentModificationStamp = document.modificationStamp,
            )
        }

    fun prepareSelectedReplacementContext(
        project: Project,
        document: Document,
        selection: SelectionPrompt,
        indicator: ProgressIndicator,
    ): SelectedReplacementContext =
        ReadAction.compute<SelectedReplacementContext, RuntimeException> {
            indicator.checkCanceled()
            val documentText = document.charsSequence.toString()
            val startOffset = selection.startOffset.coerceIn(0, documentText.length)
            val endOffset = selection.endOffset.coerceIn(startOffset, documentText.length)
            if (startOffset == endOffset) {
                throw LlmClientException("Select code before replacing it with $PLUGIN_NAME.")
            }

            val selectedText = documentText.substring(startOffset, endOffset)
            val insertionPlan = StreamingCodeInsertionPlanner.planReplacement(documentText, startOffset, endOffset)
            val insertionTarget = LlmPromptStrings.selectedReplacementInsertionTarget(selectedText)

            SelectedReplacementContext(
                documentText = documentText,
                filePath = ProjectRelativeFilePath.fromDocument(project, document),
                insertionPlan = insertionPlan,
                insertionTarget = insertionTarget,
                documentModificationStamp = document.modificationStamp,
                startOffset = startOffset,
                endOffset = endOffset,
                preserveTrailingLineSeparator = selectedText.endsWith("\n") || selectedText.endsWith("\r"),
            )
        }

}

internal fun lineAt(text: CharSequence, offset: Int): String {
    val safeOffset = offset.coerceIn(0, text.length)
    var start = safeOffset
    while (start > 0 && text[start - 1] != '\n' && text[start - 1] != '\r') {
        start--
    }

    var end = safeOffset
    while (end < text.length && text[end] != '\n' && text[end] != '\r') {
        end++
    }

    return text.subSequence(start, end).toString()
}

internal fun documentTextThroughLineAtOffset(text: String, offset: Int): String {
    val safeOffset = offset.coerceIn(0, text.length)
    var end = safeOffset
    while (end < text.length && text[end] != '\n' && text[end] != '\r') {
        end++
    }

    return text.substring(0, end)
}

internal fun buildCodeGenerationInsertionTargetText(
    documentText: String,
    offset: Int,
    scope: CodeScope?,
): String {
    val safeOffset = offset.coerceIn(0, documentText.length)
    val targetLine = lineAt(documentText, safeOffset)
    return LlmPromptStrings.codeGenerationInsertionTarget(
        targetLine = targetLine,
        closestScopeText = scope?.let { documentText.substring(it.startOffset, it.endOffset) },
    )
}

internal fun lineIndexForOffset(document: Document, offset: Int): Int {
    val safeOffset = offset.coerceIn(0, document.textLength)
    return document.getLineNumber(safeOffset)
}

internal sealed class InsertionStartTarget {
    abstract fun resolve(document: Document, indicator: ProgressIndicator): Int

    data class Offset(private val offset: Int) : InsertionStartTarget() {
        override fun resolve(document: Document, indicator: ProgressIndicator): Int =
            ReadAction.compute<Int, RuntimeException> {
                indicator.checkCanceled()
                offset.coerceIn(0, document.textLength)
            }
    }

    data class LineStart(private val lineIndex: Int) : InsertionStartTarget() {
        override fun resolve(document: Document, indicator: ProgressIndicator): Int =
            ReadAction.compute<Int, RuntimeException> {
                indicator.checkCanceled()
                val lastLineIndex = (document.lineCount - 1).coerceAtLeast(0)
                document.getLineStartOffset(lineIndex.coerceIn(0, lastLineIndex))
            }
    }
}

internal data class GenerationContext(
    val documentText: String,
    val filePath: String?,
    val prefixContext: String,
    val insertionPlan: StreamingCodeInsertionPlan,
    val insertionTarget: String,
    val documentModificationStamp: Long,
)

internal data class SelectedReplacementContext(
    val documentText: String,
    val filePath: String?,
    val insertionPlan: StreamingCodeInsertionPlan,
    val insertionTarget: String,
    val documentModificationStamp: Long,
    val startOffset: Int,
    val endOffset: Int,
    val preserveTrailingLineSeparator: Boolean,
)
