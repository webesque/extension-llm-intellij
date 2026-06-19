package com.github.webesque.extensionllmintellij.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project

@Service(Service.Level.PROJECT)
@State(
    name = "AlternativelyPromptProjectSettings",
    storages = [Storage(StoragePathMacros.WORKSPACE_FILE)],
)
class LlmProjectSettingsState : PersistentStateComponent<LlmProjectSettingsState.Settings> {

    private var settings = Settings()

    override fun getState(): Settings = settings

    override fun loadState(state: Settings) {
        settings = state
    }

    class Settings {
        var projectFileLookupEnabled: Boolean = false
    }

    companion object {
        fun instance(project: Project): LlmProjectSettingsState =
            project.service()
    }
}
