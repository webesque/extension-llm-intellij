package com.github.webesque.extensionllmintellij.settings

import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectFileLookupDisclosureTest {

    @Test
    fun `disclosure copy explains project file lookup scope`() {
        assertTrue(ProjectFileLookupDisclosure.LABEL.contains("Allow project file lookup"))
        assertTrue(ProjectFileLookupDisclosure.WARNING.contains("limited to the current file or selection"))
        assertTrue(ProjectFileLookupDisclosure.WARNING.contains("other files in the project"))
        assertTrue(ProjectFileLookupDisclosure.WARNING.contains("trust the configured provider"))
        assertTrue(ProjectFileLookupDisclosure.WARNING.contains("accidentally sharing sensitive code or project files"))
    }
}
