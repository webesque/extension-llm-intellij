package com.github.webesque.extensionllmintellij.ui

import com.github.webesque.extensionllmintellij.PluginBrand
import com.github.webesque.extensionllmintellij.generation.PromptSnippetFormatter
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryEntry
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryEvent
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryListener
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryService
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JSplitPane
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.ScrollPaneConstants
import javax.swing.WindowConstants
import javax.swing.text.JTextComponent

class QuestionAnswerHistoryDialog(
    private val project: Project,
    private val historyService: QuestionAnswerHistoryService,
    private val initialSelectedId: Long? = null,
) {

    private val listModel = DefaultListModel<QuestionAnswerHistoryEntry>()
    private val entriesList = JBList(listModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = HistoryEntryRenderer()
        emptyText.text = "No prompts run in this IDE session"
        accessibleContext.accessibleName = "$HISTORY_TITLE list"
        addListSelectionListener { event ->
            if (!event.valueIsAdjusting && !refreshingEntries) {
                showEntry(selectedValue)
            }
        }
    }
    private val promptRequestArea = readOnlyTextArea("Request text")
    private val reasoningArea = readOnlyTextArea("Reasoning text", monospace = true)
    private val lookupsArea = readOnlyTextArea("Tool calls text", monospace = true)
    private val promptArea = readOnlyTextArea("Provider prompt transcript", monospace = true)
    private val promptRequestScrollPane = JBScrollPane(promptRequestArea)
    private val reasoningScrollPane = JBScrollPane(reasoningArea)
    private val lookupsScrollPane = JBScrollPane(lookupsArea).apply {
        preferredSize = Dimension(JBUI.scale(520), JBUI.scale(140))
        minimumSize = Dimension(JBUI.scale(320), JBUI.scale(80))
    }
    private val promptScrollPane = JBScrollPane(promptArea)
    private val answerPane = MarkdownHtmlPane().apply {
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
        accessibleContext.accessibleName = "Answer text"
        installTextViewPopupMenu(this)
    }
    private val answerScrollPane = JBScrollPane(answerPane).apply {
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    }
    private val answerAutoFollow = ScrollAutoFollowTracker(answerScrollPane)
    private val detailsTabs = JBTabbedPane().apply {
        accessibleContext.accessibleName = "$HISTORY_TITLE details"
        addTab("Answer", answerScrollPane)
        addTab("Reasoning", createReasoningPanel())
        addTab("Request", promptRequestScrollPane)
        addTab("Prompt", promptScrollPane)
        selectedIndex = ANSWER_TAB_INDEX
    }
    private val metadataLabel = JBLabel().apply {
        foreground = UIUtil.getContextHelpForeground()
    }
    private var refreshingEntries = false
    private var displayedEntryId: Long? = null
    private val historyListener = QuestionAnswerHistoryListener { event ->
        updateOnEdt {
            applyHistoryEvent(event)
        }
    }
    private var historyListenerRegistration: AutoCloseable? = null
    private val frame = JFrame(HISTORY_TITLE).apply {
        defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        contentPane = createContent()
        size = Dimension(JBUI.scale(940), JBUI.scale(620))
        preferredSize = Dimension(size)
        minimumSize = Dimension(JBUI.scale(640), JBUI.scale(420))
        addWindowListener(
            object : WindowAdapter() {
                override fun windowClosed(event: WindowEvent?) {
                    disposeHistoryListener()
                }
            },
        )
    }

    val isOpen: Boolean
        get() = frame.isDisplayable

    fun show(
        preferredSelectedId: Long? = initialSelectedId,
        focusAnswer: Boolean = false,
        grabFocus: Boolean = true,
    ) {
        updateOnEdt {
            if (project.isDisposed) {
                return@updateOnEdt
            }

            ensureHistoryListener()
            refreshEntries(preferredSelectedId)
            if (focusAnswer) {
                detailsTabs.selectedIndex = ANSWER_TAB_INDEX
            }
            showFrame(grabFocus, focusAnswer)
        }
    }

    private fun showFrame(grabFocus: Boolean, focusAnswer: Boolean) {
        if (grabFocus) {
            frame.focusableWindowState = true
            frame.isVisible = true
            frame.toFront()
            if (focusAnswer) {
                answerPane.requestFocusInWindow()
            }
            return
        }

        if (frame.isVisible) {
            return
        }

        frame.focusableWindowState = false
        frame.isVisible = true
        ApplicationManager.getApplication().invokeLater {
            if (frame.isDisplayable) {
                frame.focusableWindowState = true
            }
        }
    }

    private fun createContent(): JComponent {
        val splitPane = JSplitPane(
            JSplitPane.HORIZONTAL_SPLIT,
            JBScrollPane(entriesList),
            createDetailsPanel(),
        ).apply {
            resizeWeight = 0.28
            dividerLocation = JBUI.scale(290)
            border = JBUI.Borders.empty()
        }

        return JPanel(BorderLayout()).apply {
            add(splitPane, BorderLayout.CENTER)
        }
    }

    private fun createDetailsPanel(): JComponent {
        return JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(8))).apply {
            border = JBUI.Borders.empty(8, 10, 10, 10)
            add(metadataLabel, BorderLayout.NORTH)
            add(detailsTabs, BorderLayout.CENTER)
        }
    }

    private fun createReasoningPanel(): JComponent =
        JPanel(BorderLayout(JBUI.scale(6), JBUI.scale(6))).apply {
            add(reasoningScrollPane, BorderLayout.CENTER)
            add(
                JPanel(BorderLayout()).apply {
                    add(
                        JBLabel("Tool Calls").apply {
                            font = font.deriveFont(Font.BOLD)
                        },
                        BorderLayout.NORTH,
                    )
                    add(lookupsScrollPane, BorderLayout.CENTER)
                },
                BorderLayout.SOUTH,
            )
        }

    private fun refreshEntries(preferredSelectedId: Long?) {
        syncEntries(historyService.snapshot(), preferredSelectedId)
    }

    private fun applyHistoryEvent(event: QuestionAnswerHistoryEvent) {
        when (event) {
            is QuestionAnswerHistoryEvent.EntryChanged -> upsertEntry(event.entry, event.removedEntryIds)
            QuestionAnswerHistoryEvent.Cleared -> syncEntries(emptyList(), null)
        }
    }

    private fun upsertEntry(entry: QuestionAnswerHistoryEntry, removedEntryIds: Set<Long>) {
        val preferredSelectedId = entriesList.selectedValue?.id
        refreshingEntries = true
        try {
            removedEntryIds.forEach(::removeEntryById)

            val existingIndex = indexOfEntry(entry.id)
            if (existingIndex >= 0) {
                listModel.setElementAt(entry, existingIndex)
            } else {
                listModel.insertElementAt(entry, 0)
            }
            selectEntry(preferredSelectedId)
        } finally {
            refreshingEntries = false
        }

        showEntry(entriesList.selectedValue)
    }

    private fun syncEntries(entries: List<QuestionAnswerHistoryEntry>, preferredSelectedId: Long?) {
        refreshingEntries = true
        try {
            entries.forEachIndexed { targetIndex, entry ->
                val existingIndex = indexOfEntry(entry.id)
                when {
                    existingIndex == targetIndex -> listModel.setElementAt(entry, targetIndex)
                    existingIndex >= 0 -> {
                        listModel.removeElementAt(existingIndex)
                        listModel.insertElementAt(entry, targetIndex)
                    }
                    else -> listModel.insertElementAt(entry, targetIndex)
                }
            }

            while (listModel.size() > entries.size) {
                listModel.removeElementAt(listModel.size() - 1)
            }
            selectEntry(preferredSelectedId)
        } finally {
            refreshingEntries = false
        }

        showEntry(entriesList.selectedValue)
    }

    private fun selectEntry(preferredSelectedId: Long?) {
        val selectedIndex = preferredSelectedId
            ?.let(::indexOfEntry)
            ?.takeIf { it >= 0 }
            ?: if (listModel.isEmpty) {
                -1
            } else {
                0
            }

        if (selectedIndex >= 0) {
            entriesList.selectedIndex = selectedIndex
        } else {
            entriesList.clearSelection()
        }
    }

    private fun removeEntryById(entryId: Long) {
        val index = indexOfEntry(entryId)
        if (index >= 0) {
            listModel.removeElementAt(index)
        }
    }

    private fun indexOfEntry(entryId: Long?): Int {
        if (entryId == null) {
            return -1
        }

        for (index in 0 until listModel.size()) {
            if (listModel.getElementAt(index).id == entryId) {
                return index
            }
        }
        return -1
    }

    private fun showEntry(entry: QuestionAnswerHistoryEntry?) {
        if (entry == null) {
            displayedEntryId = null
            metadataLabel.text = "No prompts run in this IDE session."
            updateTextArea(promptRequestArea, promptRequestScrollPane, "", resetToTop = true)
            updateTextArea(reasoningArea, reasoningScrollPane, "", resetToTop = true)
            updateTextArea(lookupsArea, lookupsScrollPane, "", resetToTop = true)
            updateTextArea(promptArea, promptScrollPane, "", resetToTop = true)
            updateAnswerPane(MarkdownPreviewRenderer.toHtml(""), resetToTop = true)
            return
        }

        val resetToTop = displayedEntryId != entry.id
        displayedEntryId = entry.id
        metadataLabel.text = metadataText(entry)
        updateTextArea(
            promptRequestArea,
            promptRequestScrollPane,
            entry.question,
            resetToTop,
        )
        updateTextArea(
            reasoningArea,
            reasoningScrollPane,
            entry.reasoning.ifBlank { "(no reasoning captured)" },
            resetToTop,
        )
        updateTextArea(
            lookupsArea,
            lookupsScrollPane,
            entry.toolActivity.ifBlank { "(no project lookups captured)" },
            resetToTop,
        )
        updateTextArea(
            promptArea,
            promptScrollPane,
            entry.promptTranscript.ifBlank { "(prompt transcript not captured)" },
            resetToTop,
        )
        updateAnswerPane(
            MarkdownPreviewRenderer.toHtml(entry.answer.ifBlank { "_No answer captured yet._" }),
            resetToTop,
        )
    }

    private fun metadataText(entry: QuestionAnswerHistoryEntry): String {
        val started = timestampFormatter.format(entry.startedAt)
        val finished = entry.finishedAt?.let { " - finished ${timestampFormatter.format(it)}" }.orEmpty()
        val error = entry.errorMessage?.takeIf { it.isNotBlank() }?.let { " - $it" }.orEmpty()
        return "${entry.kind.displayText} - ${entry.status.displayText} - started $started$finished - ${entry.sourceContext.locationText()}$error"
    }

    private fun readOnlyTextArea(accessibleName: String, monospace: Boolean = false): JBTextArea =
        JBTextArea().apply {
            isEditable = false
            isFocusable = true
            lineWrap = true
            wrapStyleWord = true
            foreground = UIUtil.getLabelForeground()
            background = UIUtil.getTextFieldBackground()
            border = JBUI.Borders.empty(8)
            accessibleContext.accessibleName = accessibleName
            if (monospace) {
                font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
            }
            installTextViewPopupMenu(this)
        }

    private fun installTextViewPopupMenu(textComponent: JTextComponent) {
        textComponent.componentPopupMenu = JPopupMenu().apply {
            add(JMenuItem("Copy").apply {
                addActionListener {
                    textComponent.copy()
                }
            })
            add(JMenuItem("Select All").apply {
                addActionListener {
                    textComponent.selectAll()
                }
            })
        }
    }

    private fun updateTextArea(
        textArea: JBTextArea,
        scrollPane: JBScrollPane,
        text: String,
        resetToTop: Boolean,
    ) {
        if (textArea.text == text) {
            if (resetToTop) {
                ScrollPositionPreserver.scrollToTop(scrollPane)
            }
            return
        }

        ScrollPositionPreserver.update(scrollPane, resetToTop) {
            textArea.text = text
        }
    }

    private fun updateAnswerPane(html: String, resetToTop: Boolean) {
        if (answerPane.text == html) {
            if (resetToTop) {
                ScrollPositionPreserver.scrollToTop(answerScrollPane)
            }
            return
        }

        if (resetToTop) {
            ScrollPositionPreserver.update(answerScrollPane, resetToTop = true) {
                answerPane.text = html
            }
        } else {
            answerAutoFollow.update {
                answerPane.text = html
            }
        }
    }

    private fun ensureHistoryListener() {
        if (historyListenerRegistration == null) {
            historyListenerRegistration = historyService.addListener(historyListener)
        }
    }

    private fun disposeHistoryListener() {
        historyListenerRegistration?.close()
        historyListenerRegistration = null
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

    private class HistoryEntryRenderer : ListCellRenderer<QuestionAnswerHistoryEntry> {
        private val delegate = DefaultListCellRenderer()

        override fun getListCellRendererComponent(
            list: JList<out QuestionAnswerHistoryEntry>,
            value: QuestionAnswerHistoryEntry?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ): Component {
            val label = delegate.getListCellRendererComponent(
                list,
                value?.let { listText(it) }.orEmpty(),
                index,
                isSelected,
                cellHasFocus,
            ) as JLabel
            label.border = JBUI.Borders.empty(4, 6)
            label.toolTipText = value?.question
            return label
        }

        private fun listText(entry: QuestionAnswerHistoryEntry): String =
            "${timestampFormatter.format(entry.startedAt)}  ${entry.kind.displayText}  ${entry.status.displayText}  " +
                PromptSnippetFormatter.snippet(entry.question, LIST_SNIPPET_LENGTH)
    }

    private companion object {
        const val HISTORY_TITLE = "${PluginBrand.NAME}, history"
        const val ANSWER_TAB_INDEX = 0
        const val LIST_SNIPPET_LENGTH = 70
        val timestampFormatter: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
    }
}
