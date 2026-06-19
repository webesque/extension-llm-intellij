package com.github.webesque.extensionllmintellij.ui

import com.github.webesque.extensionllmintellij.llm.LlmUserClarificationRequest
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.JBColor
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.awt.FontMetrics
import java.awt.Point
import java.awt.event.ActionListener
import java.awt.event.KeyEvent
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingConstants
import javax.swing.Timer
import javax.swing.WindowConstants

class AlternativelyPromptThinkingStatusLine private constructor(
    private val project: Project,
    private val editor: Editor,
    private val prefix: String,
    cancelAction: (() -> Unit)? = null,
) {
    private val tickerReasoning = StringBuilder()
    private val reasoningHistory = StringBuilder()
    private val toolActivityHistory = StringBuilder()
    private val cancelRequested = AtomicBoolean(false)
    private var cancelAction: (() -> Unit)? = cancelAction
    private var activityText: String = WAITING_FOR_PROVIDER_TEXT
    private var popup: JBPopup? = null
    private var autoHideTimer: Timer? = null
    private var slot: Int? = null
    private var reasoningWindow: ThinkingReasoningWindow? = null
    private var requiresUserAnswer = false
    private var pendingUserClarificationRequest: LlmUserClarificationRequest? = null
    private var primaryAction: ThinkingStatusLineAction? = null
    private var statusAction: () -> Unit = { showReasoningWindow() }

    private val statusLink = ActionLink(prefix, ActionListener { activateStatusLink() }).apply {
        horizontalAlignment = SwingConstants.LEFT
        isFocusable = true
        accessibleContext.accessibleName = "Open reasoning details"
        accessibleContext.accessibleDescription = prefix
    }

    private val panel = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(5, 8)
        background = JBColor.namedColor("Editor.Notification.background", UIUtil.getPanelBackground())
        add(statusLink, BorderLayout.CENTER)
    }

    fun start() {
        updateOnEdt {
            ensureVisible()
            render()
        }
    }

    fun append(reasoningChunk: String?) {
        if (reasoningChunk.isNullOrEmpty()) {
            return
        }

        updateOnEdt {
            val normalizedChunk = ThinkingTickerText.normalizeChunk(reasoningChunk)
            tickerReasoning.append(normalizedChunk)
            reasoningHistory.append(reasoningChunk)
            if (tickerReasoning.length > MAX_REASONING_BUFFER_CHARS) {
                tickerReasoning.delete(0, tickerReasoning.length - MAX_REASONING_BUFFER_CHARS)
            }
            reasoningWindow?.append(reasoningChunk)
            ensureVisible()
            render()
        }
    }

    fun setActivity(activity: String) {
        updateOnEdt {
            activityText = ThinkingTickerText.normalizeChunk(activity).trim()
            ensureVisible()
            render()
        }
    }

    fun setPrimaryAction(
        text: String,
        accessibleName: String,
        accessibleDescription: String,
        action: () -> Unit,
    ) {
        updateOnEdt {
            primaryAction = ThinkingStatusLineAction(
                text = text,
                accessibleName = accessibleName,
                accessibleDescription = accessibleDescription,
                action = action,
            )
            ensureVisible()
            render()
        }
    }

    fun appendToolActivity(activityText: String?) {
        if (activityText.isNullOrBlank()) {
            return
        }

        updateOnEdt {
            val normalizedActivity = activityText.trim()
            if (toolActivityHistory.isNotEmpty()) {
                toolActivityHistory.append('\n')
            }
            toolActivityHistory.append(normalizedActivity)
            this.activityText = normalizedActivity
            reasoningWindow?.appendToolActivity(normalizedActivity)
            ensureVisible()
            render()
        }
    }

    fun requestUserAnswer(request: LlmUserClarificationRequest?) {
        if (request == null) {
            return
        }

        updateOnEdt {
            if (request.answer.isDone) {
                return@updateOnEdt
            }

            requiresUserAnswer = true
            pendingUserClarificationRequest = request
            ensureVisible()
            render()
            reasoningWindow
                ?.takeIf { it.isOpen }
                ?.let(::showPendingUserAnswer)
        }
    }

    fun finish() {
        updateOnEdt {
            cancelAction = null
            pendingUserClarificationRequest = null
            requiresUserAnswer = false
            reasoningWindow?.finish()
            scheduleAutoHide()
        }
    }

    fun dispose() {
        updateOnEdt {
            cancelAction = null
            pendingUserClarificationRequest = null
            requiresUserAnswer = false
            reasoningWindow?.finish()
            hideNow()
        }
    }

    fun setCancelAction(action: (() -> Unit)?) {
        updateOnEdt {
            cancelAction = action
            reasoningWindow?.setAbortAction(abortActionOrNull())
        }
    }

    internal fun debugSnapshot(): AlternativelyPromptThinkingStatusLineSnapshot =
        AlternativelyPromptThinkingStatusLineSnapshot(
            visibleText = statusLink.text.orEmpty(),
            reasoningText = reasoningHistory.toString(),
            toolActivityText = toolActivityHistory.toString(),
            requiresUserAnswer = requiresUserAnswer,
            userAnswerText = reasoningWindow?.userAnswerText,
        )

    private fun ensureVisible() {
        autoHideTimer?.stop()
        autoHideTimer = null

        if (popup != null || project.isDisposed) {
            return
        }

        val component = editor.contentComponent
        if (!component.isShowing) {
            return
        }

        val visibleRect = component.visibleRect
        val margin = JBUI.scale(8)
        val height = JBUI.scale(30)
        val gap = JBUI.scale(4)
        val width = (visibleRect.width - margin * 2).coerceAtLeast(JBUI.scale(320))
        panel.preferredSize = Dimension(width, height)
        panel.minimumSize = Dimension(width, height)
        val activeSlot = slot ?: ThinkingStatusLineSlots.acquire(editor).also { slot = it }

        popup = JBPopupFactory
            .getInstance()
            .createComponentPopupBuilder(panel, statusLink)
            .setRequestFocus(false)
            .setCancelOnClickOutside(false)
            .setCancelOnWindowDeactivation(false)
            .setCancelOnOtherWindowOpen(false)
            .setBelongsToGlobalPopupStack(false)
            .addListener(
                object : JBPopupListener {
                    override fun onClosed(event: LightweightWindowEvent) {
                        autoHideTimer?.stop()
                        autoHideTimer = null
                        popup = null
                        releaseSlot()
                    }
                },
            )
            .createPopup()

        val x = visibleRect.x + margin
        val y = (visibleRect.y + visibleRect.height - height - margin - activeSlot * (height + gap))
            .coerceAtLeast(visibleRect.y + margin)
        popup?.show(RelativePoint(component, Point(x, y)))
    }

    private fun render() {
        if (requiresUserAnswer) {
            setStatusText(
                text = "${prefix.trimEnd()} Clarification needed - click to answer",
                accessibleName = "Open clarification answer form",
                accessibleDescription = pendingUserClarificationRequest
                    ?.question
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "Clarification needed. Click to answer: $it" },
                action = ::showReasoningWindow,
            )
            return
        }

        primaryAction?.let { action ->
            setStatusText(
                text = action.text,
                accessibleName = action.accessibleName,
                accessibleDescription = action.accessibleDescription,
                action = action.action,
            )
            return
        }

        val metrics = statusLink.getFontMetrics(statusLink.font)
        val maxWidth = availableLabelWidth()
        val content = tickerReasoning
            .toString()
            .ifBlank { activityText }
        setStatusText(ThinkingTickerText.visibleText(prefix, content, metrics, maxWidth))
    }

    private fun setStatusText(
        text: String,
        accessibleName: String = "Open reasoning details",
        accessibleDescription: String? = null,
        action: () -> Unit = ::showReasoningWindow,
    ) {
        statusLink.text = text
        statusLink.accessibleContext.accessibleName = accessibleName
        statusLink.accessibleContext.accessibleDescription = accessibleDescription ?: text
        statusAction = action
    }

    private fun activateStatusLink() {
        statusAction()
    }

    private fun availableLabelWidth(): Int {
        val statusLinkWidth = statusLink.width.takeIf { it > 0 }
        if (statusLinkWidth != null) {
            val insets = statusLink.insets
            return (statusLinkWidth - insets.left - insets.right).coerceAtLeast(JBUI.scale(MINIMUM_TICKER_TEXT_WIDTH))
        }

        val panelInsets = panel.insets
        val linkInsets = statusLink.insets
        return (panel.preferredSize.width - panelInsets.left - panelInsets.right - linkInsets.left - linkInsets.right)
            .coerceAtLeast(JBUI.scale(MINIMUM_TICKER_TEXT_WIDTH))
    }

    private fun scheduleAutoHide() {
        if (popup == null) {
            return
        }

        autoHideTimer?.stop()
        autoHideTimer = Timer(AUTO_HIDE_DELAY_MILLIS) {
            hideNow()
        }.apply {
            isRepeats = false
            start()
        }
    }

    private fun hideNow() {
        autoHideTimer?.stop()
        autoHideTimer = null
        popup?.cancel()
        popup = null
        releaseSlot()
    }

    private fun releaseSlot() {
        slot?.let {
            ThinkingStatusLineSlots.release(editor, it)
            slot = null
        }
    }

    private fun showReasoningWindow() {
        updateOnEdt {
            if (project.isDisposed) {
                return@updateOnEdt
            }

            val activeWindow = ensureReasoningWindow()
            activeWindow.show()
            showPendingUserAnswer(activeWindow)
        }
    }

    private fun showPendingUserAnswer(activeWindow: ThinkingReasoningWindow) {
        val pendingRequest = pendingUserClarificationRequest
            ?.takeUnless { it.answer.isDone }
            ?: return

        activeWindow.requestUserAnswer(pendingRequest) {
            finishUserAnswerRequest(pendingRequest)
        }
    }

    private fun finishUserAnswerRequest(request: LlmUserClarificationRequest) {
        if (pendingUserClarificationRequest == request) {
            pendingUserClarificationRequest = null
        }
        requiresUserAnswer = false
        render()
    }

    private fun ensureReasoningWindow(): ThinkingReasoningWindow =
        reasoningWindow
            ?.takeIf { it.isOpen }
            ?: ThinkingReasoningWindow(
                title = reasoningTitle(),
                initialText = reasoningHistory.toString(),
                initialToolActivity = toolActivityHistory.toString(),
                onAbort = abortActionOrNull(),
            ).also {
                reasoningWindow = it
            }

    private fun reasoningTitle(): String =
        prefix.trim().removeSuffix(":")

    private fun abortActionOrNull(): (() -> Unit)? =
        if (cancelAction == null || cancelRequested.get()) {
            null
        } else {
            ::requestCancel
        }

    private fun requestCancel() {
        val action = cancelAction ?: return
        if (cancelRequested.compareAndSet(false, true)) {
            reasoningWindow?.markAbortRequested()
            action()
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

    companion object {
        fun startQuestion(
            project: Project,
            editor: Editor,
            cancelAction: (() -> Unit)? = null,
        ): AlternativelyPromptThinkingStatusLine =
            AlternativelyPromptThinkingStatusLine(project, editor, "Thinking through question: ", cancelAction).also {
                it.setActivity("Preparing question...")
                it.start()
            }

        fun startCodeGeneration(
            project: Project,
            editor: Editor,
            cancelAction: (() -> Unit)? = null,
        ): AlternativelyPromptThinkingStatusLine =
            AlternativelyPromptThinkingStatusLine(project, editor, "Thinking for generation: ", cancelAction).also {
                it.setActivity("Preparing generation...")
                it.start()
            }

        private const val AUTO_HIDE_DELAY_MILLIS = 3_500
        private const val MAX_REASONING_BUFFER_CHARS = 8_000
        private const val MINIMUM_TICKER_TEXT_WIDTH = 320
        private const val WAITING_FOR_PROVIDER_TEXT = "Waiting for provider response..."
    }
}

internal data class AlternativelyPromptThinkingStatusLineSnapshot(
    val visibleText: String,
    val reasoningText: String,
    val toolActivityText: String,
    val requiresUserAnswer: Boolean = false,
    val userAnswerText: String? = null,
)

private data class ThinkingStatusLineAction(
    val text: String,
    val accessibleName: String,
    val accessibleDescription: String,
    val action: () -> Unit,
)

private class ThinkingReasoningWindow(
    title: String,
    initialText: String,
    initialToolActivity: String,
    onAbort: (() -> Unit)?,
) {
    private var abortAction: (() -> Unit)? = onAbort
    private var abortRequested = false
    private var finished = false

    private val textArea = JBTextArea().apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
        foreground = UIUtil.getLabelForeground()
        background = UIUtil.getTextFieldBackground()
        border = JBUI.Borders.empty(8)
        text = initialText.ifBlank { WAITING_TEXT }
        caretPosition = document.length
    }
    private val reasoningScrollPane = JBScrollPane(textArea)
    private val reasoningAutoFollow = ScrollAutoFollowTracker(reasoningScrollPane)

    private var hasReasoning = initialText.isNotBlank()
    private var hasToolActivity = initialToolActivity.isNotBlank()

    private val toolActivityArea = JBTextArea().apply {
        isEditable = false
        isFocusable = true
        lineWrap = true
        wrapStyleWord = true
        font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
        foreground = UIUtil.getLabelForeground()
        background = UIUtil.getTextFieldBackground()
        border = JBUI.Borders.empty(8)
        text = initialToolActivity
        caretPosition = document.length
    }
    private val toolActivityScrollPane = JBScrollPane(toolActivityArea).apply {
        preferredSize = Dimension(JBUI.scale(680), JBUI.scale(140))
        minimumSize = Dimension(JBUI.scale(360), JBUI.scale(80))
    }
    private val toolActivityAutoFollow = ScrollAutoFollowTracker(toolActivityScrollPane)

    private val toolActivityPanel = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.emptyTop(8)
        add(
            JBLabel("Tool Calls").apply {
                font = font.deriveFont(Font.BOLD)
            },
            BorderLayout.NORTH,
        )
        add(toolActivityScrollPane, BorderLayout.CENTER)
        isVisible = hasToolActivity
    }

    private var activeClarificationRequest: LlmUserClarificationRequest? = null
    private var onUserAnswerSubmitted: (() -> Unit)? = null
    private var hasUserAnswerRequest = false

    private val userAnswerArea = JBTextArea().apply {
        isEditable = true
        lineWrap = true
        wrapStyleWord = true
        font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
        foreground = UIUtil.getLabelForeground()
        background = UIUtil.getTextFieldBackground()
        border = JBUI.Borders.empty(8)
        accessibleContext.accessibleName = "Answer"
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "insert-break")
        inputMap.put(MultilineSubmitShortcut.submitKeyStroke, "submitUserAnswer")
        actionMap.put(
            "submitUserAnswer",
            object : AbstractAction() {
                override fun actionPerformed(event: java.awt.event.ActionEvent?) {
                    submitUserAnswer()
                }
            },
        )
    }
    private val userAnswerScrollPane = JBScrollPane(userAnswerArea).apply {
        preferredSize = Dimension(JBUI.scale(680), JBUI.scale(120))
        minimumSize = Dimension(JBUI.scale(360), JBUI.scale(80))
    }

    private val submitUserAnswerButton = JButton("Submit answer").apply {
        addActionListener {
            submitUserAnswer()
        }
    }

    private val userAnswerLabel = JBLabel("Answer").apply {
        font = font.deriveFont(Font.BOLD)
        labelFor = userAnswerArea
    }
    private val userAnswerHint = JBLabel(USER_ANSWER_HINT).apply {
        foreground = UIUtil.getLabelForeground()
        font = font.deriveFont(Font.BOLD)
        border = JBUI.Borders.emptyTop(2)
    }

    private val userAnswerPanel = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.emptyTop(8)
        add(userAnswerLabel, BorderLayout.NORTH)
        add(userAnswerScrollPane, BorderLayout.CENTER)
        add(
            JPanel(BorderLayout()).apply {
                border = JBUI.Borders.emptyTop(6)
                add(userAnswerHint, BorderLayout.CENTER)
                add(submitUserAnswerButton, BorderLayout.EAST)
            },
            BorderLayout.SOUTH,
        )
        isVisible = false
    }

    private val toolAndAnswerPanel = JPanel(BorderLayout()).apply {
        add(toolActivityPanel, BorderLayout.NORTH)
        add(userAnswerPanel, BorderLayout.SOUTH)
        isVisible = hasToolActivity || hasUserAnswerRequest
    }

    private val abortButton = JButton("Abort request").apply {
        addActionListener {
            abortAction?.invoke()
        }
    }

    private val actionsPanel = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.emptyTop(8)
        add(abortButton, BorderLayout.EAST)
    }

    private val frame = JFrame("$title Reasoning").apply {
        defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        contentPane = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8)
            add(
                JPanel(BorderLayout()).apply {
                    add(reasoningScrollPane, BorderLayout.CENTER)
                    add(toolAndAnswerPanel, BorderLayout.SOUTH)
                },
                BorderLayout.CENTER,
            )
            add(actionsPanel, BorderLayout.SOUTH)
            installDismissKeyBinding(this)
        }
        size = Dimension(JBUI.scale(720), JBUI.scale(520))
        minimumSize = Dimension(JBUI.scale(420), JBUI.scale(280))
        location = ThinkingReasoningWindowPlacement.nextLocation(size)
    }

    init {
        updateAbortButton()
    }

    val isOpen: Boolean
        get() = frame.isDisplayable

    val userAnswerText: String?
        get() = userAnswerArea.text.takeIf { hasUserAnswerRequest }

    fun show() {
        frame.isVisible = true
        frame.toFront()
        frame.requestFocus()
        textArea.requestFocusInWindow()
    }

    fun append(reasoningChunk: String) {
        if (!frame.isDisplayable) {
            return
        }

        reasoningAutoFollow.update {
            if (!hasReasoning) {
                textArea.text = ""
                hasReasoning = true
            }
            textArea.append(reasoningChunk)
        }
    }

    fun appendToolActivity(activityText: String) {
        if (!frame.isDisplayable) {
            return
        }

        toolActivityAutoFollow.update {
            if (!hasToolActivity) {
                toolActivityArea.text = ""
                hasToolActivity = true
                toolActivityPanel.isVisible = true
            } else if (toolActivityArea.document.length > 0) {
                toolActivityArea.append("\n")
            }
            toolActivityArea.append(activityText)
        }
        toolActivityPanel.revalidate()
        toolActivityPanel.repaint()
        updateToolAndAnswerPanelVisibility()
    }

    fun requestUserAnswer(
        request: LlmUserClarificationRequest,
        onSubmitted: () -> Unit,
    ) {
        if (!frame.isDisplayable || request.answer.isDone) {
            return
        }
        if (activeClarificationRequest == request && hasUserAnswerRequest) {
            userAnswerArea.requestFocusInWindow()
            return
        }

        activeClarificationRequest = request
        onUserAnswerSubmitted = onSubmitted
        hasUserAnswerRequest = true
        val question = request.question.trim()
        userAnswerArea.emptyText.text = question
        userAnswerArea.accessibleContext.accessibleDescription = "$question $USER_ANSWER_HINT"
        userAnswerArea.text = ""
        userAnswerArea.caretPosition = 0
        userAnswerArea.isEditable = true
        userAnswerArea.isEnabled = true
        submitUserAnswerButton.text = "Submit answer"
        submitUserAnswerButton.isEnabled = true
        userAnswerPanel.isVisible = true
        updateToolAndAnswerPanelVisibility()
        userAnswerPanel.revalidate()
        userAnswerPanel.repaint()
        userAnswerArea.requestFocusInWindow()
    }

    fun finish() {
        if (frame.isDisplayable) {
            frame.title = "${frame.title} - Done"
        }
        finished = true
        updateAbortButton()
    }

    fun setAbortAction(onAbort: (() -> Unit)?) {
        abortAction = onAbort
        updateAbortButton()
    }

    fun markAbortRequested() {
        abortRequested = true
        updateAbortButton()
    }

    private fun installDismissKeyBinding(component: JComponent) {
        component.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), "closeReasoning")
        component.actionMap.put(
            "closeReasoning",
            object : AbstractAction() {
                override fun actionPerformed(event: java.awt.event.ActionEvent?) {
                    frame.dispose()
                }
            },
        )
    }

    private fun updateAbortButton() {
        val canAbort = abortAction != null && !finished && !abortRequested
        abortButton.isVisible = abortAction != null && !finished
        abortButton.isEnabled = canAbort
        abortButton.text = if (abortRequested) "Aborting..." else "Abort request"
        actionsPanel.isVisible = abortButton.isVisible
        actionsPanel.revalidate()
        actionsPanel.repaint()
    }

    private fun submitUserAnswer() {
        val request = activeClarificationRequest ?: return
        val answerText = userAnswerFor(request.question)
        request.answer.complete(answerText)
        activeClarificationRequest = null
        submitUserAnswerButton.text = "Answer submitted"
        submitUserAnswerButton.isEnabled = false
        userAnswerArea.isEditable = false
        onUserAnswerSubmitted?.invoke()
        onUserAnswerSubmitted = null
    }

    private fun userAnswerFor(question: String): String {
        val rawText = userAnswerArea.text.orEmpty()
        val trimmedQuestion = question.trim()
        val withoutQuestionPrefix = if (trimmedQuestion.isNotBlank() && rawText.startsWith(trimmedQuestion)) {
            rawText.removePrefix(trimmedQuestion).trim()
        } else {
            rawText.trim()
        }

        return withoutQuestionPrefix
    }

    private fun updateToolAndAnswerPanelVisibility() {
        toolAndAnswerPanel.isVisible = hasToolActivity || hasUserAnswerRequest
        toolAndAnswerPanel.revalidate()
        toolAndAnswerPanel.repaint()
    }

    private companion object {
        const val WAITING_TEXT = "Waiting for reasoning..."
        val USER_ANSWER_HINT: String = MultilineSubmitShortcut.hint()
    }
}

