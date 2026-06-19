package com.github.webesque.extensionllmintellij.actions

import com.github.webesque.extensionllmintellij.generation.ProjectRelativeFilePath
import com.github.webesque.extensionllmintellij.generation.PromptSnippetFormatter
import com.github.webesque.extensionllmintellij.generation.AlternativelyPromptGenerationSessionService
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryService
import com.github.webesque.extensionllmintellij.llm.LlmClientException
import com.github.webesque.extensionllmintellij.llm.LlmGenerationService
import com.github.webesque.extensionllmintellij.llm.LlmPromptStrings
import com.github.webesque.extensionllmintellij.llm.LlmToolCallActivity
import com.github.webesque.extensionllmintellij.llm.LlmUserClarificationRequest
import com.github.webesque.extensionllmintellij.settings.LlmSettingsState
import com.github.webesque.extensionllmintellij.ui.LlmNotifications
import com.github.webesque.extensionllmintellij.ui.AlternativelyPromptStatusBar
import com.github.webesque.extensionllmintellij.ui.AlternativelyPromptThinkingStatusLine
import com.github.webesque.extensionllmintellij.ui.QuestionAnswerHistoryWindowService
import com.github.webesque.extensionllmintellij.ui.SelectionAnswerSourceContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project

internal class QuestionAnswerFlow {
    fun askAboutCode(
        project: Project,
        editor: Editor,
        selection: SelectionPrompt?,
        question: String,
    ) {
        val document = editor.document
        if (!LargeFileRequestConfirmation.confirm(project, document.textLength)) {
            return
        }

        val sourceContext = answerSourceContext(project, editor, selection, question)
        val history = project.service<QuestionAnswerHistoryService>().startQuestion(question, sourceContext)
        val presenter = HistoryAnswerPresenter(project, editor, history, question) {
            askAboutCode(project, editor, selection, question)
        }
        AlternativelyPromptStatusBar.set(project, "$PLUGIN_NAME is asking the provider...")

        ProgressManager.getInstance().run(
            object : Task.Backgroundable(project, "Asking $PLUGIN_NAME", true) {
                override fun run(indicator: ProgressIndicator) {
                    try {
                        presenter.setCancelAction { indicator.cancel() }
                        indicator.text = "Preparing question"
                        val context = prepareQuestionContext(project, document, selection, indicator)

                        indicator.text = "Calling provider"
                        presenter.setActivity("Waiting for provider response...")
                        project
                            .service<LlmGenerationService>()
                            .streamAnswer(
                                question = question,
                                targetDescription = context.targetDescription,
                                targetText = context.targetText,
                                fileText = context.documentText,
                                filePath = context.filePath,
                                indicator = indicator,
                            ) { chunk ->
                                presenter.append(
                                    reasoning = chunk.reasoning,
                                    answer = chunk.content,
                                    toolActivity = chunk.toolCallActivity,
                                    userClarificationRequest = chunk.userClarificationRequest,
                                )
                            }
                            .let { streamResult ->
                                presenter.setPromptTranscript(streamResult.promptTranscript)
                            }

                        if (presenter.finish()) {
                            AlternativelyPromptStatusBar.set(project, "$PLUGIN_NAME answer complete.")
                        } else {
                            AlternativelyPromptStatusBar.set(project, "$PLUGIN_NAME finished without answer content.")
                            LlmNotifications.warn(project, "$PLUGIN_NAME did not return an answer.")
                        }
                    } catch (exception: ProcessCanceledException) {
                        AlternativelyPromptStatusBar.set(project, "$PLUGIN_NAME question was canceled.")
                        presenter.cancel()
                        throw exception
                    } catch (exception: LlmClientException) {
                        val message = exception.message ?: "Provider request failed."
                        AlternativelyPromptStatusBar.set(project, "$PLUGIN_NAME request failed.")
                        presenter.showError(message)
                    } catch (exception: Exception) {
                        val message = "Could not answer question: ${exception.message}"
                        AlternativelyPromptStatusBar.set(project, "$PLUGIN_NAME request failed.")
                        presenter.showError(message)
                    }
                }
            },
        )
    }

