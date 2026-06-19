package com.github.webesque.extensionllmintellij.generation

import com.github.webesque.extensionllmintellij.PluginBrand
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.event.ActionListener
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer

@Service(Service.Level.PROJECT)
class AlternativelyPromptGenerationSessionService {

    private var completionPopup: JBPopup? = null
    private var autoHideTimer: Timer? = null

    fun clearGenerationNotification() {
        clearCompletionNotification()
    }

    fun clearCompletionNotification() {
        stopAutoHideTimer()
        completionPopup?.cancel()
        completionPopup = null
    }

    fun showGenerationComplete(
        editor: Editor,
        openHistory: () -> Unit,
    ) {
        showCompletion(
            editor = editor,
            title = "${PluginBrand.NAME}: Code ready",
            openHistory = openHistory,
        )
    }

    fun showAnswerComplete(
        editor: Editor,
        openHistory: () -> Unit,
    ) {
        showCompletion(
            editor = editor,
            title = "${PluginBrand.NAME}: Answer ready",
            openHistory = openHistory,
        )
    }

    private fun showCompletion(
        editor: Editor,
        title: String,
        openHistory: () -> Unit,
    ) {
        clearCompletionNotification()

        val popup = createCompletionPopup(title, openHistory)
        completionPopup = popup
        scheduleAutoHide(popup)
        showNearEditorBottomRight(editor, popup)
        pauseAutoHideIfPopupHasFocus(popup)
    }

    private fun createCompletionPopup(title: String, openHistory: () -> Unit): JBPopup {
        val historyLink = actionLink("Open history") {
            clearCompletionNotification()
            openHistory()
        }
        val dismissLink = actionLink("Dismiss") {
            clearCompletionNotification()
        }
        val actionsPanel = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(12), 0)).apply {
            isOpaque = false
            add(historyLink)
            add(dismissLink)
        }
        val panel = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            border = JBUI.Borders.empty(10, 12)
            background = UIUtil.getPanelBackground()
            preferredSize = Dimension(JBUI.scale(430), JBUI.scale(76))
            add(
                JBLabel(title).apply {
                    font = font.deriveFont(Font.BOLD)
                },
                BorderLayout.NORTH,
            )
            add(actionsPanel, BorderLayout.SOUTH)
        }

        val popup = JBPopupFactory
            .getInstance()
            .createComponentPopupBuilder(panel, historyLink)
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .setCancelOnWindowDeactivation(false)
            .createPopup()
        installFocusedPopupAutoHidePause(popup, panel, historyLink, dismissLink)
        return popup
    }

    private fun actionLink(text: String, action: () -> Unit): ActionLink =
        ActionLink(text, ActionListener { action() }).apply {
            isFocusable = true
            accessibleContext.accessibleName = text
        }

    private fun installFocusedPopupAutoHidePause(
        popup: JBPopup,
        panel: JPanel,
        vararg focusableComponents: ActionLink,
    ) {
        val focusListener = object : FocusAdapter() {
            override fun focusGained(event: FocusEvent) {
                stopAutoHideTimer()
            }

            override fun focusLost(event: FocusEvent) {
                SwingUtilities.invokeLater {
                    if (completionPopup === popup && !hasFocusInside(panel)) {
                        scheduleAutoHide(popup)
                    }
                }
            }
        }
        focusableComponents.forEach { it.addFocusListener(focusListener) }
    }

    private fun pauseAutoHideIfPopupHasFocus(popup: JBPopup) {
        val content = popup.content
        if (content is JPanel && hasFocusInside(content)) {
            stopAutoHideTimer()
        }
    }

    private fun hasFocusInside(panel: JPanel): Boolean {
        val focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
        return focusOwner != null && SwingUtilities.isDescendingFrom(focusOwner, panel)
    }

    private fun stopAutoHideTimer() {
        autoHideTimer?.stop()
        autoHideTimer = null
    }

    private fun scheduleAutoHide(popup: JBPopup) {
        autoHideTimer?.stop()
        autoHideTimer = Timer(AUTO_HIDE_DELAY_MILLIS) {
            if (completionPopup === popup) {
                val popup = completionPopup
                completionPopup = null
                autoHideTimer = null
                popup?.cancel()
            }
        }.apply {
            isRepeats = false
            start()
        }
    }

    private fun showNearEditorBottomRight(editor: Editor, popup: JBPopup) {
        val component = editor.contentComponent
        if (!component.isShowing) {
            return
        }

        val visibleRect = component.visibleRect
        val preferredSize = popup.content.preferredSize
        val margin = JBUI.scale(20)
        val x = (visibleRect.x + visibleRect.width - preferredSize.width - margin)
            .coerceAtLeast(visibleRect.x + margin)
        val y = (visibleRect.y + visibleRect.height - preferredSize.height - margin)
            .coerceAtLeast(visibleRect.y + margin)

        popup.show(RelativePoint(component, Point(x, y)))
    }

    private companion object {
        const val AUTO_HIDE_DELAY_MILLIS = 12_000
    }
}
