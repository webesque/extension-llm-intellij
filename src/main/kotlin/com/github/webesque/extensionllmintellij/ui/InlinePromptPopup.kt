package com.github.webesque.extensionllmintellij.ui

import com.github.webesque.extensionllmintellij.PluginBrand
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.ui.JBColor
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Frame
import java.awt.Point
import java.awt.Window
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities

object InlinePromptPopup {

    private const val DEFAULT_PROMPT = "generate followup code"
    private val DEFAULT_HINT_TEXT: String =
        MultilineSubmitShortcut.hint(" Empty prompt uses the default request.")

    fun show(
        project: Project,
        editor: Editor,
        placeholder: String = DEFAULT_PROMPT,
        emptyPrompt: String = DEFAULT_PROMPT,
        hintText: String = DEFAULT_HINT_TEXT,
        title: String = PluginBrand.NAME,
        kind: InlinePromptPopupKind = InlinePromptPopupKind.CODE_GENERATION,
        onSubmit: (String) -> Unit,
    ) {
        val popupSize = popupSize(editor)
        lateinit var popup: JBPopup

        val promptArea = JBTextArea(8, 96).apply {
            lineWrap = true
            wrapStyleWord = true
            border = JBUI.Borders.empty(4)
            emptyText.text = placeholder
            accessibleContext.accessibleName = "Prompt"
            accessibleContext.accessibleDescription = hintText
        }
        val titleLabel = JBLabel(title).apply {
            font = font.deriveFont(Font.BOLD)
            foreground = kind.titleForeground
            border = JBUI.Borders.empty(6, 8)
        }
        val titlePanel = JPanel(BorderLayout()).apply {
            isOpaque = true
            background = kind.titleBackground
            border = JBUI.Borders.customLine(UIUtil.getBoundsColor(), 0, 0, 1, 0)
            accessibleContext.accessibleName = title
            add(titleLabel, BorderLayout.CENTER)
        }
        val promptScrollPane = JBScrollPane(promptArea).apply {
            border = JBUI.Borders.empty()
        }
        val shortcutHint = JBLabel(hintText).apply {
            foreground = UIUtil.getLabelForeground()
            font = font.deriveFont(Font.BOLD)
            border = JBUI.Borders.emptyTop(2)
        }
        val submitButton = JButton("Submit").apply {
            accessibleContext.accessibleDescription = "Submit the prompt."
            addActionListener {
                submit(popup, promptArea, emptyPrompt, onSubmit)
            }
        }
        val cancelButton = JButton("Cancel").apply {
            accessibleContext.accessibleDescription = "Close the prompt without generating code."
            addActionListener {
                popup.cancel()
            }
        }
        val buttonsPanel = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(cancelButton)
            add(submitButton)
        }
        val footerPanel = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(shortcutHint, BorderLayout.CENTER)
            add(buttonsPanel, BorderLayout.EAST)
        }
        val bodyPanel = JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(8))).apply {
            border = JBUI.Borders.empty(8)
            add(promptScrollPane, BorderLayout.CENTER)
            add(footerPanel, BorderLayout.SOUTH)
        }
        val panel = JPanel(BorderLayout()).apply {
            preferredSize = popupSize
            minimumSize = Dimension(JBUI.scale(420), JBUI.scale(180))
            accessibleContext.accessibleName = "$title prompt"
            add(titlePanel, BorderLayout.NORTH)
            add(bodyPanel, BorderLayout.CENTER)
        }
        installPopupDrag(
            rootPanel = panel,
            ownerWindow = SwingUtilities.getWindowAncestor(editor.component),
            titlePanel,
            titleLabel,
        )

        promptArea.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "insert-break")
        promptArea.inputMap.put(MultilineSubmitShortcut.submitKeyStroke, "submitPrompt")
        promptArea.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancelPrompt")
        promptArea.actionMap.put(
            "submitPrompt",
            object : AbstractAction() {
                override fun actionPerformed(event: java.awt.event.ActionEvent?) {
                    submit(popup, promptArea, emptyPrompt, onSubmit)
                }
            },
        )
        promptArea.actionMap.put(
            "cancelPrompt",
            object : AbstractAction() {
                override fun actionPerformed(event: java.awt.event.ActionEvent?) {
                    popup.cancel()
                }
            },
        )

        popup = JBPopupFactory
            .getInstance()
            .createComponentPopupBuilder(panel, promptArea)
            .setMovable(true)
            .setResizable(true)
            .setRequestFocus(true)
            .setCancelOnClickOutside(false)
            .setCancelOnWindowDeactivation(false)
            .createPopup()
            .also {
                it.addListener(
                    object : JBPopupListener {
                        override fun onClosed(event: LightweightWindowEvent) {
                            restoreEditorFocus(project, editor)
                        }
                    },
                )
            }

        showNearEditorBottom(popup, editor, popupSize)
    }

    private fun submit(
        popup: JBPopup,
        promptArea: JBTextArea,
        emptyPrompt: String,
        onSubmit: (String) -> Unit,
    ) {
        val prompt = promptArea.text.trim().ifBlank { emptyPrompt }

        popup.cancel()
        onSubmit(prompt)
    }

    private fun restoreEditorFocus(project: Project, editor: Editor) {
        ApplicationManager.getApplication().invokeLater(
            {
                if (!project.isDisposed) {
                    IdeFocusManager.getInstance(project).requestFocus(editor.contentComponent, true)
                }
            },
            ModalityState.defaultModalityState(),
        )
    }

    private fun popupSize(editor: Editor): Dimension {
        val visibleWidth = editor.contentComponent.visibleRect.width
            .takeIf { it > 0 }
            ?: editor.component.width
        val horizontalInset = JBUI.scale(96)
        val minWidth = JBUI.scale(640)
        val maxWidth = JBUI.scale(1100)
        val availableWidth = (visibleWidth - horizontalInset).coerceAtLeast(JBUI.scale(360))
        val width = availableWidth
            .coerceAtLeast(minWidth.coerceAtMost(availableWidth))
            .coerceAtMost(maxWidth)

        return Dimension(width, JBUI.scale(240))
    }

    private fun showNearEditorBottom(popup: JBPopup, editor: Editor, popupSize: Dimension) {
        val component = editor.contentComponent
        val visibleRect = component.visibleRect
        val margin = JBUI.scale(16)
        val bottomOffset = JBUI.scale(72)
        val minX = visibleRect.x + margin
        val maxX = visibleRect.x + visibleRect.width - popupSize.width - margin
        val centeredX = visibleRect.x + (visibleRect.width - popupSize.width) / 2
        val x = if (maxX >= minX) {
            centeredX.coerceIn(minX, maxX)
        } else {
            minX
        }
        val y = (visibleRect.y + visibleRect.height - popupSize.height - bottomOffset)
            .coerceAtLeast(visibleRect.y + margin)

        popup.show(RelativePoint(component, Point(x, y)))
    }

    private fun installPopupDrag(
        rootPanel: JComponent,
        ownerWindow: Window?,
        vararg dragHandles: JComponent,
    ) {
        var dragStartScreen: Point? = null
        var windowStartLocation: Point? = null
        val dragListener = object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) {
                val window = draggablePopupWindow(rootPanel, ownerWindow) ?: return
                dragStartScreen = event.locationOnScreen
                windowStartLocation = window.location
            }

            override fun mouseDragged(event: MouseEvent) {
                val startScreen = dragStartScreen ?: return
                val startLocation = windowStartLocation ?: return
                val window = draggablePopupWindow(rootPanel, ownerWindow) ?: return
                val currentScreen = event.locationOnScreen
                window.setLocation(
                    startLocation.x + currentScreen.x - startScreen.x,
                    startLocation.y + currentScreen.y - startScreen.y,
                )
            }

            override fun mouseReleased(event: MouseEvent) {
                dragStartScreen = null
                windowStartLocation = null
            }
        }

        dragHandles.forEach { handle ->
            handle.cursor = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)
            handle.addMouseListener(dragListener)
            handle.addMouseMotionListener(dragListener)
        }
    }

    private fun draggablePopupWindow(rootPanel: JComponent, ownerWindow: Window?): Window? {
        val window = SwingUtilities.getWindowAncestor(rootPanel) ?: return null
        if (window === ownerWindow || window is Frame) {
            return null
        }
        return window
    }
}

enum class InlinePromptPopupKind(
    val titleBackground: JBColor,
    val titleForeground: JBColor,
) {
    CODE_GENERATION(
        titleBackground = JBColor(Color(255, 239, 216), Color(73, 52, 28)),
        titleForeground = JBColor(Color(68, 45, 14), Color(250, 226, 195)),
    ),
    QUESTION(
        titleBackground = JBColor(Color(219, 236, 255), Color(32, 53, 72)),
        titleForeground = JBColor(Color(20, 43, 68), Color(222, 236, 252)),
    ),
}
