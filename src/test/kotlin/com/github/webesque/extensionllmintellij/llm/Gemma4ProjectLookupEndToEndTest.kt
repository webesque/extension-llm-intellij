package com.github.webesque.extensionllmintellij.llm

import com.github.webesque.extensionllmintellij.actions.AskAboutSelectionAction
import com.github.webesque.extensionllmintellij.actions.SelectionPrompt
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryEntry
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryService
import com.github.webesque.extensionllmintellij.history.QuestionAnswerHistoryStatus
import com.github.webesque.extensionllmintellij.scope.MarkdownCodeFenceStripper
import com.github.webesque.extensionllmintellij.settings.LlmProjectSettingsState
import com.github.webesque.extensionllmintellij.settings.LlmSettingsState
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

data class ModelE2eProfile(
    val id: String,
    val label: String,
    val promptStrings: LlmPromptStringSet,
    val enabledProperty: String,
    val baseUrlProperty: String,
    val modelProperty: String,
    val enabledEnv: String,
    val baseUrlEnv: String,
    val modelEnv: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val generationTimeoutMillis: Long = ModelE2eProfiles.DEFAULT_GENERATION_TIMEOUT_MILLIS,
) {
    fun matches(value: String): Boolean =
        id.equals(value, ignoreCase = true) ||
            label.equals(value, ignoreCase = true) ||
            label.replace("-", "").equals(value, ignoreCase = true)
}

object ModelE2eProfiles {
    val GEMMA4: ModelE2eProfile =
        ModelE2eProfile(
            id = "gemma4",
            label = "Gemma4",
            promptStrings = Gemma4LlmPromptStrings,
            enabledProperty = "alternativelyPrompt.gemma4E2e.enabled",
            baseUrlProperty = "alternativelyPrompt.gemma4E2e.baseUrl",
            modelProperty = "alternativelyPrompt.gemma4E2e.model",
            enabledEnv = "ALTERNATIVELY_PROMPT_GEMMA4_E2E_ENABLED",
            baseUrlEnv = "ALTERNATIVELY_PROMPT_GEMMA4_E2E_BASE_URL",
            modelEnv = "ALTERNATIVELY_PROMPT_GEMMA4_E2E_MODEL",
            defaultBaseUrl = "http://[::1]:6001/v1",
            defaultModel = "gemma4-26b-a4b",
        )

    val GPT_OSS: ModelE2eProfile =
        ModelE2eProfile(
            id = "gptoss",
            label = "GPT-OSS",
            promptStrings = GptOssLlmPromptStrings,
            enabledProperty = "alternativelyPrompt.gptOssE2e.enabled",
            baseUrlProperty = "alternativelyPrompt.gptOssE2e.baseUrl",
            modelProperty = "alternativelyPrompt.gptOssE2e.model",
            enabledEnv = "ALTERNATIVELY_PROMPT_GPT_OSS_E2E_ENABLED",
            baseUrlEnv = "ALTERNATIVELY_PROMPT_GPT_OSS_E2E_BASE_URL",
            modelEnv = "ALTERNATIVELY_PROMPT_GPT_OSS_E2E_MODEL",
            defaultBaseUrl = "http://[::1]:6001/v1",
            defaultModel = "gpt-oss-20b",
        )

    val QWEN36: ModelE2eProfile =
        ModelE2eProfile(
            id = "qwen36",
            label = "Qwen36",
            promptStrings = Qwen36LlmPromptStrings,
            enabledProperty = "alternativelyPrompt.qwen36E2e.enabled",
            baseUrlProperty = "alternativelyPrompt.qwen36E2e.baseUrl",
            modelProperty = "alternativelyPrompt.qwen36E2e.model",
            enabledEnv = "ALTERNATIVELY_PROMPT_QWEN36_E2E_ENABLED",
            baseUrlEnv = "ALTERNATIVELY_PROMPT_QWEN36_E2E_BASE_URL",
            modelEnv = "ALTERNATIVELY_PROMPT_QWEN36_E2E_MODEL",
            defaultBaseUrl = "http://[::1]:6001/v1",
            defaultModel = "qwen36-35b-a3b",
            generationTimeoutMillis = 600_000L,
        )

    val ALL: List<ModelE2eProfile> = listOf(GEMMA4, GPT_OSS, QWEN36)

    const val DEFAULT_GENERATION_TIMEOUT_MILLIS: Long = 240_000L
    const val ENABLED_PROPERTY: String = "alternativelyPrompt.modelE2e.enabled"
    const val ENABLED_ENV: String = "ALTERNATIVELY_PROMPT_MODEL_E2E_ENABLED"
    const val ACTIVE_PROFILE_PROPERTY: String = "alternativelyPrompt.modelE2e.profile"
    const val ACTIVE_PROFILE_ENV: String = "ALTERNATIVELY_PROMPT_MODEL_E2E_PROFILE"
    const val BASE_URL_PROPERTY: String = "alternativelyPrompt.modelE2e.baseUrl"
    const val BASE_URL_ENV: String = "ALTERNATIVELY_PROMPT_MODEL_E2E_BASE_URL"
    const val MODEL_PROPERTY: String = "alternativelyPrompt.modelE2e.model"
    const val MODEL_ENV: String = "ALTERNATIVELY_PROMPT_MODEL_E2E_MODEL"

    fun active(): ModelE2eProfile {
        val configured = configuredValue(ACTIVE_PROFILE_PROPERTY, ACTIVE_PROFILE_ENV)
            ?: return GEMMA4
        return ALL.firstOrNull { it.matches(configured) }
            ?: error("Unknown model E2E profile '$configured'. Expected one of: ${ALL.joinToString { it.id }}")
    }

