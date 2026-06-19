import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.gradle.api.tasks.testing.Test

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.changelog")
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        intellijIdea("2025.2.6.2")
        testFramework(TestFrameworkType.Platform)
    }
}

val llmTestSystemProperties = listOf(
    "alternativelyPrompt.gemma4E2e.enabled",
    "alternativelyPrompt.gemma4E2e.baseUrl",
    "alternativelyPrompt.gemma4E2e.model",
    "alternativelyPrompt.gptOssE2e.enabled",
    "alternativelyPrompt.gptOssE2e.baseUrl",
    "alternativelyPrompt.gptOssE2e.model",
    "alternativelyPrompt.qwen36E2e.enabled",
    "alternativelyPrompt.qwen36E2e.baseUrl",
    "alternativelyPrompt.qwen36E2e.model",
    "alternativelyPrompt.modelE2e.enabled",
    "alternativelyPrompt.modelE2e.profile",
    "alternativelyPrompt.modelE2e.baseUrl",
    "alternativelyPrompt.modelE2e.model",
    "alternativelyPrompt.modelE2e.codeGenerationOnly",
)

val modelE2eEnabledProperties = listOf(
    "alternativelyPrompt.modelE2e.enabled",
    "alternativelyPrompt.gemma4E2e.enabled",
    "alternativelyPrompt.gptOssE2e.enabled",
    "alternativelyPrompt.qwen36E2e.enabled",
)

val modelE2eEnabledEnvironmentVariables = listOf(
    "ALTERNATIVELY_PROMPT_MODEL_E2E_ENABLED",
    "ALTERNATIVELY_PROMPT_GEMMA4_E2E_ENABLED",
    "ALTERNATIVELY_PROMPT_GPT_OSS_E2E_ENABLED",
    "ALTERNATIVELY_PROMPT_QWEN36_E2E_ENABLED",
)

fun Test.forwardLlmTestSystemProperties() {
    llmTestSystemProperties.forEach { propertyName ->
        providers.systemProperty(propertyName).orNull?.let { propertyValue ->
            systemProperty(propertyName, propertyValue)
        }
    }
}

fun String?.isTrue(): Boolean =
    this?.trim()?.equals("true", ignoreCase = true) == true

fun String?.isNonBlank(): Boolean =
    this?.trim()?.isNotEmpty() == true

fun isModelE2eSelected(): Boolean {
    val profileSelected =
        providers.systemProperty("alternativelyPrompt.modelE2e.profile").orNull.isNonBlank() ||
            providers.environmentVariable("ALTERNATIVELY_PROMPT_MODEL_E2E_PROFILE").orNull.isNonBlank()
    val modelEnabled =
        modelE2eEnabledProperties.any { providers.systemProperty(it).orNull.isTrue() } ||
            modelE2eEnabledEnvironmentVariables.any { providers.environmentVariable(it).orNull.isTrue() }

    return profileSelected || modelEnabled
}

tasks.withType<Test>().configureEach {
    forwardLlmTestSystemProperties()
    if (providers.systemProperty("alternativelyPrompt.modelE2e.codeGenerationOnly")
            .map { it.toBooleanStrictOrNull() == true }
            .getOrElse(false)
    ) {
        filter {
            includeTestsMatching("com.github.webesque.extensionllmintellij.llm.ModelCodeGenerationEndToEndTest")
            includeTestsMatching("com.github.webesque.extensionllmintellij.llm.ModelCodeInsertionEndToEndTest")
        }
    }
}
