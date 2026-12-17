package com.lifehub.app.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExportFileNameTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun stripsPathTraversalAndSeparators() {
        assertEquals("x.png", sanitizeExportFileName("../../x.png", 1L))
        assertEquals("x.png", sanitizeExportFileName("..\\x.png", 1L))
        assertEquals("etcx", sanitizeExportFileName("/etc/x", 1L))
    }

    @Test
    fun stripsControlCharacters() {
        assertEquals("x.png", sanitizeExportFileName("x\u0000\u0007.png", 1L))
    }

    @Test
    fun fallsBackForBlankOrDotsOnlyNames() {
        assertEquals("lifehub-export-42.png", sanitizeExportFileName("", 42L))
        assertEquals("lifehub-export-42.png", sanitizeExportFileName("...", 42L))
        assertEquals("lifehub-export-42.png", sanitizeExportFileName("   ", 42L))
    }

    @Test
    fun keepsChineseAndSafeCharacters() {
        assertEquals("旅迹-行程_2026.png", sanitizeExportFileName("旅迹-行程_2026.png", 1L))
    }

    @Test
    fun limitsLengthAndKeepsPngSuffix() {
        val result = sanitizeExportFileName("a".repeat(200) + ".png", 1L)

        assertEquals(80, result.length)
        assertTrue(result.endsWith(".png"))
        assertTrue(result.dropLast(4).all { it == 'a' })
    }

    @Test
    fun truncatesLongChineseNameAndKeepsPngSuffix() {
        val result = sanitizeExportFileName("旅行记录".repeat(30) + ".png", 1L)

        assertEquals(80, result.length)
        assertTrue(result.endsWith(".png"))
        assertFalse(result.contains(".."))
    }

    @Test
    fun resolveExportFileRejectsSiblingPrefixDirectory() {
        val root = temp.newFolder("pictures")
        val sibling = temp.newFolder("pictures_other")
        File(sibling, "x.png").writeBytes(byteArrayOf(1))

        assertNull(resolveExportFile(root, "../pictures_other/x.png"))
        assertEquals(
            File(root.canonicalFile, "ok.png"),
            resolveExportFile(root, "ok.png"),
        )
    }

    @Test
    fun neverContainsPathSeparatorsOrParentSegments() {
        val result = sanitizeExportFileName("..//..\\evil\u0000name.png", 1L)

        assertFalse(result.contains('/'))
        assertFalse(result.contains('\\'))
        assertFalse(result.contains(".."))
        assertTrue(result.isNotEmpty())
    }
}