    private fun configuredValue(propertyName: String, environmentName: String): String? =
        System.getProperty(propertyName)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: System.getenv(environmentName)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
}

class ModelProjectLookupEndToEndTest : ModelProjectLookupEndToEndTestCase(ModelE2eProfiles.active()) {

    fun testHowIsReferencedServiceImplementedReadsServiceFileBeforeAnswering() {
        if (!isEnabled()) {
            return
        }

        val result = withGemma4ProjectLookupSettings {
            addRepositoryFile(CURRENT_SERVICE_PATH)
            addRepositoryFile(PROJECT_LOOKUP_SERVICE_PATH)

            askGemma4(
                currentFilePath = CURRENT_SERVICE_PATH,
                question = "How is ProjectFileLookupService implemented?",
                targetText = "project.service<ProjectFileLookupService>()",
            )
        }

        assertToolReadBeforeAnswer(result, PROJECT_LOOKUP_SERVICE_PATH)
        assertTrue(
            result.diagnostic("Expected answer to describe the lookup service implementation."),
            result.answer.contains("getFile", ignoreCase = true) ||
                result.answer.contains("lookup", ignoreCase = true),
        )
    }

    fun testHowDoesReferencedCredentialHelperWorkReadsCredentialFileBeforeAnswering() {
        if (!isEnabled()) {
            return
        }

        val result = withGemma4ProjectLookupSettings {
            addRepositoryFile(SETTINGS_CONFIGURABLE_PATH)
            addRepositoryFile(CREDENTIALS_PATH)

            askGemma4(
                currentFilePath = SETTINGS_CONFIGURABLE_PATH,
                question = "How does LlmCredentials implement storing the provider API key?",
                targetText = "LlmCredentials.getApiKey()",
            )
        }

        assertToolReadBeforeAnswer(result, CREDENTIALS_PATH)
        assertTrue(
            result.diagnostic("Expected answer to describe the credential helper implementation."),
            result.answer.contains("PasswordSafe", ignoreCase = true) ||
                result.answer.contains("CredentialAttributes", ignoreCase = true),
        )
    }

    fun testAnswersProjectLookupQuestionsConcurrently() {
        if (!isEnabled()) {
            return
        }

        val historyService = project.service<QuestionAnswerHistoryService>()
        historyService.clear()
        val results = withGemma4ProjectLookupSettings {
            addRepositoryFile(CURRENT_SERVICE_PATH)
            addRepositoryFile(SETTINGS_CONFIGURABLE_PATH)
            addRepositoryFile(SETTINGS_STATE_PATH)
            addRepositoryFile(CREDENTIALS_PATH)
            addRepositoryFile(PROJECT_LOOKUP_SERVICE_PATH)
            val currentFile = myFixture.findFileInTempDir(SETTINGS_CONFIGURABLE_PATH)
                ?: error("Missing test project file: $SETTINGS_CONFIGURABLE_PATH")
            myFixture.openFileInEditor(currentFile)

            val executor = Executors.newSingleThreadExecutor()
            try {
                val candidateLimitQuestion = executor.submitGemma4("lookup candidate limit service query") {
                    askLookupCandidateLimitQuestion()
                }

                invokeSettingsAndCredentialAskAction()

                Gemma4ConcurrentResults(
                    actionResult = waitForCompletedHistoryEntry(historyService).toGemma4AskResult(),
                    candidateLimitResult = awaitGemma4Result("lookup candidate limit service query", candidateLimitQuestion),
                )
            } finally {
                executor.shutdownNow()
            }
        }

        assertSettingsAndCredentialAnswer("real ask action flow", results.actionResult)
        assertTrue(
            results.actionResult.diagnostic("Expected the real ask action flow to complete successfully."),
            results.actionResult.status == QuestionAnswerHistoryStatus.COMPLETE.name,
        )
        assertLookupCandidateLimitAnswer(results.candidateLimitResult)
    }

    private fun invokeSettingsAndCredentialAskAction() {
        invokeAskAboutCodeAction(
            editor = myFixture.editor,
            selection = SelectionPrompt(
                text = """
                    This settings configurable loads persisted settings and the provider API key.
                    The exact persisted storage filename and credential username are not visible in this file.
                """.trimIndent(),
                scopeOffset = 0,
                startOffset = 0,
                endOffset = 0,
            ),
            question = SETTINGS_AND_CREDENTIAL_QUESTION,
        )
    }

    private fun askLookupCandidateLimitQuestion(): Gemma4AskResult =
        askGemma4(
            currentFilePath = CURRENT_SERVICE_PATH,
            question = """
                    The project lookup path in this service delegates to ProjectFileLookupService.
                    What is the numeric maximum number of ambiguous candidate project paths returned by that lookup implementation?
                    Answer only the integer.
                """.trimIndent(),
            targetText = "The current service only delegates project lookup; the exact ambiguous candidate limit is in the referenced lookup implementation.",
        )

    private fun assertSettingsAndCredentialAnswer(label: String, result: Gemma4AskResult) {
        assertToolRead(result, SETTINGS_STATE_PATH)
        assertToolRead(result, CREDENTIALS_PATH)
        assertTrue(
            result.diagnostic("Expected $label to use at least two project file reads."),
            result.toolReadCount >= 2,
        )
        assertTrue(
            result.diagnostic("Expected $label answer to include the settings XML storage filename."),
            result.answer.contains("alternatively-prompt.xml"),
        )
        assertTrue(
            result.diagnostic("Expected $label answer to include the credential username."),
            result.answer.withAsciiDashes().contains("openai-compatible-api-key"),
        )
    }

    private fun assertLookupCandidateLimitAnswer(result: Gemma4AskResult) {
        assertToolRead(result, PROJECT_LOOKUP_SERVICE_PATH)
        assertTrue(
            result.diagnostic("Expected answer to contain the MAX_FILE_MATCH_CANDIDATES value."),
            Regex("""\b10\b""").containsMatchIn(result.answer),
        )
    }

