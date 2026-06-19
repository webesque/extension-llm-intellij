package com.github.webesque.extensionllmintellij.ui

import com.github.webesque.extensionllmintellij.PluginBrand
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project

object LlmNotifications {

    private const val GROUP_ID = PluginBrand.NOTIFICATION_GROUP_ID

    fun info(project: Project, message: String) {
        notify(project, message, NotificationType.INFORMATION)
    }

    fun infoAction(
        project: Project,
        message: String,
        actionText: String,
        action: () -> Unit,
    ) {
        notifyAction(project, message, NotificationType.INFORMATION, actionText, action)
    }

    fun errorAction(
        project: Project,
        message: String,
        actionText: String,
        action: () -> Unit,
    ) {
        notifyAction(project, message, NotificationType.ERROR, actionText, action)
    }

    private fun notifyAction(
        project: Project,
        message: String,
        type: NotificationType,
        actionText: String,
        action: () -> Unit,
    ) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(message, type)
            .addAction(
                object : NotificationAction(actionText) {
                    override fun actionPerformed(event: AnActionEvent, notification: Notification) {
                        notification.expire()
                        action()
                    }
                },
            )
            .notify(project)
    }

    fun warn(project: Project, message: String) {
        notify(project, message, NotificationType.WARNING)
    }

    fun error(project: Project, message: String) {
        notify(project, message, NotificationType.ERROR)
    }

    private fun notify(project: Project, message: String, type: NotificationType) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(message, type)
            .notify(project)
    }
}
