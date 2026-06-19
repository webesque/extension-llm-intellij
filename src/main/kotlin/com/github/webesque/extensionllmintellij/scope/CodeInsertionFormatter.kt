package com.github.webesque.extensionllmintellij.scope

data class StreamingCodeInsertionPlan(
    val offset: Int,
    val firstLinePrefix: String,
    val linePrefix: String,
    val closingIndent: String,
    val lineSeparator: String,
    val closesOnOwnLine: Boolean,
)

class StreamingCodeInsertionFormatter(private val plan: StreamingCodeInsertionPlan) {

    var hasEmittedContent: Boolean = false
        private set

    private var pendingLinePrefix: Boolean = true

    fun append(chunk: String): String {
        val normalizedChunk = chunk
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val output = StringBuilder()

        for (char in normalizedChunk) {
            if (!hasEmittedContent && pendingLinePrefix && (char == '\n' || char == ' ' || char == '\t')) {
                continue
            }

            if (char == '\n') {
                if (hasEmittedContent) {
                    output.append(plan.lineSeparator)
                    pendingLinePrefix = true
                }
                continue
            }

            if (pendingLinePrefix) {
                output.append(if (hasEmittedContent) plan.linePrefix else plan.firstLinePrefix)
                pendingLinePrefix = false
                hasEmittedContent = true
            }

            output.append(char)
        }

        return output.toString()
    }

    fun finish(): String {
        if (!hasEmittedContent) {
            return ""
        }

        return if (plan.closesOnOwnLine) {
            if (pendingLinePrefix) "" else plan.lineSeparator
        } else {
            if (pendingLinePrefix) plan.closingIndent else plan.lineSeparator + plan.closingIndent
        }
    }
}

