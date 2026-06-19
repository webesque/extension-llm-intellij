package com.github.webesque.extensionllmintellij.settings

import com.github.webesque.extensionllmintellij.PluginBrand
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.ide.passwordSafe.PasswordSafe

object LlmCredentials {

    private const val SERVICE_NAME = PluginBrand.NAME
    private const val USER_NAME = "openai-compatible-api-key"

    fun getApiKey(): String? =
        PasswordSafe.instance
            .get(attributes())
            ?.getPasswordAsString()

    fun setApiKey(apiKey: String) {
        val normalizedApiKey = apiKey.trim()
        val credentials = if (normalizedApiKey.isBlank()) {
            null
        } else {
            Credentials(USER_NAME, normalizedApiKey)
        }

        PasswordSafe.instance.set(attributes(), credentials)
    }

    private fun attributes(serviceName: String = SERVICE_NAME): CredentialAttributes =
        CredentialAttributes("$serviceName:$USER_NAME")
}
