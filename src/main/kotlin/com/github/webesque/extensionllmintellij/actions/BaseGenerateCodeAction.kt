package com.github.webesque.extensionllmintellij.actions

import com.github.webesque.extensionllmintellij.generation.GenerationQueueSubmission
import com.github.webesque.extensionllmintellij.generation.PromptSnippetFormatter
import com.github.webesque.extensionllmintellij.generation.AlternativelyPromptGenerationQueuePermit
import com.github.webesque.extensionllmintellij.generation.AlternativelyPromptGenerationQueueService
import com.github.webesque.extensionllmintellij.generation.AlternativelyPromptGenerationSessionService
import com.github.webesque.extensionllmintellij.generation.ProjectRelativeFilePath
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryService
import com.github.webesque.extensionllmintellij.llm.LlmClientException
import com.github.webesque.extensionllmintellij.llm.LlmGenerationService
import com.github.webesque.extensionllmintellij.scope.StreamingCodeInsertionFormatter
import com.github.webesque.extensionllmintellij.ui.LlmNotifications
import com.github.webesque.extensionllmintellij.ui.AlternativelyPromptThinkingStatusLine
import com.github.webesque.extensionllmintellij.ui.QuestionAnswerHistoryWindowService
import com.github.webesque.extensionllmintellij.ui.RawModelResponseDialog
import com.github.webesque.extensionllmintellij.ui.SelectionAnswerSourceContext
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.RangeMarker
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages

abstract class BaseGenerateCodeAction : AnAction(), DumbAware {
    private val codeGenerationFlow = CodeGenerationFlow()

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible =
            event.project != null && AlternativelyPromptEditorContext.editor(event) != null
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    protected fun generateAndInsert(
        project: Project,
        editor: Editor,
        prompt: String,
        immediateOffset: Int,
        queuedLineIndex: Int,
    ) {
        codeGenerationFlow.generateAndInsert(project, editor, prompt, immediateOffset, queuedLineIndex)
    }

    protected fun generateAndReplaceSelection(
        project: Project,
        editor: Editor,
        prompt: String,
        selection: SelectionPrompt,
    ) {
        codeGenerationFlow.generateAndReplaceSelection(project, editor, prompt, selection)
    }
}

internal class CodeGenerationFlow {
    fun generateAndInsert(
        project: Project,
        editor: Editor,
        prompt: String,
        immediateOffset: Int,
        queuedLineIndex: Int,
    ) {
        val document = editor.document
        if (!LargeFileRequestConfirmation.confirm(project, document.textLength)) {
            return
        }

        val generationQueue = project.service<AlternativelyPromptGenerationQueueService>()
        val immediateJob: (AlternativelyPromptGenerationQueuePermit) -> Unit = { permit ->
            startGenerateAndInsert(
                project = project,
                editor = editor,
                prompt = prompt,
                insertionTarget = InsertionStartTarget.Offset(immediateOffset),
                queuePermit = permit,
            )
        }

        when (generationQueue.submitOrBusy(document, immediateJob)) {
            GenerationQueueSubmission.Started -> Unit
            GenerationQueueSubmission.Queued -> Unit
            GenerationQueueSubmission.Busy -> queueGenerateAndInsert(
                project = project,
                editor = editor,
                prompt = prompt,
                queuedLineIndex = queuedLineIndex,
            )
        }
    }

    private fun queueGenerateAndInsert(
        project: Project,
        editor: Editor,
        prompt: String,
        queuedLineIndex: Int,
    ) {
        val document = editor.document
        val fileLabel = generationFileLabel(project, document)
        if (!confirmQueueGeneration(project, fileLabel)) {
            return
        }

        val queuedJob: (AlternativelyPromptGenerationQueuePermit) -> Unit = { permit ->
            startGenerateAndInsert(
                project = project,
                editor = editor,
                prompt = prompt,
                insertionTarget = InsertionStartTarget.LineStart(queuedLineIndex),
                queuePermit = permit,
            )
        }

        when (project.service<AlternativelyPromptGenerationQueueService>().queueOrStart(document, queuedJob)) {
            GenerationQueueSubmission.Started -> Unit
            GenerationQueueSubmission.Queued -> {
                LlmNotifications.info(project, "$PLUGIN_NAME queued this prompt for $fileLabel.")
            }
            GenerationQueueSubmission.Busy -> Unit
        }
    }

