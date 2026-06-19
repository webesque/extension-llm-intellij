package com.github.webesque.extensionllmintellij.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.StatusBar

object AlternativelyPromptStatusBar {
    fun set(project: Project, message: String) {
        val application = ApplicationManager.getApplication()
        val update = Runnable {
            if (!project.isDisposed) {
                StatusBar.Info.set(message, project)
            }
        }

        if (application.isDispatchThread) {
            update.run()
        } else {
            application.invokeLater(update)
        }
    }
}
