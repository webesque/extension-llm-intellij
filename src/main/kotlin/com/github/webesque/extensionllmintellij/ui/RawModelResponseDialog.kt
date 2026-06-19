package com.github.webesque.extensionllmintellij.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import java.awt.Dimension
import javax.swing.JComponent

class RawModelResponseDialog(
    project: Project,
    rawResponse: String,
    promptTranscript: String = "",
) : DialogWrapper(project) {

    private val responseArea = JBTextArea(rawResponse.ifBlank { "(empty response)" }).apply {
        isEditable = false
        lineWrap = false
        rows = 22
        columns = 100
        caretPosition = 0
    }
    private val promptArea = JBTextArea(promptTranscript.ifBlank { "(prompt transcript not captured)" }).apply {
        isEditable = false
        lineWrap = false
        rows = 22
        columns = 100
        caretPosition = 0
    }

    init {
        title = "Raw Model Response"
        setOKButtonText("Close")
        init()
    }

    override fun createCenterPanel(): JComponent =
        JBTabbedPane().apply {
            addTab("Response", JBScrollPane(responseArea))
            addTab("Prompt", JBScrollPane(promptArea))
            preferredSize = Dimension(900, 520)
        }
}