private object ThinkingReasoningWindowPlacement {
    private val nextIndex = AtomicInteger(0)

    fun nextLocation(windowSize: Dimension): Point {
        val visibleRect = java.awt.GraphicsEnvironment
            .getLocalGraphicsEnvironment()
            .maximumWindowBounds
        val index = nextIndex.getAndIncrement()
        val x = (visibleRect.x + JBUI.scale(80) + JBUI.scale(36) * (index % 8)).coerceIn(
            visibleRect.x,
            (visibleRect.x + visibleRect.width - windowSize.width).coerceAtLeast(visibleRect.x),
        )
        val y = (visibleRect.y + JBUI.scale(80) + JBUI.scale(28) * (index % 8)).coerceIn(
            visibleRect.y,
            (visibleRect.y + visibleRect.height - windowSize.height).coerceAtLeast(visibleRect.y),
        )

        return Point(x, y)
    }
}

private object ThinkingStatusLineSlots {
    private val activeSlotsByEditor = IdentityHashMap<Editor, MutableSet<Int>>()

    @Synchronized
    fun acquire(editor: Editor): Int {
        val activeSlots = activeSlotsByEditor.getOrPut(editor) { mutableSetOf() }
        var slot = 0
        while (slot in activeSlots) {
            slot++
        }

        activeSlots.add(slot)
        return slot
    }