    private fun prepareQuestionContext(
        project: Project,
        document: Document,
        selection: SelectionPrompt?,
        indicator: ProgressIndicator,
    ): QuestionContext =
        ReadAction.compute<QuestionContext, RuntimeException> {
            indicator.checkCanceled()
            val documentText = document.charsSequence.toString()
            val target = questionTarget(documentText, selection)
            QuestionContext(
                documentText = documentText,
                filePath = ProjectRelativeFilePath.fromDocument(project, document),
                targetDescription = target.description,
                targetText = target.text,
            )
        }

    private fun questionTarget(documentText: String, selection: SelectionPrompt?): QuestionTarget {
        if (selection != null) {
            val startOffset = selection.startOffset.coerceIn(0, documentText.length)
            val endOffset = selection.endOffset.coerceIn(startOffset, documentText.length)
            return QuestionTarget(
                description = LlmPromptStrings.SELECTED_TEXT_CODE_TARGET_DESCRIPTION,
                text = documentText.substring(startOffset, endOffset).ifBlank { selection.text },
            )
        }

        return QuestionTarget(
            description = LlmPromptStrings.ENTIRE_FILE_TARGET_DESCRIPTION,
            text = documentText,
        )
    }

    private fun answerSourceContext(
        project: Project,
        editor: Editor,
        selection: SelectionPrompt?,
        question: String,
    ): SelectionAnswerSourceContext {
        val document = editor.document
        val sourceOffset = selection?.startOffset ?: editor.caretModel.offset
        val lineIndex = lineIndexForOffset(document, sourceOffset)
        val file = FileDocumentManager.getInstance().getFile(document)

        return SelectionAnswerSourceContext(
            promptSnippet = PromptSnippetFormatter.snippet(question),
            filePath = ProjectRelativeFilePath.fromDocument(project, document) ?: file?.name,
            lineNumber = lineIndex + 1,
            openSource = file?.let {
                {
                    if (!project.isDisposed) {
                        OpenFileDescriptor(project, it, lineIndex, 0).navigate(true)
                    }
                }
            },
        )
    }
}