    private fun assertToolReadBeforeAnswer(result: Gemma4AskResult, path: String) {
        assertToolRead(result, path)
        val toolIndex = result.eventLog.indexOf(path)
        val answerIndex = result.eventLog.indexOf(ANSWER_STARTED_EVENT)
        assertTrue(
            result.diagnostic("Expected $path to be read before answer content was emitted."),
            toolIndex >= 0 && answerIndex >= 0 && toolIndex < answerIndex,
        )
    }

    private fun String.withAsciiDashes(): String =
        replace(Regex("""[\u2010\u2011\u2012\u2013\u2014\u2015\u2212\uFE58\uFE63\uFF0D]"""), "-")

    private fun ExecutorService.submitGemma4(
        label: String,
        block: () -> Gemma4AskResult,
    ): CompletableFuture<Gemma4AskResult> =
        CompletableFuture.supplyAsync({ block() }, this)

    private fun awaitGemma4Result(
        label: String,
        future: CompletableFuture<Gemma4AskResult>,
    ): Gemma4AskResult {
        try {
            return future.get(MODEL_CALL_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (exception: Exception) {
            val root = exception.rootCause()
            fail(
                """
                Timed out or failed waiting for $modelLabel $label.

                ${root::class.java.name}: ${root.message}

                ${root.stackTraceToString()}
                """.trimIndent(),
            )
            error("unreachable")
        }
    }

    private data class Gemma4ConcurrentResults(
        val actionResult: Gemma4AskResult,
        val candidateLimitResult: Gemma4AskResult,
    )

    private companion object {
        const val ANSWER_STARTED_EVENT = "answer-started"

        val SETTINGS_AND_CREDENTIAL_QUESTION: String =
            """
            In this settings configurable, what XML storage file persists the settings state class used here,
            and what credential-store user name is used by the credential helper for the provider API key?

            Answer exactly in this format, with no extra text:
            <xml-storage-filename>|<credential-user-name>
            """.trimIndent()
    }
}

class ModelCodeGenerationEndToEndTest : ModelProjectLookupEndToEndTestCase(ModelE2eProfiles.active()) {

    fun testGenerationUsesReferencedPolicyInValidationCode() {
        if (!isEnabled()) {
            return
        }

        val result = withGemma4CodeGenerationSettings(
            projectLookupEnabled = true,
            codeGenerationPrompt = projectLookupGenerationE2ePromptTuning(),
        ) {
            myFixture.addFileToProject(REVIEW_COMMAND_PATH, REVIEW_COMMAND_TEXT)
            myFixture.addFileToProject(REVIEW_POLICY_PATH, REVIEW_POLICY_TEXT)

            generateGemma4CodeWithTimeout(
                prompt = "insert validation before running review using ReviewPolicy's project-defined limits and allowed suffixes",
                filePath = REVIEW_COMMAND_PATH,
                fileText = REVIEW_COMMAND_TEXT,
                insertionTarget = promptStrings.codeGenerationInsertionTarget(
                    targetLine = "        // Validate request before starting review",
                    closestScopeText = REVIEW_COMMAND_RUN_SCOPE,
                ),
            )
        }

        assertTrue(
            result.diagnostic("Expected generated code to use the referenced ReviewPolicy object."),
            result.code.contains("ReviewPolicy"),
        )
        assertTrue(
            result.diagnostic("Expected generated code to use project-defined policy members."),
            listOf("MAX_CHANGED_FILES", "ALLOWED_SUFFIXES", "REJECTION_MESSAGE", "too-many-files-for-safe-review")
                .any { result.code.contains(it) },
        )
    }

    fun testGenerationUsesReferencedAuditConstantsAndPayloadFactory() {
        if (!isEnabled()) {
            return
        }

        val result = withGemma4CodeGenerationSettings(
            projectLookupEnabled = true,
            codeGenerationPrompt = projectLookupGenerationE2ePromptTuning(),
        ) {
            myFixture.addFileToProject(PAYMENT_HANDLER_PATH, PAYMENT_HANDLER_TEXT)
            myFixture.addFileToProject(AUDIT_EVENT_NAMES_PATH, AUDIT_EVENT_NAMES_TEXT)
            myFixture.addFileToProject(AUDIT_PAYLOAD_FACTORY_PATH, AUDIT_PAYLOAD_FACTORY_TEXT)

            generateGemma4CodeWithTimeout(
                prompt = "insert completed-payment audit recording using the project's audit event name and payload factory",
                filePath = PAYMENT_HANDLER_PATH,
                fileText = PAYMENT_HANDLER_TEXT,
                insertionTarget = promptStrings.codeGenerationInsertionTarget(
                    targetLine = "        // Record completion audit",
                    closestScopeText = PAYMENT_HANDLER_COMPLETE_SCOPE,
                ),
            )
        }

        assertTrue(
            result.diagnostic("Expected generated code to use the project audit event name."),
            result.code.contains("PAYMENT_COMPLETED") ||
                result.code.contains("billing.payment.completed.v3"),
        )
        assertTrue(
            result.diagnostic("Expected generated code to use the project payload factory."),
            result.code.contains("AuditPayloadFactory") &&
                result.code.contains("checkoutSettlementPayload"),
        )
    }

    fun testGenerationUsesSpecifiedDeliveryChannelWithoutClarification() {
        if (!isEnabled()) {
            return
        }

        val result = withGemma4CodeGenerationSettings {
            generateGemma4CodeWithTimeout(
                prompt = "insert the notifier call using the pagerduty delivery channel",
                filePath = INCIDENT_ALERT_COMMAND_PATH,
                fileText = INCIDENT_ALERT_COMMAND_TEXT,
                insertionTarget = promptStrings.codeGenerationInsertionTarget(
                    targetLine = "        // Dispatch alert through the selected channel",
                    closestScopeText = INCIDENT_ALERT_RUN_SCOPE,
                ),
            )
        }

        assertNoClarificationRequested(result)
        assertTrue(
            result.diagnostic("Expected generated code to use the specified delivery channel."),
            result.code.contains("pagerduty", ignoreCase = true),
        )
    }

    private fun assertNoClarificationRequested(result: Gemma4CodeResult) {
        assertTrue(
            result.diagnostic("Expected $modelLabel code generation not to ask a clarifying question during E2E."),
            result.clarificationQuestions.isEmpty(),
        )
        assertTrue(
            result.diagnostic("Expected $modelLabel not to call ${LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME} during E2E."),
            !result.toolActivity.contains("Tool call: ${LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME}"),
        )
    }

    private fun projectLookupGenerationE2ePromptTuning(): String =
        when (modelLabel) {
            "Qwen36" ->
                "Qwen36 project lookup e2e rule: when final code will use multiple imported project-owned symbols, read each directly used imported symbol's source file once before code, preferably in the same lookup turn. If one imported symbol file is loaded and another directly used imported symbol file is still unloaded, emit only the remaining lookup call and no prose. After those files are loaded, do not look up receiver, dependency, collaborator, or interface declarations just to discover background signatures. Use visible receiver variables as integration points, output the short snippet only, and stop. Use exact callable tokens from loaded declarations; do not invent helper method names from task wording."
            else -> ""
        }

    private companion object {
        const val REVIEW_COMMAND_PATH = "src/main/kotlin/com/example/review/ReviewCommand.kt"
        const val REVIEW_POLICY_PATH = "src/main/kotlin/com/example/rules/ReviewPolicy.kt"
        const val PAYMENT_HANDLER_PATH = "src/main/kotlin/com/example/billing/PaymentHandler.kt"
        const val AUDIT_EVENT_NAMES_PATH = "src/main/kotlin/com/example/audit/AuditEventNames.kt"
        const val AUDIT_PAYLOAD_FACTORY_PATH = "src/main/kotlin/com/example/audit/AuditPayloadFactory.kt"
        const val INCIDENT_ALERT_COMMAND_PATH = "src/main/kotlin/com/example/alerts/IncidentAlertCommand.kt"

        val REVIEW_COMMAND_TEXT: String =
            """
            package com.example.review

            import com.example.rules.ReviewPolicy

            class ReviewCommand(private val runner: ReviewRunner) {
                fun run(request: ReviewRequest): ReviewResult {
                    val selectedFiles = request.changedFiles

                    // Validate request before starting review

                    return runner.run(request)
                }
            }
            """.trimIndent()

        val REVIEW_COMMAND_RUN_SCOPE: String =
            """
            fun run(request: ReviewRequest): ReviewResult {
                val selectedFiles = request.changedFiles

                // Validate request before starting review

                return runner.run(request)
            }
            """.trimIndent()

        val REVIEW_POLICY_TEXT: String =
            """
            package com.example.rules

            object ReviewPolicy {
                const val MAX_CHANGED_FILES: Int = 17
                const val REJECTION_MESSAGE: String = "too-many-files-for-safe-review"
                val ALLOWED_SUFFIXES: Set<String> = setOf(".kt", ".kts", ".java")
            }
            """.trimIndent()

        val PAYMENT_HANDLER_TEXT: String =
            """
            package com.example.billing

            import com.example.audit.AuditEventNames
            import com.example.audit.AuditPayloadFactory

            class PaymentHandler(
                private val auditSink: AuditSink,
            ) {
                fun complete(payment: Payment) {
                    val paymentId = payment.id
                    val amountCents = payment.amountCents

                    // Record completion audit

                    payment.markComplete()
                }
            }
            """.trimIndent()

        val PAYMENT_HANDLER_COMPLETE_SCOPE: String =
            """
            fun complete(payment: Payment) {
                val paymentId = payment.id
                val amountCents = payment.amountCents

                // Record completion audit

                payment.markComplete()
            }
            """.trimIndent()

        val AUDIT_EVENT_NAMES_TEXT: String =
            """
            package com.example.audit

            object AuditEventNames {
                const val PAYMENT_COMPLETED: String = "billing.payment.completed.v3"
            }
            """.trimIndent()

        val AUDIT_PAYLOAD_FACTORY_TEXT: String =
            """
            package com.example.audit

            object AuditPayloadFactory {
                fun checkoutSettlementPayload(
                    paymentId: String,
                    amountCents: Long,
                    eventName: String,
                ): Map<String, Any> =
                    mapOf(
                        "event" to eventName,
                        "payment_id" to paymentId,
                        "amount_cents" to amountCents,
                        "source" to "checkout-api",
                    )
            }
            """.trimIndent()

        val INCIDENT_ALERT_COMMAND_TEXT: String =
            """
            package com.example.alerts

            interface IncidentNotifier {
                fun send(channel: String, severity: String, message: String)
            }

            data class IncidentRequest(
                val severity: String,
                val message: String,
            )

            class IncidentAlertCommand(
                private val notifier: IncidentNotifier,
            ) {
                fun run(request: IncidentRequest) {
                    val severity = request.severity
                    val message = request.message

                    // Dispatch alert through the selected channel

                    recordDispatch(severity)
                }

                private fun recordDispatch(severity: String) {
                    println("alert-dispatched:${'$'}severity")
                }
            }
            """.trimIndent()

        val INCIDENT_ALERT_RUN_SCOPE: String =
            """
            fun run(request: IncidentRequest) {
                val severity = request.severity
                val message = request.message

                // Dispatch alert through the selected channel

                recordDispatch(severity)
            }
            """.trimIndent()

    }
}

class ModelCodeInsertionEndToEndTest : ModelProjectLookupEndToEndTestCase(ModelE2eProfiles.active()) {

    fun testGeneratesInsertionSnippetForLazyGitCommits() {
        if (!isEnabled()) {
            return
        }

        val result = withGemma4CodeGenerationSettings(
            codeGenerationPrompt = lazyGitCommitsE2ePromptTuning(),
        ) {
            generateGemma4CodeWithTimeout(
                prompt = "lazily fetch git commits for repository path given as arg1",
                filePath = REVIEW_COMMITS_COMMAND_PATH,
                fileText = REVIEW_COMMITS_COMMAND_TEXT,
                insertionTarget = promptStrings.codeGenerationInsertionTarget(
                    targetLine = "        \$io->text('Scanning repository history...');",
                    closestScopeText = REVIEW_COMMITS_EXECUTE_SCOPE,
                ),
            )
        }

        assertTrue(
            result.diagnostic("Expected generated code to use the command argument."),
            result.code.contains("arg1"),
        )
        assertTrue(
            result.diagnostic("Expected generated code to invoke git."),
            result.code.contains("git", ignoreCase = true),
        )
        assertTrue(
            result.diagnostic("Expected generated code to fetch commits lazily."),
            hasLazyCommitFetch(result.code),
        )
        assertFalse(
            result.diagnostic("Expected code-only output without markdown fences."),
            result.code.contains("```"),
        )
        assertFalse(
            result.diagnostic("Expected generated code not to include the insertion target line."),
            result.code.contains("\$io->text('Scanning repository history...');"),
        )
        assertFalse(
            result.diagnostic("Expected generated code to stay inside the current method scope."),
            result.code.contains("private function", ignoreCase = true),
        )
    }

    private fun hasLazyCommitFetch(code: String): Boolean =
        code.contains("yield") ||
            code.contains("Generator") ||
            code.contains("getIterator") ||
            code.contains("getIncrementalOutput") && code.contains("start()") ||
            code.contains("fgets") && (
                code.contains("popen") ||
                    code.contains("proc_open")
                )

    private fun lazyGitCommitsE2ePromptTuning(): String =
        "Deferred value generation rule: when a task asks to fetch or produce values lazily, create a local deferred value producer before consuming results. Prefer language-native generators, iterables, or line-reading process handles that yield one value at a time. Do not satisfy lazy fetching with a synchronous callback that only writes each chunk to output. If the request already states the input source and behavior, do not ask for extra choices."

    private companion object {
        const val REVIEW_COMMITS_COMMAND_PATH = "src/Command/ReviewRepositoryCommitsCommand.php"

        val REVIEW_COMMITS_COMMAND_TEXT: String =
            """
            <?php

            namespace App\Command;

            use Symfony\Component\Console\Attribute\AsCommand;
            use Symfony\Component\Console\Command\Command;
            use Symfony\Component\Console\Input\InputArgument;
            use Symfony\Component\Console\Input\InputInterface;
            use Symfony\Component\Console\Output\OutputInterface;
            use Symfony\Component\Console\Style\SymfonyStyle;

            #[AsCommand(name: 'app:review-repository-commits')]
            class ReviewRepositoryCommitsCommand extends Command
            {
                protected function configure(): void
                {
                    ${'$'}this->addArgument('arg1', InputArgument::REQUIRED, 'Repository path');
                }

                protected function execute(InputInterface ${'$'}input, OutputInterface ${'$'}output): int
                {
                    ${'$'}io = new SymfonyStyle(${'$'}input, ${'$'}output);
                    ${'$'}io->title('Reviewing Repository Commits');

                    // Placeholder for actual review logic implementation
                    ${'$'}io->text('Scanning repository history...');

                    ${'$'}progressBar = ${'$'}io->createProgressBar();
                    ${'$'}progressBar->start();

                    for (${'$'}i = 0; ${'$'}i < 5; ${'$'}i++) {
                        usleep(200000); // Simulate processing time for each commit
                        ${'$'}progressBar->advance();
                    }

                    ${'$'}progressBar->finish();
                    ${'$'}io->success('Done.');

                    return Command::SUCCESS;
                }
            }
            """.trimIndent()

        val REVIEW_COMMITS_EXECUTE_SCOPE: String =
            """
            protected function execute(InputInterface ${'$'}input, OutputInterface ${'$'}output): int
            {
                ${'$'}io = new SymfonyStyle(${'$'}input, ${'$'}output);
                ${'$'}io->title('Reviewing Repository Commits');

                // Placeholder for actual review logic implementation
                ${'$'}io->text('Scanning repository history...');

                ${'$'}progressBar = ${'$'}io->createProgressBar();
                ${'$'}progressBar->start();

                for (${'$'}i = 0; ${'$'}i < 5; ${'$'}i++) {
                    usleep(200000); // Simulate processing time for each commit
                    ${'$'}progressBar->advance();
                }

                ${'$'}progressBar->finish();
                ${'$'}io->success('Done.');

                return Command::SUCCESS;
            }
            """.trimIndent()
    }
}

abstract class ModelProjectLookupEndToEndTestCase(
    private val profile: ModelE2eProfile,
) : BasePlatformTestCase() {

    protected val modelLabel: String
        get() = profile.label

    protected val promptStrings: LlmPromptStringSet
        get() = profile.promptStrings

    protected fun invokeAskAboutCodeAction(
        editor: Editor,
        selection: SelectionPrompt?,
        question: String,
    ) {
        val method = AskAboutSelectionAction::class.java.getDeclaredMethod(
            "askAboutCode",
            Project::class.java,
            Editor::class.java,
            SelectionPrompt::class.java,
            String::class.java,
        )
        method.isAccessible = true
        method.invoke(
            AskAboutSelectionAction(),
            project,
            editor,
            selection,
            question,
        )
    }

    protected fun waitForCompletedHistoryEntry(
        historyService: QuestionAnswerHistoryService,
    ): QuestionAnswerHistoryEntry {
        val deadline = System.currentTimeMillis() + E2E_TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            val entry = historyService.snapshot().singleOrNull()
            if (entry != null && entry.status != QuestionAnswerHistoryStatus.IN_PROGRESS) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                return entry
            }

            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(POLL_DELAY_MILLIS)
        }

        fail("Timed out waiting for $modelLabel ask action history entry to complete.")
        error("unreachable")
    }