    private fun startGenerateAndInsert(
        project: Project,
        editor: Editor,
        prompt: String,
        insertionTarget: InsertionStartTarget,
        queuePermit: AlternativelyPromptGenerationQueuePermit,
    ) {
        val document = editor.document
        ProgressManager.getInstance().run(
            object : Task.Backgroundable(project, "Generating $PLUGIN_NAME", true) {
                override fun run(indicator: ProgressIndicator) {
                    var streamingInsertion: BufferedStreamingEditorInsertion? = null
                    var thinkingStatus: AlternativelyPromptThinkingStatusLine? = null
                    var history: QuestionAnswerHistoryService.QuestionAnswerHistoryHandle? = null

                    try {
                        indicator.text = "Preparing request"
                        thinkingStatus = AlternativelyPromptThinkingStatusLine.startCodeGeneration(project, editor) {
                            indicator.cancel()
                        }
                        thinkingStatus?.setActivity("Preparing request...")
                        val targetOffset = insertionTarget.resolve(document, indicator)
                        val generationContext = GenerationContextFactory.prepareGenerationContext(
                            project,
                            document,
                            targetOffset,
                            indicator,
                        )
                        val generationHistory = startCodeGenerationHistory(project, editor, prompt, targetOffset)
                        history = generationHistory
                        val insertionMarker = createInsertionMarker(project, document, generationContext, indicator)
                        val activeInsertion = BufferedStreamingEditorInsertion(
                            project = project,
                            editor = editor,
                            insertionMarker = insertionMarker,
                            formatter = StreamingCodeInsertionFormatter(generationContext.insertionPlan),
                        )
                        streamingInsertion = activeInsertion

                        indicator.text = "Calling provider"
                        thinkingStatus?.setActivity("Waiting for provider response...")
                        val streamResult = project
                            .service<LlmGenerationService>()
                            .streamCode(
                                prompt,
                                generationContext.documentText,
                                generationContext.filePath,
                                generationContext.insertionTarget,
                                indicator,
                                generationContext.prefixContext,
                            ) { chunk ->
                                thinkingStatus?.append(chunk.reasoning)
                                thinkingStatus?.appendToolActivity(chunk.toolCallActivity?.displayText)
                                thinkingStatus?.requestUserAnswer(chunk.userClarificationRequest)
                                generationHistory.append(
                                    reasoning = chunk.reasoning,
                                    answer = null,
                                    toolActivity = chunk.toolCallActivity?.transcriptText,
                                )
                                chunk.content?.let {
                                    thinkingStatus?.setActivity("Streaming response...")
                                    activeInsertion.append(it, indicator)
                                }
                            }
                        generationHistory.setPromptTranscript(streamResult.promptTranscript)
                        thinkingStatus?.finish()

                        val generatedText = activeInsertion.finish(indicator)
                        if (generatedText == null) {
                            generationHistory.complete(hasAnswer = false)
                            showRawResponse(project, streamResult.rawResponse, streamResult.promptTranscript)
                        } else {
                            generationHistory.append(reasoning = null, answer = generatedText)
                            generationHistory.complete(hasAnswer = true)
                            showGenerationHistoryNotification(
                                project = project,
                                editor = editor,
                                historyEntryId = generationHistory.id,
                            )
                        }
                    } catch (exception: ProcessCanceledException) {
                        thinkingStatus?.dispose()
                        streamingInsertion?.dispose()
                        history?.cancel()
                        throw exception
                    } catch (exception: LlmClientException) {
                        thinkingStatus?.dispose()
                        streamingInsertion?.dispose()
                        val message = exception.message ?: "Provider request failed."
                        history?.fail(message)
                        LlmNotifications.errorAction(project, message, "Retry") {
                            retryGenerateAndInsert(project, editor, prompt, insertionTarget)
                        }
                    } catch (exception: Exception) {
                        thinkingStatus?.dispose()
                        streamingInsertion?.dispose()
                        val message = "Could not generate code: ${exception.message}"
                        history?.fail(message)
                        LlmNotifications.errorAction(project, message, "Retry") {
                            retryGenerateAndInsert(project, editor, prompt, insertionTarget)
                        }
                    } finally {
                        queuePermit.release()
                    }
                }
            },
        )
    }

