package com.github.webesque.extensionllmintellij.scope

class StreamingMarkdownCodeFenceFilter {

    private val prefixBuffer = StringBuilder()
    private val tailBuffer = StringBuilder()
    private var prefixResolved = false
    private var fenced = false
    private var fenceChar = '`'

    fun append(chunk: String): String {
        if (chunk.isEmpty()) {
            return ""
        }

        if (!prefixResolved) {
            prefixBuffer.append(chunk)
            val prefix = resolvePrefix(prefixBuffer.toString())
            if (!prefix.resolved) {
                return ""
            }

            prefixResolved = true
            fenced = prefix.fenced
            prefix.fenceChar?.let { fenceChar = it }
            prefixBuffer.clear()
            return appendAfterPrefix(prefix.remaining)
        }

        return appendAfterPrefix(chunk)
    }

    fun finish(): String {
        if (!prefixResolved) {
            prefixResolved = true
            val remaining = MarkdownCodeFenceStripper.stripWrappingFence(prefixBuffer.toString())
            prefixBuffer.clear()
            return remaining
        }

        if (!fenced) {
            return ""
        }

        val remaining = tailBuffer.toString()
        tailBuffer.clear()
        return if (isClosingFenceLine(remaining, fenceChar)) "" else remaining
    }

    private fun appendAfterPrefix(text: String): String {
        if (text.isEmpty()) {
            return ""
        }
        if (!fenced) {
            return text
        }

        tailBuffer.append(text)
        return drainStableFencedText()
    }

    private fun drainStableFencedText(): String {
        val keepStart = lastLineStartToKeep(tailBuffer)
        if (keepStart <= 0) {
            return ""
        }

        val output = tailBuffer.substring(0, keepStart)
        tailBuffer.delete(0, keepStart)
        return output
    }

    private fun resolvePrefix(text: String): PrefixResolution {
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) {
            return PrefixResolution(resolved = false)
        }

        val first = text[start]
        if (first != '`' && first != '~') {
            return PrefixResolution(resolved = true, fenced = false, remaining = text)
        }

        var fenceLength = 0
        while (start + fenceLength < text.length && text[start + fenceLength] == first) {
            fenceLength++
        }

        if (fenceLength < MIN_FENCE_LENGTH) {
            return if (start + fenceLength == text.length) {
                PrefixResolution(resolved = false)
            } else {
                PrefixResolution(resolved = true, fenced = false, remaining = text)
            }
        }

        val lineEnd = text.indexOf('\n', start)
        if (lineEnd < 0) {
            return PrefixResolution(resolved = false)
        }

        return PrefixResolution(
            resolved = true,
            fenced = true,
            fenceChar = first,
            remaining = text.substring(lineEnd + 1),
        )
    }

    private fun lastLineStartToKeep(text: CharSequence): Int {
        if (text.isEmpty()) {
            return 0
        }

        var searchEnd = text.length - 1
        if (text[searchEnd] == '\n') {
            searchEnd--
        }
        if (searchEnd < 0) {
            return 0
        }

        val previousLineBreak = text.lastIndexOf('\n', searchEnd)
        return if (previousLineBreak < 0) 0 else previousLineBreak + 1
    }

    private data class PrefixResolution(
        val resolved: Boolean,
        val fenced: Boolean = false,
        val fenceChar: Char? = null,
        val remaining: String = "",
    )

    private companion object {
        const val MIN_FENCE_LENGTH = 3
    }
}

object MarkdownCodeFenceStripper {

    fun stripWrappingFence(text: String): String {
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) {
            return ""
        }

        val fenceChar = text[start]
        if (fenceChar != '`' && fenceChar != '~') {
            return text
        }

        var fenceLength = 0
        while (start + fenceLength < text.length && text[start + fenceLength] == fenceChar) {
            fenceLength++
        }
        if (fenceLength < MIN_FENCE_LENGTH) {
            return text
        }

        val openingLineEnd = text.indexOf('\n', start)
        if (openingLineEnd < 0) {
            return text
        }

        val body = text.substring(openingLineEnd + 1)
        val trimmedBody = body.trimEnd()
        val closingLineStart = trimmedBody.lastIndexOf('\n') + 1
        val closingLine = trimmedBody.substring(closingLineStart)
        return if (isClosingFenceLine(closingLine, fenceChar)) {
            body.substring(0, closingLineStart)
        } else {
            body
        }
    }

    private const val MIN_FENCE_LENGTH = 3
}

private fun isClosingFenceLine(text: String, fenceChar: Char): Boolean {
    val trimmed = text.trim()
    return trimmed.length >= 3 && trimmed.all { it == fenceChar }
}
