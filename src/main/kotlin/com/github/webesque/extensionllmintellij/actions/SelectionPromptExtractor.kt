package com.github.webesque.extensionllmintellij.actions

import com.intellij.openapi.editor.Editor

data class SelectionPrompt(
    val text: String,
    val scopeOffset: Int,
    val startOffset: Int,
    val endOffset: Int,
    val selectionCount: Int = 1,
)

data class SelectionPromptCandidate(
    val text: String?,
    val selectionStart: Int,
    val selectionEnd: Int,
)

object SelectionPromptExtractor {
    fun extract(editor: Editor): SelectionPrompt? {
        val caretSelections = editor.caretModel.allCarets.mapNotNull { caret ->
            if (caret.hasSelection()) {
                SelectionPromptCandidate(caret.selectedText, caret.selectionStart, caret.selectionEnd)
            } else {
                null
            }
        }

        if (caretSelections.isNotEmpty()) {
            return extract(caretSelections)
        }

        return extract(
            listOf(
                SelectionPromptCandidate(
                    editor.selectionModel.selectedText,
                    editor.selectionModel.selectionStart,
                    editor.selectionModel.selectionEnd,
                ),
            ),
        )
    }

    fun extract(candidates: List<SelectionPromptCandidate>): SelectionPrompt? {
        val selections = candidates.mapNotNull { candidate ->
            val text = candidate.text
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null

            SelectionPrompt(
                text = text,
                scopeOffset = candidate.selectionStart,
                startOffset = candidate.selectionStart,
                endOffset = candidate.selectionEnd,
            )
        }

        if (selections.isEmpty()) {
            return null
        }

        return SelectionPrompt(
            text = selections.joinToString(separator = "\n\n") { it.text },
            scopeOffset = selections.minOf { it.scopeOffset },
            startOffset = selections.minOf { it.startOffset },
            endOffset = selections.maxOf { it.endOffset },
            selectionCount = selections.size,
        )
    }
}
