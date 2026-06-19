package com.github.webesque.extensionllmintellij.actions

import com.github.webesque.extensionllmintellij.llm.LlmClientException
import com.github.webesque.extensionllmintellij.scope.StreamingCodeInsertionFormatter
import com.github.webesque.extensionllmintellij.scope.StreamingMarkdownCodeFenceFilter
import com.github.webesque.extensionllmintellij.scope.StreamingTextBuffer
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.RangeMarker
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project

internal class BufferedStreamingEditorInsertion(
    private val project: Project,
    private val editor: Editor,
    private val insertionMarker: RangeMarker,
    private val formatter: StreamingCodeInsertionFormatter,
) {

    private val undoGroupId = "$PLUGIN_NAME.generation.insert.${System.identityHashCode(this)}"
    private val codeFenceFilter = StreamingMarkdownCodeFenceFilter()
    private val textBuffer = StreamingTextBuffer()
    private val insertedText = StringBuilder()
    private var insertionOffset: Int = insertionMarker.startOffset
    private var disposed: Boolean = false

    fun append(chunk: String, indicator: ProgressIndicator) {
        if (disposed) {
            return
        }

        val text = formatter.append(codeFenceFilter.append(chunk))
        val bufferedText = textBuffer.append(text)
        if (bufferedText.isNotEmpty()) {
            insert(bufferedText, indicator)
        }
    }

    fun finish(indicator: ProgressIndicator): String? {
        if (disposed) {
            return null
        }

        val remainingCode = codeFenceFilter.finish()
        if (remainingCode.isNotEmpty()) {
            val bufferedRemainingCode = textBuffer.append(formatter.append(remainingCode))
            if (bufferedRemainingCode.isNotEmpty()) {
                insert(bufferedRemainingCode, indicator)
            }
        }

        val suffix = formatter.finish()
        if (suffix.isNotEmpty()) {
            val bufferedSuffix = textBuffer.append(suffix)
            if (bufferedSuffix.isNotEmpty()) {
                insert(bufferedSuffix, indicator)
            }
        }

        val remainingText = textBuffer.flush()
        if (remainingText.isNotEmpty()) {
            insert(remainingText, indicator)
        }

        val generatedText = if (formatter.hasEmittedContent) {
            insertedText.toString()
        } else {
            null
        }

        dispose()
        return generatedText
    }

    fun dispose() {
        if (!disposed) {
            disposed = true
            textBuffer.dispose()
            insertionMarker.dispose()
        }
    }

    private fun insert(text: String, indicator: ProgressIndicator) {
        indicator.checkCanceled()

        ApplicationManager.getApplication().invokeAndWait(
            {
                indicator.checkCanceled()
                if (project.isDisposed) {
                    throw ProcessCanceledException()
                }
                if (disposed) {
                    throw ProcessCanceledException()
                }
                if (!insertionMarker.isValid) {
                    throw LlmClientException("The insertion location is no longer valid.")
                }

                WriteCommandAction.runWriteCommandAction(
                    project,
                    "Insert $PLUGIN_NAME",
                    undoGroupId,
                    Runnable {
                        editor.document.insertString(insertionOffset, text)
                        insertedText.append(text)
                        insertionOffset += text.length
                        editor.caretModel.moveToOffset(insertionOffset)
                    },
                )
            },
            ModalityState.defaultModalityState(),
        )
    }

}

internal class BufferedStreamingEditorReplacement(
    private val project: Project,
    private val editor: Editor,
    private val replacementMarker: RangeMarker,
    private val formatter: StreamingCodeInsertionFormatter,
    private val preserveTrailingLineSeparator: Boolean,
) {

    private val undoGroupId = "$PLUGIN_NAME.generation.replace.${System.identityHashCode(this)}"
    private val codeFenceFilter = StreamingMarkdownCodeFenceFilter()
    private val textBuffer = StreamingTextBuffer()
    private val insertedText = StringBuilder()
    private var insertionOffset: Int = replacementMarker.startOffset
    private var hasReplacedSelection: Boolean = false
    private var disposed: Boolean = false

    fun append(chunk: String, indicator: ProgressIndicator) {
        if (disposed) {
            return
        }

        val text = formatter.append(codeFenceFilter.append(chunk))
        val bufferedText = textBuffer.append(text)
        if (bufferedText.isNotEmpty()) {
            replaceOrInsert(bufferedText, indicator)
        }
    }

    fun finish(indicator: ProgressIndicator): String? {
        if (disposed) {
            return null
        }

        val remainingCode = codeFenceFilter.finish()
        if (remainingCode.isNotEmpty()) {
            val bufferedRemainingCode = textBuffer.append(formatter.append(remainingCode))
            if (bufferedRemainingCode.isNotEmpty()) {
                replaceOrInsert(bufferedRemainingCode, indicator)
            }
        }

        val remainingText = textBuffer.flush()
        if (remainingText.isNotEmpty()) {
            replaceOrInsert(remainingText, indicator)
        }

        if (formatter.hasEmittedContent && preserveTrailingLineSeparator && !insertedText.endsWithLineSeparator()) {
            replaceOrInsert(formatterLineSeparator(), indicator)
        }

        val generatedText = if (formatter.hasEmittedContent) {
            insertedText.toString()
        } else {
            null
        }

        dispose()
        return generatedText
    }

    fun dispose() {
        if (!disposed) {
            disposed = true
            textBuffer.dispose()
            replacementMarker.dispose()
        }
    }

    private fun replaceOrInsert(text: String, indicator: ProgressIndicator) {
        indicator.checkCanceled()

        ApplicationManager.getApplication().invokeAndWait(
            {
                indicator.checkCanceled()
                if (project.isDisposed) {
                    throw ProcessCanceledException()
                }
                if (disposed) {
                    throw ProcessCanceledException()
                }
                if (!replacementMarker.isValid && !hasReplacedSelection) {
                    throw LlmClientException("The selected replacement range is no longer valid.")
                }

                WriteCommandAction.runWriteCommandAction(
                    project,
                    "Replace Selection with $PLUGIN_NAME",
                    undoGroupId,
                    Runnable {
                        if (!hasReplacedSelection) {
                            val startOffset = replacementMarker.startOffset
                            val endOffset = replacementMarker.endOffset
                            editor.document.replaceString(startOffset, endOffset, text)
                            insertionOffset = startOffset + text.length
                            hasReplacedSelection = true
                        } else {
                            editor.document.insertString(insertionOffset, text)
                            insertionOffset += text.length
                        }

                        insertedText.append(text)
                        editor.caretModel.moveToOffset(insertionOffset)
                    },
                )
            },
            ModalityState.defaultModalityState(),
        )
    }

    private fun formatterLineSeparator(): String =
        formatter.append("\n")

    private fun StringBuilder.endsWithLineSeparator(): Boolean =
        isNotEmpty() && (last() == '\n' || last() == '\r')
}
