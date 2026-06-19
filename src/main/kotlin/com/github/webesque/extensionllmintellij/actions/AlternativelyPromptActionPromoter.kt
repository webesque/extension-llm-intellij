package com.github.webesque.extensionllmintellij.actions

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPromoter
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext

class AlternativelyPromptActionPromoter : ActionPromoter {
    override fun promote(actions: List<AnAction>, context: DataContext): List<AnAction>? {
        if (CommonDataKeys.PROJECT.getData(context) == null || CommonDataKeys.EDITOR.getData(context) == null) {
            return null
        }

        val actionManager = ActionManager.getInstance()
        val alternativelyPromptActions = actions.filter { action ->
            actionManager.getId(action) in ALTERNATIVELY_PROMPT_ACTION_IDS
        }

        return alternativelyPromptActions.takeIf { it.isNotEmpty() }
    }

    private companion object {
        val ALTERNATIVELY_PROMPT_ACTION_IDS = setOf(
            "AlternativelyPrompt.GenerateFromPrompt",
            "AlternativelyPrompt.AskAboutSelection",
        )
    }
}