    fun generateAndReplaceSelection(
        project: Project,
        editor: Editor,
        prompt: String,
        selection: SelectionPrompt,
    ) {
        val document = editor.document
        if (!LargeFileRequestConfirmation.confirm(project, document.textLength)) {
            return
        }

        val job: (AlternativelyPromptGenerationQueuePermit) -> Unit = { permit ->
            startGenerateAndReplaceSelection(
                project = project,
                editor = editor,
                prompt = prompt,
                selection = selection,
                queuePermit = permit,
            )
        }

        when (project.service<AlternativelyPromptGenerationQueueService>().submitOrBusy(document, job)) {
            GenerationQueueSubmission.Started -> Unit
            GenerationQueueSubmission.Queued -> Unit
            GenerationQueueSubmission.Busy -> {
                LlmNotifications.warn(
                    project,
                    "$PLUGIN_NAME is already generating code for ${generationFileLabel(project, document)}. " +
                        "Replacement prompts cannot be queued safely; wait for the active generation to finish and try again.",
                )
            }
        }
    }

    private fun startGenerateAndReplaceSelection(
        project: Project,
        editor: Editor,
        prompt: String,
        selection: SelectionPrompt,
        queuePermit: AlternativelyPromptGenerationQueuePermit,
    ) {
        val document = editor.document
        ProgressManager.getInstance().run(
            object : Task.Backgroundable(project, "Replacing Selection with $PLUGIN_NAME", true) {
                override fun run(indicator: ProgressIndicator) {
                    var streamingReplacement: BufferedStreamingEditorReplacement? = null
                    var thinkingStatus: AlternativelyPromptThinkingStatusLine? = null
                    var history: QuestionAnswerHistoryService.QuestionAnswerHistoryHandle? = null

                    try {
                        indicator.text = "Preparing replacement"
                        thinkingStatus = AlternativelyPromptThinkingStatusLine.startCodeGeneration(project, editor) {
                            indicator.cancel()
                        }
                        thinkingStatus?.setActivity("Preparing replacement...")
                        val replacementContext = GenerationContextFactory.prepareSelectedReplacementContext(
                            project,
                            document,
                            selection,
                            indicator,
                        )
                        val generationHistory = startCodeGenerationHistory(project, editor, prompt, replacementContext.startOffset)
                        history = generationHistory
                        val replacementMarker = createSelectedReplacementMarker(
                            project,
                            document,
                            replacementContext,
                            indicator,
                        )
                        val activeReplacement = BufferedStreamingEditorReplacement(
                            project = project,
                            editor = editor,
                            replacementMarker = replacementMarker,
                            formatter = StreamingCodeInsertionFormatter(replacementContext.insertionPlan),
                            preserveTrailingLineSeparator = replacementContext.preserveTrailingLineSeparator,
                        )
                        streamingReplacement = activeReplacement

                        indicator.text = "Calling provider"
                        thinkingStatus?.setActivity("Waiting for provider response...")
                        val streamResult = project
                            .service<LlmGenerationService>()
                            .streamCode(
                                prompt,
                                replacementContext.documentText,
                                replacementContext.filePath,
                                replacementContext.insertionTarget,
                                indicator,
                                replacementContext.documentText,
                            ) { chunk ->
                                thinkingStatus?.append(chunk.reasoning)
                                thinkingStatus?.appendToolActivity(chunk.toolCallActivity?.displayText)
                                thinkingStatus?.requestUserAnswer(chunk.userClarificationRequest)
                                generationHistory.append(
                                    reasoning = chunk.reasoning,
                                    answer = null,
                                    toolActivity = chunk.toolCallActivity?.transcriptText,
                                )
                                chunk.content?.let {
                                    thinkingStatus?.setActivity("Streaming response...")
                                    activeReplacement.append(it, indicator)
                                }
                            }
                        generationHistory.setPromptTranscript(streamResult.promptTranscript)
                        thinkingStatus?.finish()

                        val generatedText = activeReplacement.finish(indicator)
                        if (generatedText == null) {
                            generationHistory.complete(hasAnswer = false)
                            showRawResponse(project, streamResult.rawResponse, streamResult.promptTranscript)
                        } else {
                            generationHistory.append(reasoning = null, answer = generatedText)
                            generationHistory.complete(hasAnswer = true)
                            showGenerationHistoryNotification(
                                project = project,
                                editor = editor,
                                historyEntryId = generationHistory.id,
                            )
                        }
                    } catch (exception: ProcessCanceledException) {
                        thinkingStatus?.dispose()
                        streamingReplacement?.dispose()
                        history?.cancel()
                        throw exception
                    } catch (exception: LlmClientException) {
                        thinkingStatus?.dispose()
                        streamingReplacement?.dispose()
                        val message = exception.message ?: "Provider request failed."
                        history?.fail(message)
                        LlmNotifications.errorAction(project, message, "Retry") {
                            generateAndReplaceSelection(project, editor, prompt, selection)
                        }
                    } catch (exception: Exception) {
                        thinkingStatus?.dispose()
                        streamingReplacement?.dispose()
                        val message = "Could not replace selection: ${exception.message}"
                        history?.fail(message)
                        LlmNotifications.errorAction(project, message, "Retry") {
                            generateAndReplaceSelection(project, editor, prompt, selection)
                        }
                    } finally {
                        queuePermit.release()
                    }
                }
            },
        )
    }

