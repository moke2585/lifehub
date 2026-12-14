package com.lifehub.app.plugin.apk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 已安装 APK 插件的签名信任判定：谁被放行、谁被拒绝。 */
class ApkSignerTrustTest {

    private val host = "host-fingerprint"
    private val official = setOf("official-fingerprint")

    @Test
    fun acceptsPluginSignedWithHostKey() {
        assertTrue(trust(pluginId = "com.lifehub.plugin.memo", signer = host))
    }

    @Test
    fun acceptsOfficialSigner() {
        assertTrue(trust(pluginId = "com.example.plugin", signer = "official-fingerprint"))
    }

    @Test
    fun acceptsPinnedThirdPartySigner() {
        assertTrue(
            trust(
                pluginId = "com.example.plugin",
                signer = "third-party",
                pinned = "third-party",
            ),
        )
    }

    @Test
    fun rejectsUnknownThirdPartySigner() {
        assertFalse(trust(pluginId = "com.example.plugin", signer = "third-party"))
    }

    @Test
    fun rejectsPinnedMismatch() {
        assertFalse(
            trust(
                pluginId = "com.example.plugin",
                signer = "rotated-key",
                pinned = "third-party",
            ),
        )
    }

    @Test
    fun rejectsBlankFingerprintOrPluginId() {
        assertFalse(trust(pluginId = "com.example.plugin", signer = ""))
        assertFalse(trust(pluginId = "", signer = host))
    }

    @Test
    fun rejectsEverythingWhenHostFingerprintIsUnknown() {
        assertFalse(
            ApkSignerTrust.isTrusted(
                pluginId = "com.lifehub.plugin.memo",
                signerFingerprint = host,
                hostFingerprint = null,
                officialFingerprints = emptySet(),
                pinnedFingerprint = null,
            ),
        )
    }

    private fun trust(
        pluginId: String,
        signer: String,
        pinned: String? = null,
    ): Boolean = ApkSignerTrust.isTrusted(
        pluginId = pluginId,
        signerFingerprint = signer,
        hostFingerprint = host,
        officialFingerprints = official,
        pinnedFingerprint = pinned,
    )
}
