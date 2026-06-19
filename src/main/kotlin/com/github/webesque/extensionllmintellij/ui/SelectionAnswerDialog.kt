package com.github.webesque.extensionllmintellij.ui

import com.github.webesque.extensionllmintellij.PluginBrand
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.event.ActionListener
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.AbstractAction
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.KeyStroke
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import javax.swing.Timer
import javax.swing.text.DefaultCaret
import javax.swing.text.html.HTMLEditorKit
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser

class SelectionAnswerDialog(
    private val project: Project,
    private val sourceContext: SelectionAnswerSourceContext? = null,
) {

    private val reasoningPane = StreamingPlainTextPane("Reasoning", WRAP_COLUMN)
    private val toolActivityPane = StreamingPlainTextPane("Tool Calls", WRAP_COLUMN).apply {
        component.isVisible = false
    }
    private val promptPane = StreamingPlainTextPane("Prompt sent to provider", WRAP_COLUMN)
    private val answerPane = StreamingMarkdownPane("Answer")
    private val statusLabel = JBLabel("Thinking...").apply {
        foreground = UIUtil.getContextHelpForeground()
    }
    private val shortcutHint = JBLabel("Esc: close").apply {
        foreground = UIUtil.getLabelForeground()
        font = font.deriveFont(Font.BOLD)
    }
    private val cascadeIndex = answerWindowCascadeIndex.getAndIncrement()
    private val answerWindowSize = preferredAnswerWindowSize()
    private val frame = JFrame(
        sourceContext
            ?.titleLocation()
            ?.let { "${PluginBrand.NAME} Answer - $it" }
            ?: "${PluginBrand.NAME} Answer",
    ).apply {
        defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        contentPane = createCenterPanel()
        size = Dimension(answerWindowSize)
        preferredSize = Dimension(answerWindowSize)
        minimumSize = minimumAnswerWindowSize()
        location = cascadedInitialLocation(answerWindowSize)
    }

    private fun getPreferredFocusedComponent(): JComponent = answerPane.focusComponent

    fun show(grabFocus: Boolean = false) {
        updateOnEdt {
            if (!project.isDisposed) {
                if (grabFocus) {
                    frame.focusableWindowState = true
                    frame.isVisible = true
                    requestAnswerFocus()
                } else {
                    frame.focusableWindowState = false
                    frame.isVisible = true
                    ApplicationManager.getApplication().invokeLater {
                        if (frame.isDisplayable) {
                            frame.focusableWindowState = true
                        }
                    }
                }
            }
        }
    }

    private fun createCenterPanel(): JComponent {
        val paneSize = markdownPaneSize()
        reasoningPane.component.minimumSize = paneSize
        reasoningPane.component.preferredSize = paneSize
        toolActivityPane.component.minimumSize = Dimension(paneSize.width, JBUI.scale(96))
        toolActivityPane.component.preferredSize = Dimension(paneSize.width, JBUI.scale(140))
        answerPane.component.minimumSize = paneSize
        answerPane.component.preferredSize = paneSize
        promptPane.component.minimumSize = paneSize
        promptPane.component.preferredSize = paneSize

        val statusPanel = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            border = JBUI.Borders.empty(
                6,
                TEXT_SECTION_PADDING,
                TEXT_SECTION_PADDING,
                TEXT_SECTION_PADDING,
            )
            add(statusLabel, BorderLayout.WEST)
            add(shortcutHint, BorderLayout.EAST)
        }
        val tabs = JBTabbedPane().apply {
            addTab("Answer", answerPane.component)
            addTab("Reasoning", createReasoningPanel())
            addTab("Prompt", promptPane.component)
            selectedIndex = 0
        }

        return JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(8))).apply {
            preferredSize = Dimension(answerWindowSize)
            sourceContext?.let {
                add(createSourceHeader(it), BorderLayout.NORTH)
            }
            add(tabs, BorderLayout.CENTER)
            add(statusPanel, BorderLayout.SOUTH)
            installDismissKeyBinding(this)
        }
    }

    fun requestAnswerFocus() {
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) {
                return@invokeLater
            }

            val focusedComponent = getPreferredFocusedComponent()
            frame.toFront()
            frame.requestFocus()
            focusedComponent.requestFocusInWindow()
        }
    }

    private fun cascadedInitialLocation(windowSize: Dimension): Point {
        val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val column = cascadeIndex % CASCADE_COLUMNS
        val row = cascadeIndex % CASCADE_ROWS
        val offsetX = JBUI.scale(48) * column
        val offsetY = JBUI.scale(36) * row
        val centeredX = bounds.x + (bounds.width - windowSize.width) / 2
        val centeredY = bounds.y + (bounds.height - windowSize.height) / 2
        val x = (centeredX - JBUI.scale(120) + offsetX).coerceIn(
            bounds.x,
            (bounds.x + bounds.width - windowSize.width).coerceAtLeast(bounds.x),
        )
        val y = (centeredY - JBUI.scale(90) + offsetY).coerceIn(
            bounds.y,
            (bounds.y + bounds.height - windowSize.height).coerceAtLeast(bounds.y),
        )

        return Point(x, y)
    }

    fun appendReasoning(text: String) {
        if (text.isEmpty()) {
            return
        }

        updateOnEdt {
            reasoningPane.append(text)
        }
    }

    fun appendToolActivity(text: String) {
        if (text.isBlank()) {
            return
        }

        updateOnEdt {
            val separator = if (toolActivityPane.component.isVisible) "\n" else ""
            toolActivityPane.component.isVisible = true
            toolActivityPane.append("$separator${text.trim()}")
        }
    }

    fun appendAnswer(text: String) {
        appendTo(answerPane, text)
    }

    fun setPromptTranscript(text: String) {
        if (text.isBlank()) {
            return
        }

        updateOnEdt {
            promptPane.setText(text)
        }
    }

    fun finish() {
        updateOnEdt {
            if (answerPane.isBlank()) {
                answerPane.setText("(empty response)")
            }
            if (promptPane.isBlank()) {
                promptPane.setText("(prompt transcript not captured)")
            }
            reasoningPane.flush()
            toolActivityPane.flush()
            promptPane.flush()
            answerPane.flush()
            statusLabel.text = "Done"
        }
    }

    fun showError(message: String) {
        updateOnEdt {
            statusLabel.text = message
        }
    }

    private fun appendTo(pane: StreamingMarkdownPane, text: String) {
        if (text.isEmpty()) {
            return
        }

        updateOnEdt {
            pane.append(text)
        }
    }

    private fun createReasoningPanel(): JComponent =
        JPanel(BorderLayout(JBUI.scale(6), JBUI.scale(6))).apply {
            add(reasoningPane.component, BorderLayout.CENTER)
            add(toolActivityPane.component, BorderLayout.SOUTH)
        }

    private fun markdownPaneSize(): Dimension {
        val metrics = JBLabel().getFontMetrics(UIUtil.getLabelFont())
        val characterWidth = metrics.charWidth('m').coerceAtLeast(JBUI.scale(7))
        return Dimension(
            characterWidth * MINIMUM_MARKDOWN_COLUMNS + JBUI.scale(28),
            JBUI.scale(640),
        )
    }

    private fun preferredAnswerWindowSize(): Dimension {
        val paneSize = markdownPaneSize()
        return Dimension(
            paneSize.width + JBUI.scale(40),
            JBUI.scale(680),
        )
    }

    private fun minimumAnswerWindowSize(): Dimension =
        Dimension(JBUI.scale(520), JBUI.scale(360))

    private fun installDismissKeyBinding(component: JComponent) {
        component.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "closeAnswer")
        component.actionMap.put(
            "closeAnswer",
            object : AbstractAction() {
                override fun actionPerformed(event: java.awt.event.ActionEvent?) {
                    frame.dispose()
                }
            },
        )
    }

    private fun createSourceHeader(sourceContext: SelectionAnswerSourceContext): JComponent {
        val promptLabel = JBLabel("Prompt: ${sourceContext.promptSnippet}").apply {
            foreground = UIUtil.getLabelForeground()
        }
        val locationText = sourceContext.locationText()
        val sourceComponent: JComponent = sourceContext.openSource
            ?.let { openSource ->
                ActionLink("Source: $locationText", ActionListener { openSource() }).apply {
                    isFocusable = true
                    toolTipText = "Open source"
                    accessibleContext.accessibleName = "Open source"
                    accessibleContext.accessibleDescription = "Open $locationText"
                }
            }
            ?: JBLabel("Source: $locationText").apply {
                foreground = UIUtil.getContextHelpForeground()
            }

        return JPanel(BorderLayout(0, JBUI.scale(2))).apply {
            border = JBUI.Borders.empty(
                TEXT_SECTION_PADDING,
                TEXT_SECTION_PADDING,
                4,
                TEXT_SECTION_PADDING,
            )
            add(promptLabel, BorderLayout.NORTH)
            add(sourceComponent, BorderLayout.SOUTH)
        }
    }

    private fun updateOnEdt(action: () -> Unit) {
        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread) {
            action()
        } else {
            application.invokeLater {
                if (!project.isDisposed) {
                    action()
                }
            }
        }
    }

    private companion object {
        const val WRAP_COLUMN = 96
        const val MINIMUM_MARKDOWN_COLUMNS = WRAP_COLUMN
        const val TEXT_SECTION_PADDING = 8
        const val CASCADE_COLUMNS = 6
        const val CASCADE_ROWS = 8
        val answerWindowCascadeIndex = AtomicInteger(0)
    }
}

