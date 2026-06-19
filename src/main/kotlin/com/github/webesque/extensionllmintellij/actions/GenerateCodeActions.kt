package com.github.webesque.extensionllmintellij.actions

import com.github.webesque.extensionllmintellij.llm.LlmPromptStrings
import com.github.webesque.extensionllmintellij.scope.CodeScope
import com.github.webesque.extensionllmintellij.ui.InlinePromptPopup
import com.github.webesque.extensionllmintellij.ui.InlinePromptPopupKind
import com.github.webesque.extensionllmintellij.ui.LlmNotifications
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project

class GenerateCodeFromPromptAction : BaseGenerateCodeAction() {

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val editor = AlternativelyPromptEditorContext.editor(event) ?: return
        val selection = SelectionPromptExtractor.extract(editor)
        val invocationOffset = editor.caretModel.offset
        val invocationLine = lineIndexForOffset(editor.document, invocationOffset)

        if (selection != null && selection.selectionCount > 1) {
            LlmNotifications.warn(project, "$PLUGIN_NAME can replace one selected range at a time.")
            return
        }

        if (selection == null) {
            InlinePromptPopup.show(
                project = project,
                editor = editor,
                title = GENERATE_CODE_TITLE,
                kind = InlinePromptPopupKind.CODE_GENERATION,
            ) { prompt ->
                generateAndInsert(project, editor, prompt, invocationOffset, invocationLine)
            }
        } else {
            InlinePromptPopup.show(
                project = project,
                editor = editor,
                placeholder = "Describe how to replace the selected code",
                emptyPrompt = LlmPromptStrings.DEFAULT_SELECTION_REPLACEMENT_PROMPT,
                title = REPLACE_SELECTION_TITLE,
                kind = InlinePromptPopupKind.CODE_GENERATION,
            ) { prompt ->
                generateAndReplaceSelection(project, editor, prompt, selection)
            }
        }
    }

    override fun update(event: AnActionEvent) {
        super.update(event)
        val editor = AlternativelyPromptEditorContext.editor(event)
        event.presentation.text = if (editor != null && SelectionPromptExtractor.extract(editor) != null) {
            REPLACE_SELECTION_TITLE
        } else {
            GENERATE_CODE_TITLE
        }
    }

    private companion object {
        const val GENERATE_CODE_TITLE = "Generate code"
        const val REPLACE_SELECTION_TITLE = "Replace selection with generated code"
    }
}

class AskAboutSelectionAction : AnAction(), DumbAware {
    private val questionFlow = QuestionAnswerFlow()

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val editor = AlternativelyPromptEditorContext.editor(event) ?: return

        val selection = SelectionPromptExtractor.extract(editor)
        val askLabel = if (selection == null) {
            "Ask about file"
        } else {
            "Ask about selection"
        }
        val defaultQuestion = if (selection == null) {
            DEFAULT_CONTEXT_QUESTION
        } else {
            DEFAULT_SELECTION_QUESTION
        }

        InlinePromptPopup.show(
            project = project,
            editor = editor,
            placeholder = defaultQuestion,
            emptyPrompt = defaultQuestion,
            title = askLabel,
            kind = InlinePromptPopupKind.QUESTION,
        ) { question ->
            askAboutCode(project, editor, selection, question)
        }
    }

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible =
            event.project != null && AlternativelyPromptEditorContext.editor(event) != null
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    private fun askAboutCode(
        project: Project,
        editor: Editor,
        selection: SelectionPrompt?,
        question: String,
    ) {
        questionFlow.askAboutCode(project, editor, selection, question)
    }

    private companion object {
        val DEFAULT_SELECTION_QUESTION: String = LlmPromptStrings.DEFAULT_SELECTION_QUESTION
        val DEFAULT_CONTEXT_QUESTION: String = LlmPromptStrings.DEFAULT_CONTEXT_QUESTION
    }
}

internal fun codeGenerationInsertionTargetText(
    documentText: String,
    offset: Int,
    scope: CodeScope?,
): String =
    buildCodeGenerationInsertionTargetText(documentText, offset, scope)
