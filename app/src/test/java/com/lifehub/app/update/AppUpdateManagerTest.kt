package com.lifehub.app.update

import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun rejectsUpdateWhenInstalledSignerUnavailable() {
        var error: IllegalArgumentException? = null
        try {
            requireUpdateSigner(installed = null, apk = "abc")
        } catch (e: IllegalArgumentException) {
            error = e
        }

        assertTrue(error?.message?.contains("签名") == true)
    }

    @Test
    fun rejectsUpdateWhenSignerDiffers() {
        var error: IllegalArgumentException? = null
        try {
            requireUpdateSigner(installed = "abc", apk = "def")
        } catch (e: IllegalArgumentException) {
            error = e
        }

        assertTrue(error?.message?.contains("签名") == true)
    }

    @Test
    fun acceptsUpdateWhenSignerMatches() {
        requireUpdateSigner(installed = "abc", apk = "abc")
    }
}