    protected fun <T> withGemma4ProjectLookupSettings(block: () -> T): T {
        val settings = LlmSettingsState.instance
        val previousSettings = settings.state.copySettings()
        val projectSettings = project.service<LlmProjectSettingsState>()
        val previousProjectFileLookupEnabled = projectSettings.state.projectFileLookupEnabled
        val previousPromptStrings = LlmPromptStrings.setActive(promptStrings)

        return withE2eUserClarificationToolsDisabled {
            try {
                settings.loadState(
                    previousSettings.copySettings().apply {
                        baseUrl = configuredRuntimeValue(
                            propertyName = profile.baseUrlProperty,
                            environmentName = profile.baseUrlEnv,
                            commonPropertyName = ModelE2eProfiles.BASE_URL_PROPERTY,
                            commonEnvironmentName = ModelE2eProfiles.BASE_URL_ENV,
                        ) ?: profile.defaultBaseUrl
                        model = configuredRuntimeValue(
                            propertyName = profile.modelProperty,
                            environmentName = profile.modelEnv,
                            commonPropertyName = ModelE2eProfiles.MODEL_PROPERTY,
                            commonEnvironmentName = ModelE2eProfiles.MODEL_ENV,
                        ) ?: profile.defaultModel
                        questionAnswerPrompt = e2eAdditionalPrompt("")
                    },
                )
                projectSettings.state.projectFileLookupEnabled = true

                block()
            } finally {
                projectSettings.state.projectFileLookupEnabled = previousProjectFileLookupEnabled
                settings.loadState(previousSettings)
                LlmPromptStrings.setActive(previousPromptStrings)
            }
        }
    }