private class HistoryAnswerPresenter(
    private val project: Project,
    private val editor: Editor,
    private val history: QuestionAnswerHistoryService.QuestionAnswerHistoryHandle,
    question: String,
    private val retryAction: () -> Unit,
) {
    private val thinkingStatus = AlternativelyPromptThinkingStatusLine.startQuestion(project, editor)
    private val promptSnippet = PromptSnippetFormatter
        .snippet(question, ANSWER_STATUS_PROMPT_SNIPPET_LENGTH)
        .replace('"', '\'')
    private var hasAnswer = false
    private var automaticallyOpenedAnswersWindow = false

    init {
        thinkingStatus.setPrimaryAction(
            text = "Waiting for answer to prompt \"$promptSnippet\"",
            accessibleName = "Open pending answer in prompt history",
            accessibleDescription = "Open pending answer for prompt: $promptSnippet",
        ) {
            showHistoryWindow(grabFocus = true)
        }
    }

    @Synchronized
    fun append(
        reasoning: String?,
        answer: String?,
        toolActivity: LlmToolCallActivity?,
        userClarificationRequest: LlmUserClarificationRequest?,
    ) {
        val hasReasoning = !reasoning.isNullOrEmpty()
        val hasAnswerChunk = !answer.isNullOrEmpty()
        val hasToolActivity = toolActivity != null
        val hasUserClarificationRequest = userClarificationRequest != null
        if (!hasReasoning && !hasAnswerChunk && !hasToolActivity && !hasUserClarificationRequest) {
            return
        }

        if (hasReasoning) {
            thinkingStatus.append(reasoning)
        }
        if (hasToolActivity) {
            thinkingStatus.appendToolActivity(toolActivity.displayText)
        }
        if (userClarificationRequest != null) {
            thinkingStatus.requestUserAnswer(userClarificationRequest)
        }
        if (hasAnswerChunk) {
            if (!this.hasAnswer) {
                AlternativelyPromptStatusBar.set(project, "$PLUGIN_NAME answer is streaming...")
                thinkingStatus.setPrimaryAction(
                    text = "Answer streaming for prompt \"$promptSnippet\"",
                    accessibleName = "Open streaming answer in prompt history",
                    accessibleDescription = "Open streaming answer for prompt: $promptSnippet",
                ) {
                    showHistoryWindow(grabFocus = true)
                }
            }
            this.hasAnswer = true
            thinkingStatus.setActivity("Streaming answer...")
        }

        history.append(
            reasoning = if (hasReasoning) reasoning else null,
            answer = if (hasAnswerChunk) answer else null,
            toolActivity = toolActivity?.transcriptText,
        )

        if (hasAnswerChunk && shouldAutomaticallyOpenAnswersWindow()) {
            automaticallyOpenedAnswersWindow = true
            showHistoryWindowLater(grabFocus = false)
        }
    }

    @Synchronized
    fun setPromptTranscript(promptTranscript: String) {
        val normalizedPromptTranscript = promptTranscript.trim()
        if (normalizedPromptTranscript.isBlank()) {
            return
        }

        history.setPromptTranscript(normalizedPromptTranscript)
    }

    @Synchronized
    fun finish(): Boolean {
        if (hasAnswer) {
            thinkingStatus.dispose()
        } else {
            thinkingStatus.finish()
        }
        history.complete(hasAnswer)
        if (hasAnswer) {
            showAnswerCompletion()
        }
        return hasAnswer
    }

    @Synchronized
    fun showError(message: String) {
        thinkingStatus.dispose()
        history.fail(message)
        LlmNotifications.errorAction(project, message, "Retry", retryAction)
    }

    @Synchronized
    fun cancel() {
        thinkingStatus.dispose()
        history.cancel()
    }

    fun setCancelAction(cancel: () -> Unit) {
        thinkingStatus.setCancelAction(cancel)
    }

    fun setActivity(activity: String) {
        thinkingStatus.setActivity(activity)
    }

    private fun showHistoryWindow(grabFocus: Boolean) {
        project.service<QuestionAnswerHistoryWindowService>().showHistory(
            preferredSelectedId = history.id,
            focusAnswer = true,
            grabFocus = grabFocus,
        )
    }

    private fun showAnswerCompletion() {
        val alreadyOpenedAnswersWindow = automaticallyOpenedAnswersWindow
        ApplicationManager.getApplication().invokeLater(
            {
                if (project.isDisposed) {
                    return@invokeLater
                }

                if (LlmSettingsState.instance.state.automaticallyOpenAnswersWindow) {
                    if (!alreadyOpenedAnswersWindow) {
                        showHistoryWindow(grabFocus = false)
                    }
                    return@invokeLater
                }

                project
                    .service<AlternativelyPromptGenerationSessionService>()
                    .showAnswerComplete(editor) {
                        showHistoryWindow(grabFocus = true)
                    }
            },
            ModalityState.defaultModalityState(),
        )
    }

    private fun showHistoryWindowLater(grabFocus: Boolean) {
        ApplicationManager.getApplication().invokeLater(
            {
                if (!project.isDisposed) {
                    showHistoryWindow(grabFocus)
                }
            },
            ModalityState.defaultModalityState(),
        )
    }

    private fun shouldAutomaticallyOpenAnswersWindow(): Boolean =
        !automaticallyOpenedAnswersWindow && LlmSettingsState.instance.state.automaticallyOpenAnswersWindow

    private companion object {
        const val ANSWER_STATUS_PROMPT_SNIPPET_LENGTH = 64
    }
}

private data class QuestionContext(
    val documentText: String,
    val filePath: String?,
    val targetDescription: String,
    val targetText: String,
)

private data class QuestionTarget(
    val description: String,
    val text: String,
)