class StreamingTextBuffer(
    private val maxBufferedChars: Int = 256,
    private val flushIntervalMillis: Long = 100,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {

    private val buffer = StringBuilder()
    private var lastFlushMillis = clockMillis()
    private var disposed = false

    fun append(text: String): String {
        if (disposed || text.isEmpty()) {
            return ""
        }

        buffer.append(text)
        val now = clockMillis()
        return if (shouldFlush(text, now)) {
            drain(now)
        } else {
            ""
        }
    }

    fun flush(): String =
        if (disposed) "" else drain(clockMillis())

    fun dispose() {
        disposed = true
        buffer.clear()
    }

    private fun shouldFlush(text: String, now: Long): Boolean =
        text.contains('\n') ||
            buffer.length >= maxBufferedChars ||
            now - lastFlushMillis >= flushIntervalMillis

    private fun drain(now: Long): String {
        if (buffer.isEmpty()) {
            return ""
        }

        val text = buffer.toString()
        buffer.clear()
        lastFlushMillis = now
        return text
    }
}

object StreamingCodeInsertionPlanner {

    fun plan(documentText: CharSequence, scope: CodeScope): StreamingCodeInsertionPlan {
        if (scope.insertionMode == ScopeInsertionMode.AfterScopeLine) {
            return planAfterScopeLine(documentText, scope)
        }

        val lineSeparator = detectLineSeparator(documentText)
        val closeBoundaryOffset = scope.closingBoundaryOffset.coerceIn(0, documentText.length)
        val closeLineStart = lineStartOffset(documentText, closeBoundaryOffset)
        val closesOnOwnLine = documentText.subSequence(closeLineStart, closeBoundaryOffset).isHorizontalWhitespace()
        val closingIndent = if (closesOnOwnLine) {
            documentText.subSequence(closeLineStart, closeBoundaryOffset).toString()
        } else {
            lineIndentAt(documentText, scope.startOffset)
        }
        val bodyIndent = existingBodyIndent(documentText, scope) ?: closingIndent + "    "
        val firstLinePrefix = if (closesOnOwnLine && scope.insertionOffset == closeLineStart) {
            bodyIndent
        } else {
            lineSeparator + bodyIndent
        }

        return StreamingCodeInsertionPlan(
            offset = scope.insertionOffset,
            firstLinePrefix = firstLinePrefix,
            linePrefix = bodyIndent,
            closingIndent = closingIndent,
            lineSeparator = lineSeparator,
            closesOnOwnLine = closesOnOwnLine,
        )
    }

    fun planAfterLine(documentText: CharSequence, offset: Int): StreamingCodeInsertionPlan {
        val insertionOffset = afterLineOffset(documentText, offset.coerceIn(0, documentText.length))
        val lineStart = lineStartOffset(documentText, offset.coerceIn(0, documentText.length))
        val lineIndent = lineIndentAt(documentText, lineStart)
        val lineSeparator = detectLineSeparator(documentText)
        val needsLeadingLineSeparator = insertionOffset > 0 && !documentText.endsWithLineSeparatorBefore(insertionOffset)
        val firstLinePrefix = if (needsLeadingLineSeparator) {
            lineSeparator + lineIndent
        } else {
            lineIndent
        }

        return StreamingCodeInsertionPlan(
            offset = insertionOffset,
            firstLinePrefix = firstLinePrefix,
            linePrefix = lineIndent,
            closingIndent = "",
            lineSeparator = lineSeparator,
            closesOnOwnLine = true,
        )
    }

    private fun planAfterScopeLine(documentText: CharSequence, scope: CodeScope): StreamingCodeInsertionPlan {
        val safeOffset = scope.insertionOffset.coerceIn(0, documentText.length)
        val lineOffset = (safeOffset - 1).coerceAtLeast(scope.startOffset.coerceIn(0, documentText.length))
        val insertionOffset = afterLineOffset(documentText, lineOffset)
        val lineIndent = lineIndentAt(documentText, lineOffset)
        val lineSeparator = detectLineSeparator(documentText)
        val needsLeadingLineSeparator = insertionOffset > 0 && !documentText.endsWithLineSeparatorBefore(insertionOffset)
        val firstLinePrefix = if (needsLeadingLineSeparator) {
            lineSeparator + lineIndent
        } else {
            lineIndent
        }

        return StreamingCodeInsertionPlan(
            offset = insertionOffset,
            firstLinePrefix = firstLinePrefix,
            linePrefix = lineIndent,
            closingIndent = "",
            lineSeparator = lineSeparator,
            closesOnOwnLine = true,
        )
    }

    fun planReplacement(documentText: CharSequence, startOffset: Int, endOffset: Int): StreamingCodeInsertionPlan {
        val safeStartOffset = startOffset.coerceIn(0, documentText.length)
        val safeEndOffset = endOffset.coerceIn(safeStartOffset, documentText.length)
        val selectedText = documentText.subSequence(safeStartOffset, safeEndOffset)
        val lineStart = lineStartOffset(documentText, safeStartOffset)
        val textBeforeSelectionOnLine = documentText.subSequence(lineStart, safeStartOffset).toString()
        val selectionStartsAtLineStart = safeStartOffset == lineStart
        val linePrefix = if (selectionStartsAtLineStart) {
            selectedText.takeWhile { it == ' ' || it == '\t' }.toString()
        } else if (textBeforeSelectionOnLine.isHorizontalWhitespace()) {
            textBeforeSelectionOnLine
        } else {
            ""
        }
        val firstLinePrefix = if (selectionStartsAtLineStart) linePrefix else ""

        return StreamingCodeInsertionPlan(
            offset = safeStartOffset,
            firstLinePrefix = firstLinePrefix,
            linePrefix = linePrefix,
            closingIndent = "",
            lineSeparator = detectLineSeparator(documentText),
            closesOnOwnLine = true,
        )
    }

    private fun existingBodyIndent(text: CharSequence, scope: CodeScope): String? {
        var lineStart = nextLineStartOffset(text, scope.startOffset) ?: return null
        val bodyEndOffset = if (scope.insertionMode == ScopeInsertionMode.BeforeClosingBoundary) {
            scope.closingBoundaryOffset
        } else {
            scope.endOffset
        }.coerceIn(0, text.length)

        while (lineStart < bodyEndOffset) {
            val lineEnd = lineEndOffset(text, lineStart)
            if (lineEnd > bodyEndOffset) {
                return null
            }

            val line = text.subSequence(lineStart, lineEnd)
            if (line.isNotBlank()) {
                return line.takeWhile { it == ' ' || it == '\t' }.toString()
            }

            lineStart = nextLineStartOffset(text, lineEnd) ?: return null
        }

        return null
    }

    private fun detectLineSeparator(text: CharSequence): String =
        if (text.contains("\r\n")) "\r\n" else "\n"

    private fun lineIndentAt(text: CharSequence, offset: Int): String {
        val lineStart = lineStartOffset(text, offset)
        val lineEnd = lineEndOffset(text, lineStart)
        return text
            .subSequence(lineStart, lineEnd)
            .takeWhile { it == ' ' || it == '\t' }
            .toString()
    }

    private fun lineStartOffset(text: CharSequence, offset: Int): Int {
        var index = (offset - 1).coerceAtMost(text.length - 1)
        while (index >= 0) {
            if (text[index] == '\n') {
                return index + 1
            }
            index--
        }
        return 0
    }

    private fun lineEndOffset(text: CharSequence, offset: Int): Int {
        var index = offset
        while (index < text.length && text[index] != '\n' && text[index] != '\r') {
            index++
        }
        return index
    }

    private fun afterLineOffset(text: CharSequence, offset: Int): Int {
        val lineEnd = lineEndOffset(text, offset)
        if (lineEnd >= text.length) {
            return text.length
        }

        return if (text[lineEnd] == '\r' && text.getOrNull(lineEnd + 1) == '\n') {
            lineEnd + 2
        } else {
            lineEnd + 1
        }
    }

    private fun nextLineStartOffset(text: CharSequence, offset: Int): Int? {
        var index = offset
        while (index < text.length) {
            if (text[index] == '\n') {
                return index + 1
            }
            index++
        }
        return null
    }

    private fun CharSequence.isHorizontalWhitespace(): Boolean =
        all { it == ' ' || it == '\t' }

    private fun CharSequence.endsWithLineSeparatorBefore(offset: Int): Boolean =
        offset > 0 && (this[offset - 1] == '\n' || this[offset - 1] == '\r')
}
