package com.github.webesque.extensionllmintellij.llm

import java.util.concurrent.atomic.AtomicReference

interface LlmPromptStringSet {
    val UNKNOWN_VALUE: String
    val DEFAULT_CODE_GENERATION_SYSTEM_PROMPT: String
    val DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT: String
    val DEFAULT_SELECTION_QUESTION: String
    val DEFAULT_CONTEXT_QUESTION: String
    val DEFAULT_SELECTION_REPLACEMENT_PROMPT: String
    val SELECTED_TEXT_CODE_TARGET_DESCRIPTION: String
    val ENTIRE_FILE_TARGET_DESCRIPTION: String
    val ASK_USER_CLARIFICATION_TOOL_NAME: String
    val ASK_USER_CLARIFICATION_TOOL_DESCRIPTION: String
    val ASK_USER_CLARIFICATION_QUESTION_PARAMETER_DESCRIPTION: String
    val ASK_USER_CLARIFICATION_ARGUMENTS_ERROR: String
    val USER_CLARIFICATION_TOOL_LIMIT_REACHED_ERROR: String
    val READ_FILE_MATCHING_TOOL_NAME: String
    val READ_FILE_MATCHING_TOOL_DESCRIPTION: String
    val READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION: String
    val PROJECT_FILE_PATH_BLANK_ERROR: String
    val PROJECT_FILE_PATH_OUTSIDE_PROJECT_ERROR: String
    val PROJECT_CONTENT_ROOT_UNAVAILABLE_ERROR: String
    val PROJECT_FILE_PATH_AMBIGUOUS_ERROR: String
    val PROJECT_FILE_NOT_FOUND_ERROR: String
    val PROJECT_FILE_PATH_MUST_STAY_INSIDE_PROJECT_ERROR: String
    val PROJECT_LOOKUP_DIRECTORY_ERROR: String
    val PROJECT_LOOKUP_NOT_READABLE_TEXT_FILE_ERROR: String
    val PROJECT_LOOKUP_TOOLS_NOT_ENABLED_ERROR: String
    val READ_FILE_MATCHING_ARGUMENTS_ERROR: String
    val PROJECT_LOOKUP_CONTINUATION_PROMPT: String

    fun questionAnswerUserPrompt(request: LlmAnswerRequest): String
    fun codeGenerationUserPrompt(request: LlmGenerationRequest): String
    fun codeGenerationInsertionTarget(targetLine: String, closestScopeText: String?): String
    fun selectedReplacementInsertionTarget(selectedText: String): String
    fun projectLookupContextUserPrompt(lookupContext: String, originalUserPrompt: String): String
    fun additionalProjectLookupInstruction(content: String): String
    fun genericProjectLookupResult(index: Int, toolName: String, arguments: String, resultContent: String): String
    fun readFileMatchingErrorResult(index: Int, path: String, error: String): String
    fun readFileMatchingLoadedFile(path: String, fileContent: String, truncated: Boolean): String
    fun promptTranscriptRound(round: Int, systemPrompt: String, userPrompt: String): String
    fun unsupportedToolError(toolName: String): String
    fun projectLookupFailedError(detail: String): String
}

object LlmPromptStrings : LlmPromptStringSet {
    private val activeStrings = AtomicReference<LlmPromptStringSet>(GenericLlmPromptStrings)

    val active: LlmPromptStringSet
        get() = activeStrings.get()

    fun setActive(promptStrings: LlmPromptStringSet): LlmPromptStringSet =
        activeStrings.getAndSet(promptStrings)

    inline fun <T> withActive(promptStrings: LlmPromptStringSet, block: () -> T): T {
        val previous = setActive(promptStrings)
        return try {
            block()
        } finally {
            setActive(previous)
        }
    }

