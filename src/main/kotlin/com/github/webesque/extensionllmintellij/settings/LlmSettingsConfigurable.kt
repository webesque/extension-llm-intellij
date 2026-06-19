package com.github.webesque.extensionllmintellij.settings

import com.github.webesque.extensionllmintellij.PluginBrand
import com.github.webesque.extensionllmintellij.llm.OpenAiCompatibleModelCatalog
import com.intellij.icons.AllIcons
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import org.jdesktop.swingx.autocomplete.AutoCompleteDecorator
import java.awt.BorderLayout
import java.net.URI
import java.util.concurrent.CompletableFuture
import javax.swing.DefaultComboBoxModel
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class LlmSettingsConfigurable(
    private val project: Project,
) : SearchableConfigurable {

    private var panel: JPanel? = null
    private var baseUrlField: JBTextField? = null
    private var modelField: ComboBox<String>? = null
    private var apiKeyField: JPasswordField? = null
    private var projectFileLookupField: JBCheckBox? = null
    private var automaticallyOpenAnswersWindowField: JBCheckBox? = null
    private var codeGenerationPromptField: JBTextArea? = null
    private var questionAnswerPromptField: JBTextArea? = null
    private val modelCatalog = OpenAiCompatibleModelCatalog()
    private var modelSuggestionRefreshTimer: Timer? = null
    private var modelSuggestionGeneration: Int = 0

    override fun getId(): String = "alternatively.prompt"

    override fun getDisplayName(): String = PluginBrand.NAME

    override fun createComponent(): JComponent {
        val state = LlmSettingsState.instance.state
        val projectState = LlmProjectSettingsState.instance(project).state
        val baseUrl = JBTextField(state.baseUrl)
        val baseUrlHint = JBTextArea(ProviderBaseUrlValidation.HELP_TEXT, 2, 76).apply {
            isEditable = false
            isFocusable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            foreground = UIUtil.getContextHelpForeground()
            border = JBUI.Borders.emptyLeft(JBUI.scale(2))
        }
        val httpWarning = JBLabel(ProviderUrlSecurityHint.HTTP_WARNING, AllIcons.General.Warning, SwingConstants.LEADING).apply {
            isVisible = ProviderUrlSecurityHint.isPlainHttpUrl(baseUrl.text)
        }
        val baseUrlValidationMessage = JBLabel("", AllIcons.General.Warning, SwingConstants.LEADING).apply {
            updateBaseUrlValidationMessage(this, baseUrl.text)
        }
        val model = modelComboBox(state.model)
        val apiKey = JPasswordField(LlmCredentials.getApiKey().orEmpty())
        val projectFileLookup = JBCheckBox(ProjectFileLookupDisclosure.LABEL, projectState.projectFileLookupEnabled).apply {
            toolTipText = ProjectFileLookupDisclosure.WARNING
            accessibleContext.accessibleDescription = ProjectFileLookupDisclosure.WARNING
        }
        val projectFileLookupWarning = warningTextPanel(ProjectFileLookupDisclosure.WARNING)
        val automaticallyOpenAnswersWindow = JBCheckBox(
            "Automatically open answers window",
            state.automaticallyOpenAnswersWindow,
        ).apply {
            toolTipText = AUTOMATICALLY_OPEN_ANSWERS_WINDOW_DESCRIPTION
            accessibleContext.accessibleDescription = AUTOMATICALLY_OPEN_ANSWERS_WINDOW_DESCRIPTION
        }
        val codeGenerationPrompt = promptArea(
            text = codeGenerationAdditionalInstructions(state),
            accessibleName = "Code generation additional system instructions",
        )
        val questionAnswerPrompt = promptArea(
            text = questionAnswerAdditionalInstructions(state),
            accessibleName = "Question answering additional system instructions",
        )
        val promptTabs = JBTabbedPane().apply {
            addTab("Code Generation", promptPanel(codeGenerationPrompt))
            addTab("Question Answering", promptPanel(questionAnswerPrompt))
        }

        baseUrlField = baseUrl
        modelField = model
        apiKeyField = apiKey
        projectFileLookupField = projectFileLookup
        automaticallyOpenAnswersWindowField = automaticallyOpenAnswersWindow
        codeGenerationPromptField = codeGenerationPrompt
        questionAnswerPromptField = questionAnswerPrompt

        baseUrl.document.addDocumentListener(
            documentListener {
                httpWarning.isVisible = ProviderUrlSecurityHint.isPlainHttpUrl(baseUrl.text)
                updateBaseUrlValidationMessage(baseUrlValidationMessage, baseUrl.text)
                httpWarning.parent?.revalidate()
                httpWarning.parent?.repaint()
                baseUrlValidationMessage.parent?.revalidate()
                baseUrlValidationMessage.parent?.repaint()
                scheduleModelSuggestionRefresh()
            },
        )
        apiKey.document.addDocumentListener(
            documentListener {
                scheduleModelSuggestionRefresh()
            },
        )
        scheduleModelSuggestionRefresh(delayMillis = 0)

        return FormBuilder
            .createFormBuilder()
            .addLabeledComponent(JBLabel("Base URL:"), baseUrl, 1, false)
            .addComponent(baseUrlHint, 1)
            .addComponent(httpWarning, 1)
            .addComponent(baseUrlValidationMessage, 1)
            .addLabeledComponent(JBLabel("Model:"), model, 1, false)
            .addLabeledComponent(JBLabel("API key:"), apiKey, 1, false)
            .addComponent(projectFileLookup, 1)
            .addComponent(projectFileLookupWarning, 1)
            .addComponent(automaticallyOpenAnswersWindow, 1)
            .addComponent(promptTabs, 1)
            .addComponentFillVertically(JPanel(), 0)
            .panel
            .also { panel = it }
    }

    override fun isModified(): Boolean {
        val state = LlmSettingsState.instance.state
        val projectState = LlmProjectSettingsState.instance(project).state
        return baseUrlField?.text != state.baseUrl ||
            model() != state.model ||
            apiKey() != LlmCredentials.getApiKey().orEmpty() ||
            projectFileLookupEnabled() != projectState.projectFileLookupEnabled ||
            automaticallyOpenAnswersWindow() != state.automaticallyOpenAnswersWindow ||
            codeGenerationPrompt() != codeGenerationAdditionalInstructions(state) ||
            questionAnswerPrompt() != questionAnswerAdditionalInstructions(state)
    }

    override fun apply() {
        val state = LlmSettingsState.instance.state
        val baseUrl = baseUrlField?.text.orEmpty()
        ProviderBaseUrlValidation.validationMessage(baseUrl)?.let { message ->
            throw ConfigurationException(message)
        }

        val normalizedBaseUrl = ProviderBaseUrlValidation.normalizedBaseUrl(baseUrl)
        state.baseUrl = normalizedBaseUrl
        baseUrlField?.text = normalizedBaseUrl
        state.model = model()
        state.automaticallyOpenAnswersWindow = automaticallyOpenAnswersWindow()
        state.codeGenerationPrompt = codeGenerationPrompt()
        state.questionAnswerPrompt = questionAnswerPrompt()
        LlmProjectSettingsState.instance(project).state.projectFileLookupEnabled = projectFileLookupEnabled()
        LlmCredentials.setApiKey(apiKey())
    }

    override fun reset() {
        val state = LlmSettingsState.instance.state
        baseUrlField?.text = state.baseUrl
        setModel(state.model)
        apiKeyField?.text = LlmCredentials.getApiKey().orEmpty()
        projectFileLookupField?.isSelected =
            LlmProjectSettingsState.instance(project).state.projectFileLookupEnabled
        automaticallyOpenAnswersWindowField?.isSelected = state.automaticallyOpenAnswersWindow
        codeGenerationPromptField?.text = codeGenerationAdditionalInstructions(state)
        questionAnswerPromptField?.text = questionAnswerAdditionalInstructions(state)
        scheduleModelSuggestionRefresh(delayMillis = 0)
    }

    override fun disposeUIResources() {
        modelSuggestionGeneration++
        modelSuggestionRefreshTimer?.stop()
        modelSuggestionRefreshTimer = null
        panel = null
        baseUrlField = null
        modelField = null
        apiKeyField = null
        projectFileLookupField = null
        automaticallyOpenAnswersWindowField = null
        codeGenerationPromptField = null
        questionAnswerPromptField = null
    }

    private fun apiKey(): String =
        apiKeyField?.password?.concatToString().orEmpty()

    private fun model(): String =
        modelField?.editor?.item?.toString().orEmpty().trim()

    private fun setModel(value: String) {
        val normalizedValue = value.trim()
        modelField?.selectedItem = normalizedValue
        modelField?.editor?.item = normalizedValue
    }

    private fun projectFileLookupEnabled(): Boolean =
        projectFileLookupField?.isSelected == true

    private fun automaticallyOpenAnswersWindow(): Boolean =
        automaticallyOpenAnswersWindowField?.isSelected == true

    private fun codeGenerationPrompt(): String =
        codeGenerationPromptField?.text.orEmpty().trim()

    private fun questionAnswerPrompt(): String =
        questionAnswerPromptField?.text.orEmpty().trim()

    private fun codeGenerationAdditionalInstructions(state: LlmSettingsState.Settings): String =
        state.codeGenerationPrompt.trim()

    private fun questionAnswerAdditionalInstructions(state: LlmSettingsState.Settings): String =
        state.questionAnswerPrompt.trim()

    private fun modelComboBox(initialModel: String): ComboBox<String> =
        ComboBox<String>(modelSuggestionsModel(currentModel = initialModel, suggestions = emptyList())).apply {
            isEditable = true
            maximumRowCount = MODEL_SUGGESTION_ROW_COUNT
            selectedItem = initialModel
            editor.item = initialModel
            AutoCompleteDecorator.decorate(this)
        }

    private fun scheduleModelSuggestionRefresh(delayMillis: Int = MODEL_SUGGESTION_REFRESH_DELAY_MILLIS) {
        val timer = modelSuggestionRefreshTimer ?: Timer(delayMillis) {
            refreshModelSuggestions()
        }.apply {
            isRepeats = false
            modelSuggestionRefreshTimer = this
        }
        timer.initialDelay = delayMillis
        timer.delay = delayMillis
        timer.restart()
    }

    private fun refreshModelSuggestions() {
        val baseUrl = ProviderBaseUrlValidation.normalizedBaseUrl(baseUrlField?.text.orEmpty())
        if (baseUrl.isBlank() || ProviderBaseUrlValidation.validationMessage(baseUrl) != null) {
            modelSuggestionGeneration++
            updateModelSuggestions(emptyList())
            return
        }

        val apiKey = apiKey()
        val requestGeneration = ++modelSuggestionGeneration
        CompletableFuture
            .supplyAsync {
                modelCatalog.modelIds(baseUrl = baseUrl, apiKey = apiKey)
            }
            .whenComplete { suggestions, _ ->
                SwingUtilities.invokeLater {
                    if (requestGeneration != modelSuggestionGeneration || panel == null) {
                        return@invokeLater
                    }

                    updateModelSuggestions(suggestions.orEmpty())
                }
            }
    }

    private fun updateModelSuggestions(suggestions: List<String>) {
        val comboBox = modelField ?: return
        val currentModel = model()
        comboBox.model = modelSuggestionsModel(currentModel = currentModel, suggestions = suggestions)
        comboBox.editor.item = currentModel
    }

    private fun modelSuggestionsModel(
        currentModel: String,
        suggestions: List<String>,
    ): DefaultComboBoxModel<String> =
        DefaultComboBoxModel(
            (listOf(currentModel) + suggestions)
                .map(String::trim)
                .filter(String::isNotBlank)
                .distinct()
                .toTypedArray(),
        )

    private fun documentListener(onChange: () -> Unit): DocumentListener =
        object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) {
                onChange()
            }

            override fun removeUpdate(event: DocumentEvent) {
                onChange()
            }

            override fun changedUpdate(event: DocumentEvent) {
                onChange()
            }
        }

    private fun promptArea(text: String, accessibleName: String): JBTextArea =
        JBTextArea(text, 10, 76).apply {
            lineWrap = true
            wrapStyleWord = true
            border = JBUI.Borders.empty(4)
            accessibleContext.accessibleName = accessibleName
            accessibleContext.accessibleDescription =
                "Additional system instructions appended after the built-in base prompt."
        }

    private fun promptPanel(promptArea: JBTextArea): JPanel {
        val promptLabel = JBLabel("Additional system instructions appended after the built-in base prompt:").apply {
            labelFor = promptArea
        }

        return JPanel(BorderLayout(JBUI.scale(6), JBUI.scale(6))).apply {
            add(promptLabel, BorderLayout.NORTH)
            add(JBScrollPane(promptArea), BorderLayout.CENTER)
        }
    }

    private fun warningTextPanel(text: String): JPanel {
        val warningText = JBTextArea(text, 3, 76).apply {
            isEditable = false
            isFocusable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            foreground = UIUtil.getLabelForeground()
            border = JBUI.Borders.empty()
        }
        return JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            border = JBUI.Borders.emptyLeft(JBUI.scale(22))
            accessibleContext.accessibleName = "Project file lookup warning"
            accessibleContext.accessibleDescription = text
            add(
                JBLabel(AllIcons.General.Warning).apply {
                    verticalAlignment = SwingConstants.TOP
                    accessibleContext.accessibleName = "Warning"
                },
                BorderLayout.WEST,
            )
            add(warningText, BorderLayout.CENTER)
        }
    }

    private fun updateBaseUrlValidationMessage(label: JBLabel, baseUrl: String) {
        val message = ProviderBaseUrlValidation.validationMessage(baseUrl)
        label.text = message.orEmpty()
        label.isVisible = message != null
        label.accessibleContext.accessibleName = "Base URL validation"
        label.accessibleContext.accessibleDescription = message
    }

    private companion object {
        const val AUTOMATICALLY_OPEN_ANSWERS_WINDOW_DESCRIPTION: String =
            "When an answer starts streaming, open the answers window without taking focus and skip the answer-ready notification."
        const val MODEL_SUGGESTION_REFRESH_DELAY_MILLIS: Int = 500
        const val MODEL_SUGGESTION_ROW_COUNT: Int = 12
    }
}

