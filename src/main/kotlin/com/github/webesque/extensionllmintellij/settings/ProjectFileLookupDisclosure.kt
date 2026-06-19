package com.github.webesque.extensionllmintellij.settings

object ProjectFileLookupDisclosure {
    const val LABEL: String =
        "Allow project file lookup"

    const val WARNING: String =
        "By default, requests are limited to the current file or selection. Enable this to let the model request other files in the project. Keep it off unless you trust the configured provider, to avoid accidentally sharing sensitive code or project files."
}