    override val UNKNOWN_VALUE: String
        get() = active.UNKNOWN_VALUE
    override val DEFAULT_CODE_GENERATION_SYSTEM_PROMPT: String
        get() = active.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT
    override val DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT: String
        get() = active.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT
    override val DEFAULT_SELECTION_QUESTION: String
        get() = active.DEFAULT_SELECTION_QUESTION
    override val DEFAULT_CONTEXT_QUESTION: String
        get() = active.DEFAULT_CONTEXT_QUESTION
    override val DEFAULT_SELECTION_REPLACEMENT_PROMPT: String
        get() = active.DEFAULT_SELECTION_REPLACEMENT_PROMPT
    override val SELECTED_TEXT_CODE_TARGET_DESCRIPTION: String
        get() = active.SELECTED_TEXT_CODE_TARGET_DESCRIPTION
    override val ENTIRE_FILE_TARGET_DESCRIPTION: String
        get() = active.ENTIRE_FILE_TARGET_DESCRIPTION
    override val ASK_USER_CLARIFICATION_TOOL_NAME: String
        get() = active.ASK_USER_CLARIFICATION_TOOL_NAME
    override val ASK_USER_CLARIFICATION_TOOL_DESCRIPTION: String
        get() = active.ASK_USER_CLARIFICATION_TOOL_DESCRIPTION
    override val ASK_USER_CLARIFICATION_QUESTION_PARAMETER_DESCRIPTION: String
        get() = active.ASK_USER_CLARIFICATION_QUESTION_PARAMETER_DESCRIPTION
    override val ASK_USER_CLARIFICATION_ARGUMENTS_ERROR: String
        get() = active.ASK_USER_CLARIFICATION_ARGUMENTS_ERROR
    override val USER_CLARIFICATION_TOOL_LIMIT_REACHED_ERROR: String
        get() = active.USER_CLARIFICATION_TOOL_LIMIT_REACHED_ERROR
    override val READ_FILE_MATCHING_TOOL_NAME: String
        get() = active.READ_FILE_MATCHING_TOOL_NAME
    override val READ_FILE_MATCHING_TOOL_DESCRIPTION: String
        get() = active.READ_FILE_MATCHING_TOOL_DESCRIPTION
    override val READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION: String
        get() = active.READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION
    override val PROJECT_FILE_PATH_BLANK_ERROR: String
        get() = active.PROJECT_FILE_PATH_BLANK_ERROR
    override val PROJECT_FILE_PATH_OUTSIDE_PROJECT_ERROR: String
        get() = active.PROJECT_FILE_PATH_OUTSIDE_PROJECT_ERROR
    override val PROJECT_CONTENT_ROOT_UNAVAILABLE_ERROR: String
        get() = active.PROJECT_CONTENT_ROOT_UNAVAILABLE_ERROR
    override val PROJECT_FILE_PATH_AMBIGUOUS_ERROR: String
        get() = active.PROJECT_FILE_PATH_AMBIGUOUS_ERROR
    override val PROJECT_FILE_NOT_FOUND_ERROR: String
        get() = active.PROJECT_FILE_NOT_FOUND_ERROR
    override val PROJECT_FILE_PATH_MUST_STAY_INSIDE_PROJECT_ERROR: String
        get() = active.PROJECT_FILE_PATH_MUST_STAY_INSIDE_PROJECT_ERROR
    override val PROJECT_LOOKUP_DIRECTORY_ERROR: String
        get() = active.PROJECT_LOOKUP_DIRECTORY_ERROR
    override val PROJECT_LOOKUP_NOT_READABLE_TEXT_FILE_ERROR: String
        get() = active.PROJECT_LOOKUP_NOT_READABLE_TEXT_FILE_ERROR
    override val PROJECT_LOOKUP_TOOLS_NOT_ENABLED_ERROR: String
        get() = active.PROJECT_LOOKUP_TOOLS_NOT_ENABLED_ERROR
    override val READ_FILE_MATCHING_ARGUMENTS_ERROR: String
        get() = active.READ_FILE_MATCHING_ARGUMENTS_ERROR
    override val PROJECT_LOOKUP_CONTINUATION_PROMPT: String
        get() = active.PROJECT_LOOKUP_CONTINUATION_PROMPT

    override fun questionAnswerUserPrompt(request: LlmAnswerRequest): String =
        active.questionAnswerUserPrompt(request)

    override fun codeGenerationUserPrompt(request: LlmGenerationRequest): String =
        active.codeGenerationUserPrompt(request)