    protected fun <T> withGemma4CodeGenerationSettings(
        projectLookupEnabled: Boolean = false,
        codeGenerationPrompt: String = "",
        block: () -> T,
    ): T {
        val settings = LlmSettingsState.instance
        val previousSettings = settings.state.copySettings()
        val projectSettings = project.service<LlmProjectSettingsState>()
        val previousProjectFileLookupEnabled = projectSettings.state.projectFileLookupEnabled
        val previousPromptStrings = LlmPromptStrings.setActive(promptStrings)

        return withE2eUserClarificationToolsDisabled {
            try {
                settings.loadState(
                    previousSettings.copySettings().apply {
                        baseUrl = configuredRuntimeValue(
                            propertyName = profile.baseUrlProperty,
                            environmentName = profile.baseUrlEnv,
                            commonPropertyName = ModelE2eProfiles.BASE_URL_PROPERTY,
                            commonEnvironmentName = ModelE2eProfiles.BASE_URL_ENV,
                        ) ?: profile.defaultBaseUrl
                        model = configuredRuntimeValue(
                            propertyName = profile.modelProperty,
                            environmentName = profile.modelEnv,
                            commonPropertyName = ModelE2eProfiles.MODEL_PROPERTY,
                            commonEnvironmentName = ModelE2eProfiles.MODEL_ENV,
                        ) ?: profile.defaultModel
                        this.codeGenerationPrompt = e2eAdditionalPrompt(codeGenerationPrompt)
                    },
                )
                projectSettings.state.projectFileLookupEnabled = projectLookupEnabled

                block()
            } finally {
                projectSettings.state.projectFileLookupEnabled = previousProjectFileLookupEnabled
                settings.loadState(previousSettings)
                LlmPromptStrings.setActive(previousPromptStrings)
            }
        }
    }

