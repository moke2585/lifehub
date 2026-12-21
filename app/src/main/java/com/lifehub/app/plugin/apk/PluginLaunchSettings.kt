package com.lifehub.app.plugin.apk

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri

/**
 * 打开插件的系统权限页，优先直达厂商的「关联启动」入口。
 *
 * 国产 ROM 的关联启动权限没有标准 API，只能尽力尝试厂商页面，
 * 失败时回退到系统应用信息页，由用户按提示手动开启。
 */
object PluginLaunchSettings {

    fun open(context: Context, packageName: String): Boolean {
        val candidates = buildList {
            vendorIntent(packageName)?.let(::add)
            add(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    "package:$packageName".toUri(),
                ),
            )
        }
        return candidates.any { intent ->
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.isSuccess
        }
    }

    private fun vendorIntent(packageName: String): Intent? {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        return when {
            "vivo" in manufacturer || "vivo" in brand || "iqoo" in brand ->
                Intent()
                    .setClassName(
                        "com.vivo.permissionmanager",
                        "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity",
                    )
                    .putExtra("packagename", packageName)
                    .putExtra("pkgName", packageName)
                    .putExtra("package_name", packageName)

            "xiaomi" in manufacturer || "redmi" in brand ->
                Intent()
                    .setClassName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity",
                    )
                    .putExtra("extra_pkgname", packageName)

            "huawei" in manufacturer || "honor" in manufacturer || "honor" in brand ->
                Intent().setClassName(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                )

            "oppo" in manufacturer || "oneplus" in manufacturer || "realme" in manufacturer ->
                Intent().setClassName(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                )

            else -> null
        }
    }
}