data class SelectionAnswerSourceContext(
    val promptSnippet: String,
    val filePath: String?,
    val lineNumber: Int?,
    val openSource: (() -> Unit)? = null,
) {
    fun locationText(): String {
        val file = filePath?.takeIf { it.isNotBlank() } ?: "(unknown file)"
        return lineNumber?.let { "$file:$it" } ?: file
    }

    fun titleLocation(): String =
        locationText().let { location ->
            if (location.length <= MAX_TITLE_LOCATION_LENGTH) {
                location
            } else {
                "..." + location.takeLast(MAX_TITLE_LOCATION_LENGTH - 3)
            }
        }

    private companion object {
        const val MAX_TITLE_LOCATION_LENGTH = 80
    }
}

private class StreamingPlainTextPane(
    title: String,
    wrapColumn: Int,
) {
    private val rawText = StringBuilder()
    private var renderTimer: Timer? = null

    private val viewer = JBTextArea().apply {
        isEditable = false
        isFocusable = true
        lineWrap = true
        wrapStyleWord = true
        columns = wrapColumn
        rows = 24
        font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
        foreground = UIUtil.getLabelForeground()
        background = UIUtil.getTextFieldBackground()
        border = JBUI.Borders.empty(8)
        accessibleContext.accessibleName = "$title text"
        accessibleContext.accessibleDescription = "Read-only $title text"
    }
    private val scrollPane = JBScrollPane(viewer)
    private val autoFollow = ScrollAutoFollowTracker(scrollPane)

    val component: JComponent = JPanel(BorderLayout(JBUI.scale(6), JBUI.scale(6))).apply {
        add(
            JBLabel(title).apply {
                labelFor = viewer
            },
            BorderLayout.NORTH,
        )
        add(scrollPane, BorderLayout.CENTER)
    }

    fun append(text: String) {
        rawText.append(text)
        scheduleRender()
    }

    fun setText(text: String) {
        rawText.clear()
        rawText.append(text)
        renderNow()
    }

    fun isBlank(): Boolean = rawText.isBlank()

    fun flush() {
        renderNow()
    }

    private fun scheduleRender() {
        if (renderTimer?.isRunning == true) {
            return
        }

        renderTimer = Timer(RENDER_DELAY_MS) {
            renderNow()
        }.apply {
            isRepeats = false
            start()
        }
    }

    private fun renderNow() {
        renderTimer?.stop()
        renderTimer = null
        val renderedText = rawText.toString()
        if (viewer.text == renderedText) {
            return
        }

        autoFollow.update {
            viewer.text = renderedText
        }
    }

    private companion object {
        const val RENDER_DELAY_MS = 75
    }
}

