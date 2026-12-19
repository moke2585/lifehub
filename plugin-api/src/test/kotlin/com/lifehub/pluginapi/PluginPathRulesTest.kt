package com.lifehub.pluginapi

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginPathRulesTest {

    @Test
    fun acceptsNormalRelativePaths() {
        assertTrue(PluginPathRules.isSafeRelativePath("pages/home.json"))
        assertTrue(PluginPathRules.isSafeRelativePath("pages/sub/page.json"))
        assertTrue(PluginPathRules.isSafeRelativePath("manifest.json"))
    }

    @Test
    fun rejectsAbsoluteAndTraversalPaths() {
        assertFalse(PluginPathRules.isSafeRelativePath(""))
        assertFalse(PluginPathRules.isSafeRelativePath("/etc/passwd"))
        assertFalse(PluginPathRules.isSafeRelativePath("../secret.json"))
        assertFalse(PluginPathRules.isSafeRelativePath("pages/../../secret.json"))
        assertFalse(PluginPathRules.isSafeRelativePath("pages/./home.json"))
        assertFalse(PluginPathRules.isSafeRelativePath("pages\\home.json"))
        assertFalse(PluginPathRules.isSafeRelativePath("pages//home.json"))
    }

    @Test
    fun acceptsSafeAssetPaths() {
        assertTrue(PluginPathRules.isSafeAssetPath("art/icon.png"))
        assertTrue(PluginPathRules.isSafeAssetPath("art/header_bg_dark.webp"))
        assertTrue(PluginPathRules.isSafeAssetPath("icon.png"))
    }

    @Test
    fun rejectsUnsafeAssetPaths() {
        assertFalse(PluginPathRules.isSafeAssetPath(""))
        assertFalse(PluginPathRules.isSafeAssetPath("../evil.png"))
        assertFalse(PluginPathRules.isSafeAssetPath("art/../../evil.png"))
        assertFalse(PluginPathRules.isSafeAssetPath("/abs/icon.png"))
        assertFalse(PluginPathRules.isSafeAssetPath("art\\icon.png"))
        assertFalse(PluginPathRules.isSafeAssetPath("art//icon.png"))
        assertFalse(PluginPathRules.isSafeAssetPath("art/./icon.png"))
        // 非 ASCII 与空白字符拒绝
        assertFalse(PluginPathRules.isSafeAssetPath("art/图标.png"))
        assertFalse(PluginPathRules.isSafeAssetPath("art/icon 1.png"))
        // 长度上限 120
        val longPath = "art/" + "a".repeat(117) + ".png"
        assertFalse(PluginPathRules.isSafeAssetPath(longPath))
        val maxPath = "art/" + "a".repeat(112) + ".png"
        assertTrue(maxPath.length == 120)
        assertTrue(PluginPathRules.isSafeAssetPath(maxPath))
    }

    @Test
    fun extensionRulesOnlyAllowLowercasePngAndWebp() {
        assertTrue(PluginArtLimits.hasAllowedExtension("art/icon.png"))
        assertTrue(PluginArtLimits.hasAllowedExtension("art/bg.webp"))
        assertFalse(PluginArtLimits.hasAllowedExtension("art/icon.PNG"))
        assertFalse(PluginArtLimits.hasAllowedExtension("art/bg.WEBP"))
        assertFalse(PluginArtLimits.hasAllowedExtension("art/icon.jpg"))
        assertFalse(PluginArtLimits.hasAllowedExtension("art/icon.svg"))
        assertFalse(PluginArtLimits.hasAllowedExtension("art/icon.png.exe"))
        assertFalse(PluginArtLimits.hasAllowedExtension("art/icon"))
    }
}