    private fun <T> withE2eUserClarificationToolsDisabled(block: () -> T): T {
        val propertyName = OpenAiChatRequestBodies.USER_CLARIFICATION_TOOLS_ENABLED_PROPERTY
        val previousValue = System.getProperty(propertyName)
        System.setProperty(propertyName, "false")

        return try {
            block()
        } finally {
            if (previousValue == null) {
                System.clearProperty(propertyName)
            } else {
                System.setProperty(propertyName, previousValue)
            }
        }
    }

    private fun e2eAdditionalPrompt(prompt: String): String =
        listOf(E2E_USER_CLARIFICATION_DISABLED_INSTRUCTION, prompt.trim())
            .filter { it.isNotBlank() }
            .joinToString("\n")

    protected fun addRepositoryFile(projectRelativePath: String) {
        myFixture.addFileToProject(projectRelativePath, repositoryFileText(projectRelativePath))
    }

    protected fun generateGemma4CodeWithTimeout(
        prompt: String,
        filePath: String,
        fileText: String,
        insertionTarget: String,
    ): Gemma4CodeResult {
        val capture = CodeGenerationCapture()
        val indicator = EmptyProgressIndicator()
        val executor = Executors.newSingleThreadExecutor()
        val future = CompletableFuture.supplyAsync(
            {
                generateGemma4Code(
                    prompt = prompt,
                    filePath = filePath,
                    fileText = fileText,
                    insertionTarget = insertionTarget,
                    indicator = indicator,
                    clarificationAnswer = null,
                    capture = capture,
                )
            },
            executor,
        )

        return try {
            future.get(profile.generationTimeoutMillis, TimeUnit.MILLISECONDS)
        } catch (exception: TimeoutException) {
            indicator.cancel()
            fail(
                capture.partialDiagnostic(
                    "Timed out waiting for $modelLabel code generation after ${profile.generationTimeoutMillis}ms.",
                ),
            )
            error("unreachable")
        } catch (exception: Exception) {
            val root = exception.rootCause()
            fail(
                capture.partialDiagnostic(
                    """
                $modelLabel code generation failed.

                ${root::class.java.name}: ${root.message}

                ${root.stackTraceToString()}
                    """.trimIndent(),
                ),
            )
            error("unreachable")
        } finally {
            executor.shutdownNow()
        }
    }