private class StreamingMarkdownPane(title: String) {
    private val rawText = StringBuilder()
    private var renderTimer: Timer? = null

    private val viewer = MarkdownHtmlPane().apply {
        isEditable = false
        isFocusable = true
        contentType = "text/html"
        editorKit = MarkdownHtmlEditorKit()
        putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
        font = UIUtil.getLabelFont()
        foreground = UIUtil.getLabelForeground()
        background = UIUtil.getTextFieldBackground()
        isOpaque = true
        border = JBUI.Borders.empty(8)
        text = MarkdownPreviewRenderer.toHtml("")
        accessibleContext.accessibleName = "$title text"
        accessibleContext.accessibleDescription = "Read-only $title text"
    }
    private val scrollPane = JBScrollPane(viewer).apply {
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    }

    val focusComponent: JComponent = viewer

    val component: JComponent = JPanel(BorderLayout(JBUI.scale(6), JBUI.scale(6))).apply {
        add(
            JBLabel(title).apply {
                labelFor = viewer
            },
            BorderLayout.NORTH,
        )
        add(scrollPane, BorderLayout.CENTER)
    }

    fun append(text: String) {
        rawText.append(text)
        scheduleRender()
    }

    fun setText(text: String) {
        rawText.clear()
        rawText.append(text)
        renderNow()
    }

