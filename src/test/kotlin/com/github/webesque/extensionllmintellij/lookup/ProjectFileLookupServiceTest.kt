package com.github.webesque.extensionllmintellij.lookup

import com.intellij.openapi.components.service
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class ProjectFileLookupServiceTest : BasePlatformTestCase() {

    fun testReadsProjectFileCreatedInFixtureProject() {
        myFixture.addFileToProject(
            "src/e2e/project-lookup-target.txt",
            "lookup_e2e_token=fixture-file-token",
        )

        val response = project.service<ProjectFileLookupService>().getFile(
            "src/e2e/project-lookup-target.txt",
            EmptyProgressIndicator(),
        )

        assertNull(response.error)
        assertEquals("src/e2e/project-lookup-target.txt", response.path)
        assertTrue(response.content.contains("fixture-file-token"))
    }

    fun testReadsProjectFileBySuffixPath() {
        myFixture.addFileToProject(
            "src/Domain/ExistingClass.php",
            "lookup_suffix_token=fixture-suffix-token",
        )

        val response = project.service<ProjectFileLookupService>().getFile(
            "Domain/ExistingClass.php",
            EmptyProgressIndicator(),
        )

        assertNull(response.error)
        assertEquals("src/Domain/ExistingClass.php", response.path)
        assertTrue(response.content.contains("fixture-suffix-token"))
    }

    fun testReadsKotlinFileByDottedQualifiedSymbolPath() {
        myFixture.addFileToProject(
            "src/main/kotlin/com/example/audit/AuditEventNames.kt",
            """
            package com.example.audit

            object AuditEventNames {
                const val PAYMENT_COMPLETED: String = "billing.payment.completed.v3"
            }
            """.trimIndent(),
        )

        val response = project.service<ProjectFileLookupService>().getFile(
            "com.example.audit.AuditEventNames",
            EmptyProgressIndicator(),
        )

        assertNull(response.error)
        assertEquals("src/main/kotlin/com/example/audit/AuditEventNames.kt", response.path)
        assertTrue(response.content.contains("PAYMENT_COMPLETED"))
    }

    fun testReadsFileByFilenameWhenRequestedDirectoryIsWrong() {
        myFixture.addFileToProject(
            "src/main/kotlin/com/github/webesque/extensionllmintellij/settings/LlmCredentials.kt",
            """
            package com.github.webesque.extensionllmintellij.settings

            object LlmCredentials
            """.trimIndent(),
        )

        val response = project.service<ProjectFileLookupService>().getFile(
            "src/main/kotlin/com/github/webesque/extensionllmintellij/credentials/LlmCredentials.kt",
            EmptyProgressIndicator(),
        )

        assertNull(response.error)
        assertEquals(
            "src/main/kotlin/com/github/webesque/extensionllmintellij/settings/LlmCredentials.kt",
            response.path,
        )
        assertTrue(response.content.contains("object LlmCredentials"))
    }

    fun testReadsFileByDeclaredValueSymbol() {
        myFixture.addFileToProject(
            "src/main/kotlin/com/example/rules/ReviewPolicy.kt",
            """
            package com.example.rules

            object ReviewPolicy {
                const val MAX_CHANGED_FILES: Int = 17
            }
            """.trimIndent(),
        )

        val response = project.service<ProjectFileLookupService>().getFile(
            "MAX_CHANGED_FILES",
            EmptyProgressIndicator(),
        )

        assertNull(response.error)
        assertEquals("src/main/kotlin/com/example/rules/ReviewPolicy.kt", response.path)
        assertTrue(response.content.contains("MAX_CHANGED_FILES"))
    }

    fun testReadsFileByDeclaredFunctionSymbol() {
        myFixture.addFileToProject(
            "src/main/kotlin/com/example/audit/AuditPayloadFactory.kt",
            """
            package com.example.audit

            object AuditPayloadFactory {
                fun checkoutSettlementPayload(): Map<String, Any> = emptyMap()
            }
            """.trimIndent(),
        )

        val response = project.service<ProjectFileLookupService>().getFile(
            "checkoutSettlementPayload",
            EmptyProgressIndicator(),
        )

        assertNull(response.error)
        assertEquals("src/main/kotlin/com/example/audit/AuditPayloadFactory.kt", response.path)
        assertTrue(response.content.contains("checkoutSettlementPayload"))
    }

    fun testReadsFileByJavaConstantSymbol() {
        myFixture.addFileToProject(
            "src/main/java/com/example/rules/ReviewLimits.java",
            """
            package com.example.rules;

            public final class ReviewLimits {
                public static final int MAX_REVIEW_FILES = 17;
            }
            """.trimIndent(),
        )

        val response = project.service<ProjectFileLookupService>().getFile(
            "MAX_REVIEW_FILES",
            EmptyProgressIndicator(),
        )

        assertNull(response.error)
        assertEquals("src/main/java/com/example/rules/ReviewLimits.java", response.path)
        assertTrue(response.content.contains("MAX_REVIEW_FILES"))
    }
}
