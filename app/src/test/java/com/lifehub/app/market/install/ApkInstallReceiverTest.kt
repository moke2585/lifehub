package com.lifehub.app.market.install

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInstaller
import com.lifehub.app.LifeHubApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 签名者固定必须发生在系统安装成功之后，取消安装不能留下 pin。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27])
class ApkInstallReceiverTest {

    @Test
    fun receiverIsNotExported() {
        val app = RuntimeEnvironment.getApplication() as LifeHubApplication
        val info = app.packageManager.getReceiverInfo(
            ComponentName(app, ApkInstallReceiver::class.java),
            0,
        )

        assertFalse(info.exported)
    }

    @Test
    fun successPinsSignerForPlugin() {
        val app = RuntimeEnvironment.getApplication() as LifeHubApplication
        val pluginId = "com.example.market.installed"
        val fingerprint = "a".repeat(64)
        assertNull(app.pluginSignerStore.fingerprint(pluginId))

        ApkInstallReceiver().onReceive(
            app,
            Intent(ApkInstallReceiver.ACTION_INSTALL_STATUS).apply {
                putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
                putExtra(ApkInstallReceiver.EXTRA_PACKAGE_NAME, pluginId)
                putExtra(ApkInstallReceiver.EXTRA_PLUGIN_ID, pluginId)
                putExtra(ApkInstallReceiver.EXTRA_SIGNER_FINGERPRINT, fingerprint)
            },
        )

        assertEquals(fingerprint, app.pluginSignerStore.fingerprint(pluginId))
    }

    @Test
    fun cancelledInstallDoesNotPinSigner() {
        val app = RuntimeEnvironment.getApplication() as LifeHubApplication
        val pluginId = "com.example.market.cancelled"
        assertNull(app.pluginSignerStore.fingerprint(pluginId))

        ApkInstallReceiver().onReceive(
            app,
            Intent(ApkInstallReceiver.ACTION_INSTALL_STATUS).apply {
                putExtra(
                    PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE_ABORTED,
                )
                putExtra(ApkInstallReceiver.EXTRA_PACKAGE_NAME, pluginId)
                putExtra(ApkInstallReceiver.EXTRA_PLUGIN_ID, pluginId)
                putExtra(ApkInstallReceiver.EXTRA_SIGNER_FINGERPRINT, "b".repeat(64))
            },
        )

        assertNull(app.pluginSignerStore.fingerprint(pluginId))
    }
}