    fun isBlank(): Boolean = rawText.isBlank()

    fun flush() {
        renderNow()
    }

    private fun scheduleRender() {
        if (renderTimer?.isRunning == true) {
            return
        }

        renderTimer = Timer(RENDER_DELAY_MS) {
            renderNow()
        }.apply {
            isRepeats = false
            start()
        }
    }

    private fun renderNow() {
        renderTimer?.stop()
        renderTimer = null
        val renderedHtml = MarkdownPreviewRenderer.toHtml(rawText.toString())
        if (viewer.text == renderedHtml) {
            return
        }

        ScrollPositionPreserver.updatePreservingPosition(scrollPane) {
            viewer.text = renderedHtml
        }
    }

    private companion object {
        const val RENDER_DELAY_MS = 75
    }
}

internal class MarkdownHtmlPane : JEditorPane() {
    init {
        (caret as? DefaultCaret)?.updatePolicy = DefaultCaret.NEVER_UPDATE
    }

    override fun getScrollableTracksViewportWidth(): Boolean = true
}

internal class MarkdownHtmlEditorKit : HTMLEditorKit() {
    init {
        styleSheet.addRule(
            """
            body {
              font-family: '${UIUtil.getLabelFont().family}';
              font-size: ${UIUtil.getLabelFont().size}pt;
              margin: 0;
              color: #${hex(UIUtil.getLabelForeground())};
              background: #${hex(UIUtil.getTextFieldBackground())};
            }
            p { margin-top: 0; margin-bottom: 10px; }
            p, li, blockquote { word-wrap: break-word; }
            h1, h2, h3, h4, h5, h6 { margin-top: 4px; margin-bottom: 10px; font-weight: bold; }
            pre {
              font-family: '${Font.MONOSPACED}';
              font-size: ${UIUtil.getLabelFont().size}pt;
              margin-top: 4px;
              margin-bottom: 10px;
              padding: 8px;
              background: #${hex(UIUtil.getPanelBackground())};
              white-space: pre-wrap;
              word-wrap: break-word;
            }
            code {
              font-family: '${Font.MONOSPACED}';
              background: #${hex(UIUtil.getPanelBackground())};
              word-wrap: break-word;
            }
            ul, ol { margin-top: 0; margin-bottom: 10px; }
            blockquote {
              margin-left: 10px;
              padding-left: 8px;
              color: #${hex(UIUtil.getContextHelpForeground())};
            }
            """.trimIndent(),
        )
    }
}

