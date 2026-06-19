package com.github.webesque.extensionllmintellij.actions

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileEditorManager

object AlternativelyPromptEditorContext {
    fun editor(event: AnActionEvent): Editor? =
        event.getData(CommonDataKeys.EDITOR)
            ?: event.project?.let { FileEditorManager.getInstance(it).selectedTextEditor }
}