    private fun generateGemma4Code(
        prompt: String,
        filePath: String,
        fileText: String,
        insertionTarget: String,
        indicator: ProgressIndicator,
        clarificationAnswer: String?,
        capture: CodeGenerationCapture,
    ): Gemma4CodeResult {
        val streamResult = project.service<LlmGenerationService>().streamCode(
            prompt = prompt,
            fileText = fileText,
            filePath = filePath,
            insertionTarget = insertionTarget,
            indicator = indicator,
            prefixContext = prefixContextForInsertionTarget(fileText, insertionTarget),
        ) { chunk ->
            chunk.content?.let {
                capture.appendCode(it)
            }
            chunk.reasoning?.let { capture.appendReasoning(it) }
            chunk.userClarificationRequest?.let { request ->
                capture.appendClarificationQuestion(request.question)
                if (clarificationAnswer == null) {
                    request.answer.completeExceptionally(
                        IllegalStateException("User clarification is disabled during model E2E tests."),
                    )
                } else {
                    request.answer.complete(clarificationAnswer)
                }
            }
            chunk.toolCallActivity?.transcriptText?.let {
                capture.appendToolActivity(it)
            }
        }

        return capture.result(
            rawResponse = streamResult.rawResponse,
            promptTranscript = streamResult.promptTranscript,
        )
    }

    private fun prefixContextForInsertionTarget(fileText: String, insertionTarget: String): String {
        val targetLine = insertionTarget.lines()
            .let { lines ->
                val markerIndex = lines.indexOfFirst { it.contains("Insert generated code on the next line") }
                if (markerIndex < 0) null else lines.drop(markerIndex + 1).firstOrNull { it.isNotBlank() }
            }
            ?: return fileText
        val targetOffset = fileText.indexOf(targetLine).takeIf { it >= 0 } ?: return fileText
        var lineEnd = targetOffset
        while (lineEnd < fileText.length && fileText[lineEnd] != '\n' && fileText[lineEnd] != '\r') {
            lineEnd++
        }

        return fileText.substring(0, lineEnd)
    }

    protected fun askGemma4(
        currentFilePath: String,
        question: String,
        targetText: String,
    ): Gemma4AskResult {
        val answer = StringBuilder()
        val toolActivity = StringBuilder()
        val eventLog = StringBuilder()
        var answerStarted = false
        val currentFileText = repositoryFileText(currentFilePath)

        val streamResult = project.service<LlmGenerationService>().streamAnswer(
            question = question,
            targetDescription = "$modelLabel project lookup e2e target",
            targetText = targetText,
            fileText = currentFileText,
            filePath = currentFilePath,
            indicator = EmptyProgressIndicator(),
        ) { chunk ->
            chunk.content?.let {
                if (!answerStarted) {
                    if (eventLog.isNotEmpty()) {
                        eventLog.append("\n\n")
                    }
                    eventLog.append("Event: answer-started")
                    answerStarted = true
                }
                answer.append(it)
            }
            chunk.toolCallActivity?.transcriptText?.let {
                if (toolActivity.isNotEmpty()) {
                    toolActivity.append("\n\n")
                }
                toolActivity.append(it)
                if (eventLog.isNotEmpty()) {
                    eventLog.append("\n\n")
                }
                eventLog.append("Event: tool-activity\n")
                eventLog.append(it)
            }
        }

        return Gemma4AskResult(
            answer = answer.toString(),
            toolActivity = toolActivity.toString(),
            rawResponse = streamResult.rawResponse,
            promptTranscript = streamResult.promptTranscript,
            eventLog = eventLog.toString(),
        )
    }

    protected fun assertToolRead(result: Gemma4AskResult, path: String) {
        assertTrue(
            result.diagnostic("Expected $modelLabel to call ${LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME} for $path."),
            result.toolActivity.contains("Tool call: ${LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME}") &&
                result.toolActivity.contains(path),
        )
    }

    private fun repositoryFileText(projectRelativePath: String): String =
        Files.readString(Path.of(System.getProperty("user.dir")).resolve(projectRelativePath))

    private fun LlmSettingsState.Settings.copySettings(): LlmSettingsState.Settings =
        LlmSettingsState.Settings().also { copy ->
            copy.baseUrl = baseUrl
            copy.model = model
            copy.automaticallyOpenAnswersWindow = automaticallyOpenAnswersWindow
            copy.codeGenerationPrompt = codeGenerationPrompt
            copy.questionAnswerPrompt = questionAnswerPrompt
        }

    protected data class Gemma4AskResult(
        val answer: String,
        val toolActivity: String,
        val rawResponse: String,
        val promptTranscript: String,
        val eventLog: String = "",
        val status: String = "",
    ) {
        val toolReadCount: Int
            get() = Regex("""Tool call: read_file_matching""").findAll(toolActivity).count()

        fun diagnostic(expectation: String): String =
            """
            $expectation

            Answer:
            $answer

            Tool activity:
            $toolActivity

            Prompt transcript:
            $promptTranscript

            Event log:
            $eventLog

            Raw response:
            $rawResponse
            """.trimIndent()
    }