    override fun codeGenerationInsertionTarget(targetLine: String, closestScopeText: String?): String =
        active.codeGenerationInsertionTarget(targetLine, closestScopeText)

    override fun selectedReplacementInsertionTarget(selectedText: String): String =
        active.selectedReplacementInsertionTarget(selectedText)

    override fun projectLookupContextUserPrompt(lookupContext: String, originalUserPrompt: String): String =
        active.projectLookupContextUserPrompt(lookupContext, originalUserPrompt)

    override fun additionalProjectLookupInstruction(content: String): String =
        active.additionalProjectLookupInstruction(content)

    override fun genericProjectLookupResult(
        index: Int,
        toolName: String,
        arguments: String,
        resultContent: String,
    ): String =
        active.genericProjectLookupResult(index, toolName, arguments, resultContent)

    override fun readFileMatchingErrorResult(index: Int, path: String, error: String): String =
        active.readFileMatchingErrorResult(index, path, error)

    override fun readFileMatchingLoadedFile(path: String, fileContent: String, truncated: Boolean): String =
        active.readFileMatchingLoadedFile(path, fileContent, truncated)

    override fun promptTranscriptRound(round: Int, systemPrompt: String, userPrompt: String): String =
        active.promptTranscriptRound(round, systemPrompt, userPrompt)

    override fun unsupportedToolError(toolName: String): String =
        active.unsupportedToolError(toolName)

    override fun projectLookupFailedError(detail: String): String =
        active.projectLookupFailedError(detail)
}

object GenericLlmPromptStrings : LlmPromptStringSet {
    override val UNKNOWN_VALUE: String = "(unknown)"
    override val ASK_USER_CLARIFICATION_TOOL_NAME: String = "ask_user_clarification"
    override val READ_FILE_MATCHING_TOOL_NAME: String = "read_file_matching"

    override val DEFAULT_CODE_GENERATION_SYSTEM_PROMPT: String =
        """
        You will be given context for generating code at an IDE-selected insertion point. Return only the local code snippet for that location. Do not include markdown fences, commentary, patches, whole files, or unchanged surrounding code.
        Stay inside the current scope and do not close or reopen surrounding declarations. Return snippet-rooted code; preserve relative indentation inside the snippet.
        Carry requested behavior in code, not comments or prose. Preserve requested timing such as lazy, delayed, streamed, or on-demand values.

        If project file lookup is available, use it before generating code only for missing project-owned facts that directly affect the snippet, such as exact identifiers, constants, helper signatures, data shapes, config, literals, event
        names, or payload fields. Do not use it for background details that are not needed for the generated code. Do not reread already-loaded files.

        Ask the user concise clarifications only when a required choice or requirement cannot be resolved from visible context or project files.
        When enough information is available, stop using tools and return code only.
        """.trimIndent()

    override val DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT: String =
        """
        You answer questions about code in an IDE. You may be given only one open file or selected code, not the whole project.

        Use visible context first. If project file lookup is available, use it before answering only for missing project-owned facts needed for an exact answer, such as referenced symbols, settings, storage, credential helpers, workflows, constants, metadata, literals, or implementation details.

        Infer files from imports, referenced symbols, visible paths, filenames, dependencies, and package or file conventions. If the answer needs facts from multiple files, read each directly relevant file. Do not reread already-loaded files.

        Ask the user concise clarifications only when a required choice or requirement cannot be resolved from visible context or project files.

        When enough information is available, stop using tools and answer directly. Preserve the requested answer format, exact identifiers, and literal values.
        """.trimIndent()

    override val DEFAULT_SELECTION_QUESTION: String = "Explain the selected code."
    override val DEFAULT_CONTEXT_QUESTION: String = "Explain this file."
    override val DEFAULT_SELECTION_REPLACEMENT_PROMPT: String =
        "Replace the selected code with a fitting implementation."

    override val SELECTED_TEXT_CODE_TARGET_DESCRIPTION: String = "Selected text/code"
    override val ENTIRE_FILE_TARGET_DESCRIPTION: String = "Entire file"

