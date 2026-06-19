package com.github.webesque.extensionllmintellij.ui

import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryService
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project

@Service(Service.Level.PROJECT)
class QuestionAnswerHistoryWindowService(
    private val project: Project,
) {
    private var dialog: QuestionAnswerHistoryDialog? = null

    fun showHistory(
        preferredSelectedId: Long? = null,
        focusAnswer: Boolean = false,
        grabFocus: Boolean = true,
    ) {
        if (project.isDisposed) {
            return
        }

        val activeDialog = dialog
            ?.takeIf { it.isOpen }
            ?: QuestionAnswerHistoryDialog(
                project = project,
                historyService = project.service<QuestionAnswerHistoryService>(),
            ).also {
                dialog = it
            }

        activeDialog.show(
            preferredSelectedId = preferredSelectedId,
            focusAnswer = focusAnswer,
            grabFocus = grabFocus,
        )
    }
}
