package com.github.webesque.extensionllmintellij.scope

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class CodeScopeDetectorTest : BasePlatformTestCase() {

    fun testFindsNestedXmlScopeThroughPsi() {
        myFixture.configureByText(
            "sample.xml",
            """
            <root>
                <branch>
                    <leaf/><caret>
                </branch>
            </root>
            """.trimIndent(),
        )

        val document = myFixture.editor.document
        val scope = CodeScopeDetector.findClosestScope(project, document, myFixture.editor.caretModel.offset)

        assertNotNull(scope)
        assertEquals(ScopeInsertionMode.BeforeClosingBoundary, scope!!.insertionMode)
        assertEquals(document.text.indexOf("    </branch>"), scope.insertionOffset)
        assertEquals(document.text.indexOf("</branch>"), scope.closingBoundaryOffset)
        assertTrue(document.text.substring(scope.startOffset, scope.endOffset).contains("<leaf/>"))
    }

    fun testFindsXmlScopeBeforeClosingTag() {
        myFixture.configureByText(
            "sample.xml",
            """
            <root>
                <child/><caret>
            </root>
            """.trimIndent(),
        )

        val document = myFixture.editor.document
        val scope = CodeScopeDetector.findClosestScope(project, document, myFixture.editor.caretModel.offset)

        assertNotNull(scope)
        assertEquals(ScopeInsertionMode.BeforeClosingBoundary, scope!!.insertionMode)
        assertEquals(document.text.indexOf("</root>"), scope.closingBoundaryOffset)
        assertEquals(document.text.lastIndexOf('\n', document.text.indexOf("</root>")) + 1, scope.insertionOffset)
    }

    fun testDoesNotUseTextParsingFallbackForPlainText() {
        myFixture.configureByText(
            "sample.txt",
            """
            wrapper {
                existing
                <caret>
            }
            """.trimIndent(),
        )

        val scope = CodeScopeDetector.findClosestScope(
            project,
            myFixture.editor.document,
            myFixture.editor.caretModel.offset,
        )

        assertNull(scope)
    }
}