    override val ASK_USER_CLARIFICATION_TOOL_DESCRIPTION: String =
        "Ask the IDE user a concise clarifying question when the current context and available tools cannot resolve an ambiguity or missing requirement that would materially change the answer or generated code. Ask one question per tool call; use another call only if a separate required choice remains after the answer. Use this instead of guessing about user intent, preferences, external requirements, or choices that are not present in the project context. Do not use it for project details that can be resolved from visible context or available project files."
    override val ASK_USER_CLARIFICATION_QUESTION_PARAMETER_DESCRIPTION: String =
        "One concise question for the IDE user. Ask for the specific missing decision, requirement, or preference needed to continue."

    override val READ_FILE_MATCHING_TOOL_DESCRIPTION: String =
        "Read one project text file by relative path, suffix, filename, or inferred symbol path. Infer paths from visible references and project conventions. If candidates are returned, retry with the best concrete path. Do not reread loaded paths."
    override val READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION: String =
        "Project-relative file path, filename, or suffix to read. Use exact paths shown in imports, dependency references, text, or the user request when available; otherwise use the referenced symbol name plus the likely file extension."

    override val PROJECT_FILE_PATH_BLANK_ERROR: String = "File path is blank."
    override val PROJECT_FILE_PATH_OUTSIDE_PROJECT_ERROR: String =
        "File path must be project-relative and stay inside the project."
    override val PROJECT_CONTENT_ROOT_UNAVAILABLE_ERROR: String = "Project content root is not available."
    override val PROJECT_FILE_PATH_AMBIGUOUS_ERROR: String =
        "File path is ambiguous. Retry with one of the candidate project-relative paths."
    override val PROJECT_FILE_NOT_FOUND_ERROR: String = "File was not found in the project."
    override val PROJECT_FILE_PATH_MUST_STAY_INSIDE_PROJECT_ERROR: String =
        "File path must stay inside the project."
    override val PROJECT_LOOKUP_DIRECTORY_ERROR: String = "Path points to a directory, not a file."
    override val PROJECT_LOOKUP_NOT_READABLE_TEXT_FILE_ERROR: String =
        "File is not a readable text file in project content."

    override val PROJECT_LOOKUP_TOOLS_NOT_ENABLED_ERROR: String = "Project lookup tools are not enabled."
    override val ASK_USER_CLARIFICATION_ARGUMENTS_ERROR: String =
        "Tool arguments must be JSON with a non-empty question string."
    override val USER_CLARIFICATION_TOOL_LIMIT_REACHED_ERROR: String = "User clarification tool limit reached."
    override val READ_FILE_MATCHING_ARGUMENTS_ERROR: String =
        "Tool arguments must be JSON with a non-empty path string."
    override val PROJECT_LOOKUP_CONTINUATION_PROMPT: String =
        "You stopped after project lookup without final content. Do not reread loaded paths. If one directly relevant project detail is still missing, look it up. Otherwise complete the original request now."

    override fun questionAnswerUserPrompt(request: LlmAnswerRequest): String =
        """
        User question:
        ${request.question}

        Project-relative file path:
        ${request.filePath ?: UNKNOWN_VALUE}

        Open file content:
        ${request.fileText}

        Question target:
        ${request.targetDescription}

        Target text/code:
        ${answerTargetText(request)}
        """.trimIndent()

    override fun codeGenerationUserPrompt(request: LlmGenerationRequest): String =
        """
        <task>
        ${request.prompt}
        </task>

        <project_relative_file_path>
        ${request.filePath ?: UNKNOWN_VALUE}
        </project_relative_file_path>

        <prefix_context_ending_at_cursor_line>
        ${request.prefixContext}
        </prefix_context_ending_at_cursor_line>

        <cursor_line>
        ${request.insertionTarget}
        </cursor_line>

        ${projectLookupGuidance(request)}

        <insertion_point>
        The prefix context ends at the cursor line. Insert after that line.
        Return only the new code for this insertion point; do not include the cursor line.
        </insertion_point>
        """.trimIndent()

    override fun codeGenerationInsertionTarget(targetLine: String, closestScopeText: String?): String =
        buildString {
            appendLine("Cursor line. Insert generated code on the next line after this existing line:")
            appendLine(targetLine)
            appendLine()
            appendLine("Return only the new code for that insertion point.")
            val scopeThroughTarget = closestScopeText?.let { textThroughLine(it, targetLine) }
            if (scopeThroughTarget != null) {
                appendLine()
                appendLine("Closest enclosing code scope prefix through the target line:")
                append(scopeThroughTarget.trimEnd())
            }
        }.trimEnd()