    @Synchronized
    fun release(editor: Editor, slot: Int) {
        val activeSlots = activeSlotsByEditor[editor] ?: return
        activeSlots.remove(slot)
        if (activeSlots.isEmpty()) {
            activeSlotsByEditor.remove(editor)
        }
    }
}

object ThinkingTickerText {
    private val whitespace = Regex("\\s+")

    fun normalizeChunk(text: String): String =
        text.replace(whitespace, " ")

    fun visibleText(prefix: String, content: String, metrics: FontMetrics, maxWidth: Int): String {
        val normalizedContent = content.trimStart()
        if (normalizedContent.isBlank()) {
            return prefix
        }

        if (metrics.stringWidth(prefix) >= maxWidth) {
            return prefix.trimEnd()
        }

        val fullText = prefix + normalizedContent
        if (metrics.stringWidth(fullText) <= maxWidth) {
            return fullText
        }

        var low = 0
        var high = normalizedContent.length
        while (low < high) {
            val middle = (low + high) / 2
            val candidate = prefix + normalizedContent.substring(middle).trimStart()
            if (metrics.stringWidth(candidate) <= maxWidth) {
                high = middle
            } else {
                low = middle + 1
            }
        }

        return prefix + normalizedContent.substring(low).trimStart()
    }
}