    private class CodeGenerationCapture {
        private val code = StringBuilder()
        private val reasoning = StringBuilder()
        private val toolActivity = StringBuilder()
        private val eventLog = StringBuilder()
        private val clarificationQuestions = mutableListOf<String>()
        private var codeStarted = false

        @Synchronized
        fun appendCode(content: String) {
            if (!codeStarted) {
                appendEvent("Event: code-started")
                codeStarted = true
            }
            code.append(content)
        }

        @Synchronized
        fun appendReasoning(content: String) {
            reasoning.append(content)
        }

        @Synchronized
        fun appendClarificationQuestion(question: String) {
            clarificationQuestions += question
            appendEvent("Event: user-clarification-requested\n$question")
        }

        @Synchronized
        fun appendToolActivity(activity: String) {
            if (toolActivity.isNotEmpty()) {
                toolActivity.append("\n\n")
            }
            toolActivity.append(activity)
            appendEvent("Event: tool-activity\n$activity")
        }

        @Synchronized
        fun result(rawResponse: String, promptTranscript: String): Gemma4CodeResult =
            Gemma4CodeResult(
                code = MarkdownCodeFenceStripper.stripWrappingFence(code.toString()),
                reasoning = reasoning.toString(),
                toolActivity = toolActivity.toString(),
                rawResponse = rawResponse,
                promptTranscript = promptTranscript,
                eventLog = eventLog.toString(),
                clarificationQuestions = clarificationQuestions.toList(),
            )

        @Synchronized
        fun partialDiagnostic(expectation: String): String =
            result(rawResponse = "", promptTranscript = "").diagnostic(expectation)

        private fun appendEvent(event: String) {
            if (eventLog.isNotEmpty()) {
                eventLog.append("\n\n")
            }
            eventLog.append(event)
        }
    }

    protected data class Gemma4CodeResult(
        val code: String,
        val reasoning: String,
        val toolActivity: String,
        val rawResponse: String,
        val promptTranscript: String,
        val eventLog: String = "",
        val clarificationQuestions: List<String> = emptyList(),
    ) {
        fun diagnostic(expectation: String): String =
            """
            $expectation

            Generated code:
            $code

            Reasoning:
            $reasoning

            Tool activity:
            $toolActivity

            Clarification questions:
            ${clarificationQuestions.joinToString("\n")}

            Prompt transcript:
            $promptTranscript

            Event log:
            $eventLog

            Raw response:
            $rawResponse
            """.trimIndent()
    }

    protected fun QuestionAnswerHistoryEntry.toGemma4AskResult(): Gemma4AskResult =
        Gemma4AskResult(
            answer = answer,
            toolActivity = toolActivity,
            rawResponse = "",
            promptTranscript = promptTranscript,
            eventLog = "",
            status = status.name,
        )

    protected fun Throwable.rootCause(): Throwable =
        generateSequence(this) { it.cause }.last()

    protected val E2E_TIMEOUT_MILLIS: Long = 240_000L
    protected val MODEL_CALL_TIMEOUT_MILLIS: Long = 360_000L
    protected val POLL_DELAY_MILLIS: Long = 50L
    protected val E2E_USER_CLARIFICATION_DISABLED_INSTRUCTION: String =
        "E2E test mode: user clarification is disabled. Do not call a clarification tool and do not ask textual questions. Use visible and loaded project context only. If a remaining detail cannot be resolved from project context, choose the smallest reasonable implementation from visible names and produce the requested final output."
    protected val CURRENT_SERVICE_PATH: String =
        "src/main/kotlin/com/github/webesque/extensionllmintellij/llm/LlmGenerationService.kt"
    protected val SETTINGS_CONFIGURABLE_PATH: String =
        "src/main/kotlin/com/github/webesque/extensionllmintellij/settings/LlmSettingsConfigurable.kt"
    protected val SETTINGS_STATE_PATH: String =
        "src/main/kotlin/com/github/webesque/extensionllmintellij/settings/LlmSettingsState.kt"
    protected val CREDENTIALS_PATH: String =
        "src/main/kotlin/com/github/webesque/extensionllmintellij/settings/LlmCredentials.kt"
    protected val PROJECT_LOOKUP_SERVICE_PATH: String =
        "src/main/kotlin/com/github/webesque/extensionllmintellij/lookup/ProjectFileLookupService.kt"

    protected fun isEnabled(): Boolean {
        val explicitEnabled = configuredValue(profile.enabledProperty, profile.enabledEnv)
        if (explicitEnabled != null) {
            return explicitEnabled.equals("true", ignoreCase = true)
        }

        val commonEnabled = configuredValue(ModelE2eProfiles.ENABLED_PROPERTY, ModelE2eProfiles.ENABLED_ENV)
        if (commonEnabled != null) {
            return commonEnabled.equals("true", ignoreCase = true)
        }

        val activeProfile = configuredValue(
            ModelE2eProfiles.ACTIVE_PROFILE_PROPERTY,
            ModelE2eProfiles.ACTIVE_PROFILE_ENV,
        )
        return activeProfile?.let(profile::matches) == true
    }

    private fun configuredRuntimeValue(
        propertyName: String,
        environmentName: String,
        commonPropertyName: String,
        commonEnvironmentName: String,
    ): String? =
        configuredValue(propertyName, environmentName)
            ?: configuredValue(commonPropertyName, commonEnvironmentName)

    protected fun configuredValue(propertyName: String, environmentName: String): String? =
        System.getProperty(propertyName)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: System.getenv(environmentName)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
}
