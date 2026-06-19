package com.github.webesque.extensionllmintellij.scope

import org.junit.Assert.assertEquals
import org.junit.Test

class CodeInsertionFormatterTest {

    @Test
    fun `formats streamed chunks before closing boundary line`() {
        val text = """
            class Demo {
                fun run() {
                    val value = 1
                }
            }
        """.trimIndent()
        val closingBoundaryOffset = text.indexOf("    }\n}")
        val scope = CodeScope(
            startOffset = text.indexOf("{", text.indexOf("fun run")),
            endOffset = closingBoundaryOffset + "    }".length,
            insertionOffset = closingBoundaryOffset,
            insertionMode = ScopeInsertionMode.BeforeClosingBoundary,
            closingBoundaryOffset = closingBoundaryOffset + "    ".length,
        )
        val plan = StreamingCodeInsertionPlanner.plan(text, scope)
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = buildString {
            append(formatter.append("println("))
            append(formatter.append("value)\nnext"))
            append(formatter.append("()"))
            append(formatter.finish())
        }
        val result = text.replaceRange(plan.offset, plan.offset, streamedText)

        assertEquals(
            """
            class Demo {
                fun run() {
                    val value = 1
                    println(value)
                    next()
                }
            }
            """.trimIndent(),
            result,
        )
    }

    @Test
    fun `formats streamed chunks inside one line scopes`() {
        val text = "if (ready) {}"
        val scope = CodeScope(
            startOffset = text.indexOf("{"),
            endOffset = text.indexOf("}") + 1,
            insertionOffset = text.indexOf("}"),
            insertionMode = ScopeInsertionMode.BeforeClosingBoundary,
            closingBoundaryOffset = text.indexOf("}"),
        )
        val plan = StreamingCodeInsertionPlanner.plan(text, scope)
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = formatter.append("run()") + formatter.finish()
        val result = text.replaceRange(plan.offset, plan.offset, streamedText)

        assertEquals(
            """
            if (ready) {
                run()
            }
            """.trimIndent(),
            result,
        )
    }

    @Test
    fun `formats streamed chunks after structural indentation scope`() {
        val text = """
            def run():
                value = 1
            print("done")
        """.trimIndent()
        val scope = CodeScope(
            startOffset = text.indexOf("def run():"),
            endOffset = text.indexOf("1") + 1,
            insertionOffset = text.indexOf("1") + 1,
            insertionMode = ScopeInsertionMode.AfterScopeLine,
        )
        val plan = StreamingCodeInsertionPlanner.plan(text, scope)
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = formatter.append("generated()") + formatter.finish()
        val result = text.replaceRange(plan.offset, plan.offset, streamedText)

        assertEquals(
            """
            def run():
                value = 1
                generated()
            print("done")
            """.trimIndent(),
            result,
        )
    }

    @Test
    fun `formats streamed chunks before generic closing boundary line`() {
        val text = """
            <root>
                <child/>
            </root>
        """.trimIndent()
        val closingTagOffset = text.indexOf("</root>")
        val scope = CodeScope(
            startOffset = text.indexOf("<root>"),
            endOffset = closingTagOffset + "</root>".length,
            insertionOffset = text.lastIndexOf('\n', closingTagOffset) + 1,
            insertionMode = ScopeInsertionMode.BeforeClosingBoundary,
            closingBoundaryOffset = closingTagOffset,
        )
        val plan = StreamingCodeInsertionPlanner.plan(text, scope)
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = formatter.append("<generated/>") + formatter.finish()
        val result = text.replaceRange(plan.offset, plan.offset, streamedText)

        assertEquals(
            """
            <root>
                <child/>
                <generated/>
            </root>
            """.trimIndent(),
            result,
        )
    }

    @Test
    fun `formats streamed chunks after a script line when no scope exists`() {
        val text = """
            first
              prompt line
            last
        """.trimIndent()
        val plan = StreamingCodeInsertionPlanner.planAfterLine(text, text.indexOf("prompt"))
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = formatter.append("generated()\nnext()") + formatter.finish()
        val result = text.replaceRange(plan.offset, plan.offset, streamedText)

        assertEquals(
            """
            first
              prompt line
              generated()
              next()
            last
            """.trimIndent(),
            result,
        )
    }

    @Test
    fun `formats streamed chunks after prompt line inside a block`() {
        val text = """
            class Demo {
                fun run() {
                    val value = 1
                    println(value)
                }
            }
        """.trimIndent()
        val plan = StreamingCodeInsertionPlanner.planAfterLine(text, text.indexOf("val value"))
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = formatter.append("check(value)") + formatter.finish()
        val result = text.replaceRange(plan.offset, plan.offset, streamedText)

        assertEquals(
            """
            class Demo {
                fun run() {
                    val value = 1
                    check(value)
                    println(value)
                }
            }
            """.trimIndent(),
            result,
        )
    }

    @Test
    fun `formats streamed chunks after final script line without trailing newline`() {
        val text = "echo prompt"
        val plan = StreamingCodeInsertionPlanner.planAfterLine(text, text.indexOf("prompt"))
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = formatter.append("echo generated") + formatter.finish()
        val result = text.replaceRange(plan.offset, plan.offset, streamedText)

        assertEquals(
            """
            echo prompt
            echo generated
            """.trimIndent() + "\n",
            result,
        )
    }

    @Test
    fun `formats replacement for whole selected indented line`() {
        val text = """
            fun run() {
                old()
                next()
            }
        """.trimIndent()
        val startOffset = text.indexOf("    old()")
        val endOffset = startOffset + "    old()".length
        val plan = StreamingCodeInsertionPlanner.planReplacement(text, startOffset, endOffset)
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = formatter.append("new()")
        val result = text.replaceRange(startOffset, endOffset, streamedText)

        assertEquals(
            """
            fun run() {
                new()
                next()
            }
            """.trimIndent(),
            result,
        )
    }

    @Test
    fun `formats replacement when selection starts after indentation`() {
        val text = """
            fun run() {
                old()
                next()
            }
        """.trimIndent()
        val startOffset = text.indexOf("old()")
        val endOffset = startOffset + "old()".length
        val plan = StreamingCodeInsertionPlanner.planReplacement(text, startOffset, endOffset)
        val formatter = StreamingCodeInsertionFormatter(plan)
        val streamedText = formatter.append("new()\nmore()")
        val result = text.replaceRange(startOffset, endOffset, streamedText)

        assertEquals(
            """
            fun run() {
                new()
                more()
                next()
            }
            """.trimIndent(),
            result,
        )
    }
}
