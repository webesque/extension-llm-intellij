package com.github.webesque.extensionllmintellij.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class LlmProjectSettingsStateTest {

    @Test
    fun `project file lookup is disabled by default`() {
        assertEquals(false, LlmProjectSettingsState.Settings().projectFileLookupEnabled)
    }
}