    private fun confirmQueueGeneration(project: Project, fileLabel: String): Boolean =
        Messages.showOkCancelDialog(
            project,
            "$PLUGIN_NAME is already generating code for $fileLabel.\n\nQueue this prompt to run after the active request finishes?",
            "$PLUGIN_NAME generation running",
            "Queue Prompt",
            "Cancel",
            Messages.getQuestionIcon(),
        ) == Messages.OK

    private fun retryGenerateAndInsert(
        project: Project,
        editor: Editor,
        prompt: String,
        insertionTarget: InsertionStartTarget,
    ) {
        if (project.isDisposed) {
            return
        }

        val document = editor.document
        if (!LargeFileRequestConfirmation.confirm(project, document.textLength)) {
            return
        }

        val retryJob: (AlternativelyPromptGenerationQueuePermit) -> Unit = { permit ->
            startGenerateAndInsert(
                project = project,
                editor = editor,
                prompt = prompt,
                insertionTarget = insertionTarget,
                queuePermit = permit,
            )
        }

        when (project.service<AlternativelyPromptGenerationQueueService>().submitOrBusy(document, retryJob)) {
            GenerationQueueSubmission.Started -> Unit
            GenerationQueueSubmission.Queued -> Unit
            GenerationQueueSubmission.Busy -> {
                LlmNotifications.warn(
                    project,
                    "$PLUGIN_NAME is already generating code for ${generationFileLabel(project, document)}. " +
                        "Wait for the active generation to finish and try again.",
                )
            }
        }
    }

    private fun generationFileLabel(project: Project, document: Document): String =
        ProjectRelativeFilePath.fromDocument(project, document) ?: "this file"