    override fun selectedReplacementInsertionTarget(selectedText: String): String =
        """
        Replace exactly the selected range below. Return replacement code only.
        Do not include unchanged surrounding code, markdown prose, or a patch.
        Preserve indentation relative to the surrounding file.

        Selected code to replace:
        $selectedText
        """.trimIndent()

    override fun projectLookupContextUserPrompt(lookupContext: String, originalUserPrompt: String): String =
        """
        Context gathered by tools:
        $lookupContext

        Original user request:
        $originalUserPrompt

        Continue the original request using the gathered context above.
        """.trimIndent()

    override fun additionalProjectLookupInstruction(content: String): String =
        "Additional instruction:\n$content"

    override fun genericProjectLookupResult(index: Int, toolName: String, arguments: String, resultContent: String): String =
        """
        Tool result $index from $toolName:
        Arguments:
        ${arguments.ifBlank { "{}" }}
        Result:
        $resultContent
        """.trimIndent()

    override fun readFileMatchingErrorResult(index: Int, path: String, error: String): String =
        """
        Project lookup result $index from $READ_FILE_MATCHING_TOOL_NAME:
        Path: $path
        Error: $error
        """.trimIndent()

    override fun readFileMatchingLoadedFile(path: String, fileContent: String, truncated: Boolean): String {
        val truncatedText = if (truncated) " (truncated)" else ""
        return """
            Project file loaded by $READ_FILE_MATCHING_TOOL_NAME$truncatedText:
            Path: $path
            --- Begin file: $path ---
            $fileContent
            --- End file: $path ---
        """.trimIndent()
    }

    override fun promptTranscriptRound(round: Int, systemPrompt: String, userPrompt: String): String =
        buildString {
            appendLine("Chat round $round")
            appendLine()
            appendLine("System prompt:")
            appendLine(systemPrompt)
            appendLine()
            appendLine("User prompt:")
            append(userPrompt)
        }

    override fun unsupportedToolError(toolName: String): String =
        "Unsupported tool: $toolName"

    override fun projectLookupFailedError(detail: String): String =
        "Project lookup failed: $detail"

    private fun answerTargetText(request: LlmAnswerRequest): String =
        if (request.targetText == request.fileText) {
            "(same as current open file content above)"
        } else {
            request.targetText
        }

    private fun projectLookupGuidance(request: LlmGenerationRequest): String {
        if (request.projectLookupTools == null) {
            return ""
        }

        return """
        <project_lookup_guidance>
        Project context tools are enabled for this request. Treat project-specific symbols, constants, helper APIs, config, templates, data shapes, and behavior as facts to ground before relying on them in generated code.
        Use imports, referenced symbols, visible dependency references, file names, and referenced paths as clues for the surrounding project context.
        Prefer gathering a small amount of relevant project context over guessing member names, literal values, payload fields, or helper signatures. When the requested snippet depends on multiple project-owned concepts, ground each one that affects the code.
        Treat context gathering as a complete phase before final code. Do not stop after the first useful context item if another project-owned concept from the task or visible dependency references is still needed by the snippet.
        The generation contract is for the final text; it does not require immediate code before project context is grounded.
        Context quality gate: final code should only use project-owned values, types, helpers, and members that are visible in the prefix or loaded project context. A plausible naming convention is not enough for a project API. If this gate has not passed, the better next step is more project context, not final code.
        Once the needed context is loaded, stop calling tools and generate the snippet. Do not call $READ_FILE_MATCHING_TOOL_NAME again for paths already loaded in the conversation.
        </project_lookup_guidance>
        """.trimIndent()
    }

    private fun textThroughLine(text: String, targetLine: String): String? {
        val lines = text.lines()
        val targetIndex = lines.indexOfFirst { line ->
            line.trimEnd() == targetLine.trimEnd()
        }
        if (targetIndex < 0) {
            return null
        }

        return lines.take(targetIndex + 1).joinToString("\n")
    }
}
