package com.github.webesque.extensionllmintellij.actions

import com.github.webesque.extensionllmintellij.scope.CodeScope
import com.github.webesque.extensionllmintellij.scope.ScopeInsertionMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationInsertionTargetTest {

    @Test
    fun `describes prompt-time cursor line as insertion target and scope as context only`() {
        val text = """
            fun run() {
                val value = 1
                println(value)
            }
        """.trimIndent()
        val closeOffset = text.lastIndexOf("}")
        val scope = CodeScope(
            startOffset = text.indexOf("fun run"),
            endOffset = text.length,
            insertionOffset = closeOffset,
            insertionMode = ScopeInsertionMode.BeforeClosingBoundary,
            closingBoundaryOffset = closeOffset,
        )

        val targetText = codeGenerationInsertionTargetText(
            documentText = text,
            offset = text.indexOf("val value"),
            scope = scope,
        )

        assertTrue(targetText.startsWith("Cursor line. Insert generated code on the next line after this existing line:"))
        assertTrue(targetText.contains("val value = 1"))
        assertTrue(targetText.contains("Closest enclosing code scope prefix through the target line:"))
        assertFalse(targetText.contains("Closest enclosing code scope:\n"))
    }

    @Test
    fun `prefix context uses the target offset when cursor line text is duplicated`() {
        val text = """
            fun first() {
                // insert
                firstOnly()
            }

            fun second() {
                beforeTarget()
                // insert
                afterTarget()
            }
        """.trimIndent()
        val targetOffset = text.lastIndexOf("// insert")

        val prefixContext = documentTextThroughLineAtOffset(text, targetOffset)

        assertTrue(prefixContext.contains("beforeTarget()"))
        assertTrue(prefixContext.contains("// insert"))
        assertFalse(prefixContext.contains("afterTarget()"))
    }
}
