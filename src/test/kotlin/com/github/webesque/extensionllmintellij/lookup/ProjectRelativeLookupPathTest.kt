package com.github.webesque.extensionllmintellij.lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectRelativeLookupPathTest {

    @Test
    fun `accepts and normalizes project relative paths`() {
        val path = ProjectRelativeLookupPath.text(""" `src\main//kotlin/./Sample.kt` """)

        assertTrue(ProjectRelativeLookupPath.isValid(path))
        assertEquals("src/main/kotlin/Sample.kt", ProjectRelativeLookupPath.normalize(path))
    }

    @Test
    fun `rejects absolute and escaping paths`() {
        assertFalse(ProjectRelativeLookupPath.isValid("/tmp/file.txt"))
        assertFalse(ProjectRelativeLookupPath.isValid("C:/tmp/file.txt"))
        assertFalse(ProjectRelativeLookupPath.isValid("../file.txt"))
        assertFalse(ProjectRelativeLookupPath.isValid("src/../file.txt"))
        assertFalse(ProjectRelativeLookupPath.isValid("~/file.txt"))
    }

    @Test
    fun `matches project paths by exact prefix suffix and suffix prefix`() {
        assertTrue(ProjectRelativeLookupPath.matches("src/a/b.kt", "src/a/b.kt"))
        assertTrue(ProjectRelativeLookupPath.matches("src/a/b.kt", "src/a"))
        assertTrue(ProjectRelativeLookupPath.matches("src/a/b.kt", "a/b.kt"))
        assertTrue(ProjectRelativeLookupPath.matches("src/a/b.kt", "a/b"))
        assertFalse(ProjectRelativeLookupPath.matches("src/a/bad.kt", "a/b"))
    }
}
