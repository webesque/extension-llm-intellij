package com.github.webesque.extensionllmintellij.settings

import com.github.webesque.extensionllmintellij.PluginBrand
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.StartupActivity
import java.util.concurrent.atomic.AtomicBoolean

class AlternativelyPromptConfigurationStartupActivity : StartupActivity.DumbAware {
    override fun runActivity(project: Project) {
        AlternativelyPromptConfigurationWarning.showIfNeeded(project)
    }
}

object AlternativelyPromptConfigurationWarning {
    private const val GROUP_ID = PluginBrand.NOTIFICATION_GROUP_ID
    private val shownThisSession = AtomicBoolean(false)

    fun showIfNeeded(project: Project) {
        val settings = LlmSettingsState.instance.state
        if (LlmSettingsState.isProviderConfigured(settings)) {
            return
        }
        if (!shownThisSession.compareAndSet(false, true)) {
            return
        }

        NotificationGroupManager
            .getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(
                "${PluginBrand.NAME} needs a provider base URL before it can generate code or answer questions.",
                NotificationType.WARNING,
            )
            .addAction(
                object : NotificationAction("Configure ${PluginBrand.NAME}") {
                    override fun actionPerformed(event: AnActionEvent, notification: Notification) {
                        notification.expire()
                        ShowSettingsUtil
                            .getInstance()
                            .showSettingsDialog(project, LlmSettingsConfigurable::class.java)
                    }
                },
            )
            .notify(project)
    }
}