object ProviderUrlSecurityHint {
    const val HTTP_WARNING: String =
        "HTTP provider URLs are not encrypted. Use HTTPS unless this is a trusted local endpoint."

    fun isPlainHttpUrl(baseUrl: String): Boolean =
        baseUrl.trim().startsWith("http://", ignoreCase = true)
}

object ProviderBaseUrlValidation {
    const val HELP_TEXT: String =
        "OpenAI-compatible API root up to and including /v1"

    private const val GENERAL_MESSAGE: String =
        "Base URL must be an HTTP(S) API root ending in /v1, for example https://api.openai.com/v1."

    fun normalizedBaseUrl(baseUrl: String): String =
        baseUrl.trim().trimEnd('/')

    fun validationMessage(baseUrl: String): String? {
        val normalizedBaseUrl = normalizedBaseUrl(baseUrl)
        if (normalizedBaseUrl.isBlank()) {
            return null
        }

        val uri = try {
            URI(normalizedBaseUrl)
        } catch (_: Exception) {
            return GENERAL_MESSAGE
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return GENERAL_MESSAGE
        }
        if (uri.host.isNullOrBlank()) {
            return GENERAL_MESSAGE
        }
        if (!uri.rawQuery.isNullOrBlank() || !uri.rawFragment.isNullOrBlank()) {
            return "Base URL must stop at the /v1 API root and must not include query parameters or fragments."
        }

        val path = uri.path.trimEnd('/')
        if (path.endsWith("/chat/completions") || path.endsWith("/models")) {
            return "Base URL must be the API root ending in /v1; do not include endpoint paths like /chat/completions or /models."
        }
        if (path != "/v1" && !path.endsWith("/v1")) {
            return "Base URL must end in /v1, for example http://localhost:11434/v1."
        }

        return null
    }
}