object MarkdownPreviewRenderer {
    private val flavour = GFMFlavourDescriptor()
    private val parser = MarkdownParser(flavour)

    fun toHtml(markdown: String): String =
        """
        <html>
        <body>
        ${renderBody(markdown).ifBlank { "<p></p>" }}
        </body>
        </html>
        """.trimIndent()

    private fun renderBody(markdown: String): String {
        if (markdown.isBlank()) {
            return ""
        }

        val tree = parser.buildMarkdownTreeFromString(markdown)
        return HtmlGenerator(markdown, tree, flavour).generateHtml()
    }
}

internal object ScrollPositionPreserver {

    fun update(
        scrollPane: JScrollPane,
        resetToTop: Boolean = false,
        followBottom: Boolean = false,
        update: () -> Unit,
    ) {
        val position = if (followBottom) ScrollPosition.bottom() else ScrollPosition.capture(scrollPane)
        update()
        restore(scrollPane, position, resetToTop)
    }

    fun scrollToTop(scrollPane: JScrollPane) {
        restore(scrollPane, ScrollPosition.top(), resetToTop = true)
    }

    fun updatePreservingPosition(
        scrollPane: JScrollPane,
        update: () -> Unit,
    ) {
        val position = ScrollPosition.capture(scrollPane, preserveBottom = false)
        update()
        restore(scrollPane, position, resetToTop = false)
    }

    private fun restore(scrollPane: JScrollPane, position: ScrollPosition, resetToTop: Boolean) {
        fun applyPosition() {
            val verticalBar = scrollPane.verticalScrollBar
            val maximumValue = (verticalBar.maximum - verticalBar.visibleAmount)
                .coerceAtLeast(verticalBar.minimum)
            verticalBar.value = when {
                resetToTop -> verticalBar.minimum
                position.wasAtBottom -> maximumValue
                else -> position.value.coerceIn(verticalBar.minimum, maximumValue)
            }
        }

        applyPosition()
        SwingUtilities.invokeLater {
            applyPosition()
        }
    }

    private data class ScrollPosition(
        val value: Int,
        val wasAtBottom: Boolean,
    ) {
        companion object {
            fun capture(scrollPane: JScrollPane, preserveBottom: Boolean = true): ScrollPosition {
                val verticalBar = scrollPane.verticalScrollBar
                return ScrollPosition(
                    value = verticalBar.value,
                    wasAtBottom = preserveBottom && isAtBottom(scrollPane),
                )
            }

            fun top(): ScrollPosition =
                ScrollPosition(value = 0, wasAtBottom = false)

            fun bottom(): ScrollPosition =
                ScrollPosition(value = 0, wasAtBottom = true)
        }
    }

    fun isAtBottom(scrollPane: JScrollPane): Boolean {
        val verticalBar = scrollPane.verticalScrollBar
        return verticalBar.value + verticalBar.visibleAmount >= verticalBar.maximum - BOTTOM_THRESHOLD_PX
    }

    private const val BOTTOM_THRESHOLD_PX = 24
}

internal class ScrollAutoFollowTracker(private val scrollPane: JScrollPane) {
    private var autoFollow = true

    init {
        scrollPane.addMouseWheelListener {
            updateAfterUserScroll()
        }
        scrollPane.verticalScrollBar.addMouseListener(
            object : MouseAdapter() {
                override fun mouseReleased(event: MouseEvent) {
                    updateAfterUserScroll()
                }

                override fun mouseClicked(event: MouseEvent) {
                    updateAfterUserScroll()
                }
            },
        )
    }

    fun update(update: () -> Unit) {
        autoFollow = ScrollPositionPreserver.isAtBottom(scrollPane)
        ScrollPositionPreserver.update(scrollPane, followBottom = autoFollow) {
            update()
        }
    }

    private fun updateAfterUserScroll() {
        SwingUtilities.invokeLater {
            autoFollow = ScrollPositionPreserver.isAtBottom(scrollPane)
        }
    }
}

private fun hex(color: Color): String =
    "%02x%02x%02x".format(color.red, color.green, color.blue)
