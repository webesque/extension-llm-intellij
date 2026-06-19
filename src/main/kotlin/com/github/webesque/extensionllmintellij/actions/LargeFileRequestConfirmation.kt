package com.github.webesque.extensionllmintellij.actions

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages

internal object LargeFileRequestConfirmation {
    fun confirm(project: Project, textLength: Int): Boolean {
        if (!LargeFileContextPolicy.requiresWarning(textLength)) {
            return true
        }

        val warningConfirmed = Messages.showOkCancelDialog(
            project,
            LargeFileContextPolicy.warningMessage(textLength),
            "Send Large File to Provider",
            "Continue",
            "Cancel",
            Messages.getWarningIcon(),
        ) == Messages.OK

        return LargeFileContextPolicy.shouldStartGeneration(textLength, warningConfirmed)
    }
}