    private fun createInsertionMarker(
        project: Project,
        document: Document,
        generationContext: GenerationContext,
        indicator: ProgressIndicator,
    ): RangeMarker {
        val application = ApplicationManager.getApplication()
        var marker: RangeMarker? = null
        val createMarker = Runnable {
            indicator.checkCanceled()
            if (project.isDisposed) {
                throw ProcessCanceledException()
            }
            if (document.modificationStamp != generationContext.documentModificationStamp) {
                throw LlmClientException("The document changed before generation started. Run the generation again.")
            }
            if (generationContext.insertionPlan.offset !in 0..document.textLength) {
                throw LlmClientException("The insertion location is no longer valid.")
            }

            marker = document.createRangeMarker(generationContext.insertionPlan.offset, generationContext.insertionPlan.offset)
        }

        if (application.isDispatchThread) {
            createMarker.run()
        } else {
            application.invokeAndWait(createMarker, ModalityState.defaultModalityState())
        }

        return marker ?: throw LlmClientException("Could not create an insertion marker.")
    }

    private fun createSelectedReplacementMarker(
        project: Project,
        document: Document,
        replacementContext: SelectedReplacementContext,
        indicator: ProgressIndicator,
    ): RangeMarker {
        val application = ApplicationManager.getApplication()
        var marker: RangeMarker? = null
        val createMarker = Runnable {
            indicator.checkCanceled()
            if (project.isDisposed) {
                throw ProcessCanceledException()
            }
            if (document.modificationStamp != replacementContext.documentModificationStamp) {
                throw LlmClientException("The document changed before replacement started. Run the generation again.")
            }
            if (
                replacementContext.startOffset !in 0..document.textLength ||
                replacementContext.endOffset !in replacementContext.startOffset..document.textLength
            ) {
                throw LlmClientException("The selected replacement range is no longer valid.")
            }

            marker = document.createRangeMarker(replacementContext.startOffset, replacementContext.endOffset)
        }

        if (application.isDispatchThread) {
            createMarker.run()
        } else {
            application.invokeAndWait(createMarker, ModalityState.defaultModalityState())
        }

        return marker ?: throw LlmClientException("Could not track the selected replacement range.")
    }

    private fun showRawResponse(project: Project, rawResponse: String, promptTranscript: String) {
        ApplicationManager.getApplication().invokeLater(
            {
                if (!project.isDisposed) {
                    RawModelResponseDialog(project, rawResponse, promptTranscript).show()
                }
            },
            ModalityState.defaultModalityState(),
        )
    }

    private fun showGenerationHistoryNotification(
        project: Project,
        editor: Editor,
        historyEntryId: Long,
    ) {
        ApplicationManager.getApplication().invokeLater(
            {
                if (project.isDisposed) {
                    return@invokeLater
                }

                project
                    .service<AlternativelyPromptGenerationSessionService>()
                    .showGenerationComplete(editor) {
                        openHistory(project, historyEntryId)
                    }
            },
            ModalityState.defaultModalityState(),
        )
    }

    private fun startCodeGenerationHistory(
        project: Project,
        editor: Editor,
        prompt: String,
        sourceOffset: Int,
    ): QuestionAnswerHistoryService.QuestionAnswerHistoryHandle =
        project.service<QuestionAnswerHistoryService>().startCodeGeneration(
            prompt = prompt,
            sourceContext = codeGenerationSourceContext(project, editor, prompt, sourceOffset),
        )

    private fun codeGenerationSourceContext(
        project: Project,
        editor: Editor,
        prompt: String,
        sourceOffset: Int,
    ): SelectionAnswerSourceContext {
        val document = editor.document
        val lineIndex = lineIndexForOffset(document, sourceOffset)
        val file = FileDocumentManager.getInstance().getFile(document)

        return SelectionAnswerSourceContext(
            promptSnippet = PromptSnippetFormatter.snippet(prompt),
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

    private fun openHistory(project: Project, historyEntryId: Long) {
        if (project.isDisposed) {
            return
        }

        project.service<QuestionAnswerHistoryWindowService>().showHistory(
            preferredSelectedId = historyEntryId,
            focusAnswer = true,
        )
    }
}
