package com.github.webesque.extensionllmintellij.generation

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectRelativeFilePathTest {

    @Test
    fun `returns path relative to project base`() {
        assertEquals(
            "src/main/App.kt",
            ProjectRelativeFilePath.displayPath(
                projectBasePath = "workspace/plugin",
                filePath = "workspace/plugin/src/main/App.kt",
                fileName = "App.kt",
            ),
        )
    }

    @Test
    fun `falls back to file name when file is outside project`() {
        assertEquals(
            "scratch.php",
            ProjectRelativeFilePath.displayPath(
                projectBasePath = "workspace/plugin",
                filePath = "editor-scratches/scratch.php",
                fileName = "scratch.php",
            ),
        )
    }

    @Test
    fun `normalizes separators in relative paths`() {
        assertEquals(
            "src/main/App.kt",
            ProjectRelativeFilePath.displayPath(
                projectBasePath = "workspace\\plugin",
                filePath = "workspace\\plugin\\src\\main\\App.kt",
                fileName = "App.kt",
            ),
        )
    }
}
