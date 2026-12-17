package com.lifehub.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportFileNameTest {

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
    fun limitsLength() {
        val result = sanitizeExportFileName("a".repeat(200) + ".png", 1L)

        assertEquals(80, result.length)
        assertTrue(result.all { it == 'a' })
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
