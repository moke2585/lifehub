package com.lifehub.app.host

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.core.os.BundleCompat
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.capability.CapabilityDecision
import com.lifehub.app.core.AppLog
import com.lifehub.pluginapi.HostCameraCaptureResult
import com.lifehub.pluginapi.HostLanJoinRequest
import com.lifehub.pluginapi.HostLanSendRequest
import com.lifehub.pluginapi.HostLanStartRequest
import com.lifehub.pluginapi.PluginCapabilities
import com.lifehub.pluginapi.PluginHostProtocol
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/**
 * 宿主导出的设备服务 provider，供已安装的 APK 插件调用。
 *
 * 调用方必须是通过插件发现注册、且已启用并授权对应能力的 APK 插件；
 * 所有方法都返回 Bundle，成功时携带 `json`，失败时 `ok=false` 并携带 `error`。
 */
class HostApiProvider : ContentProvider() {

    /** 测试用：覆盖「调用方包名 → 插件 ID」的解析；为 null 时走真实发现流程。 */
    internal var callerPluginResolver: ((String) -> String?)? = null

    /** 测试用：Robolectric 直接调用 ContentProvider 时覆盖 callingPackage。 */
    internal var callingPackageOverride: String? = null

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val caller = callingPackageOverride ?: callingPackage ?: return hostError("无法识别调用方")
        val override = callerPluginResolver
        val pluginId = if (override != null) {
            override(caller)
        } else {
            val app = context?.applicationContext as? LifeHubApplication
                ?: return hostError("宿主尚未初始化")
            HostCallerAuthorizer(
                cachedLookup = app.apkPluginSource::cachedPluginIdForPackage,
                staticLookup = app.apkPluginSource::resolvePluginIdForCaller,
            ).pluginIdFor(caller)
        } ?: run {
            AppLog.event(AppLog.Category.PLUGIN, "host_api_rejected caller=$caller method=$method")
            return hostError("未授权的调用方")
        }
        // 只有需要宿主能力的方法才解析 Application；鉴权分支不依赖它。
        val app: LifeHubApplication by lazy(LazyThreadSafetyMode.NONE) {
            context?.applicationContext as? LifeHubApplication
                ?: throw HostApiException("宿主尚未初始化")
        }

        return try {
            when (method) {
                PluginHostProtocol.METHOD_VERSION -> Bundle().apply {
                    putBoolean(PluginHostProtocol.KEY_OK, true)
                    putInt(PluginHostProtocol.KEY_VERSION, PluginHostProtocol.VERSION)
                }

                PluginHostProtocol.METHOD_NOTIFY -> {
                    requireCapability(app, pluginId, PluginCapabilities.NOTIFICATION_SEND)
                    val result = HostNotificationSender.send(app, pluginId, arg)
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                PluginHostProtocol.METHOD_INSERT_CALENDAR_EVENT -> {
                    requireCapability(app, pluginId, PluginCapabilities.CALENDAR_WRITE)
                    val result = HostCalendarWriter.insert(app, arg)
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                PluginHostProtocol.METHOD_CAPTURE_PHOTO -> {
                    requireCapability(app, pluginId, PluginCapabilities.DEVICE_CAMERA)
                    capturePhoto(app, arg, extras)
                }

                // 仅查询宿主是否支持内置扫码页（能力授权在真正打开扫码页时校验）。
                PluginHostProtocol.METHOD_QR_SCAN_SUPPORTED -> hostJson("{}")

                PluginHostProtocol.METHOD_SCHEDULE_SYNC -> {
                    requireCapability(app, pluginId, PluginCapabilities.NOTIFICATION_SCHEDULE)
                    // 异步重新排程：不能在插件的 Binder 调用里回调插件 provider，避免跨进程互等。
                    app.pluginScheduleManager.syncAsync(pluginId)
                    hostJson("{}")
                }

                PluginHostProtocol.METHOD_SHARE_FILE -> {
                    requireCapability(app, pluginId, PluginCapabilities.UI_ACTION)
                    val result = HostShareLauncher.share(app, caller, arg)
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                PluginHostProtocol.METHOD_LAN_HOST_START -> {
                    requireCapability(app, pluginId, PluginCapabilities.NETWORK_LAN)
                    val request = decodeHostRequest<HostLanStartRequest>(arg, "联机启动请求格式不正确")
                    val result = app.lanSessionManager.startHost(pluginId, request)
                        .getOrElse { throw HostApiException(it.message ?: "联机服务启动失败") }
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                PluginHostProtocol.METHOD_LAN_HOST_STOP -> {
                    requireCapability(app, pluginId, PluginCapabilities.NETWORK_LAN)
                    val result = app.lanSessionManager.hostStop(pluginId)
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                PluginHostProtocol.METHOD_LAN_CLIENT_JOIN -> {
                    requireCapability(app, pluginId, PluginCapabilities.NETWORK_LAN)
                    val request = decodeHostRequest<HostLanJoinRequest>(arg, "加入房间请求格式不正确")
                    val result = app.lanSessionManager.join(pluginId, request)
                        .getOrElse { throw HostApiException(it.message ?: "加入房间失败") }
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                PluginHostProtocol.METHOD_LAN_CLIENT_LEAVE -> {
                    requireCapability(app, pluginId, PluginCapabilities.NETWORK_LAN)
                    val result = app.lanSessionManager.clientLeave(pluginId)
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                PluginHostProtocol.METHOD_LAN_SEND -> {
                    requireCapability(app, pluginId, PluginCapabilities.NETWORK_LAN)
                    val request = decodeHostRequest<HostLanSendRequest>(arg, "联机消息请求格式不正确")
                    val result = app.lanSessionManager.send(pluginId, request)
                        .getOrElse { throw HostApiException(it.message ?: "发送失败") }
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                PluginHostProtocol.METHOD_LAN_STATUS -> {
                    requireCapability(app, pluginId, PluginCapabilities.NETWORK_LAN)
                    val result = app.lanSessionManager.status(pluginId)
                    hostJson(PluginHostProtocol.json.encodeToString(result))
                }

                else -> hostError("未知宿主方法：$method")
            }
        } catch (error: HostApiException) {
            AppLog.event(AppLog.Category.PLUGIN, "host_api_denied plugin=$pluginId method=$method")
            hostError(error.message ?: "宿主服务不可用")
        } catch (error: Exception) {
            AppLog.error(
                category = AppLog.Category.PLUGIN,
                event = "host_api_failed",
                errorCode = method,
                throwable = error,
            )
            hostError("宿主服务执行失败：${error.message ?: "未知错误"}")
        }
    }

    private inline fun <reified T> decodeHostRequest(arg: String?, errorMessage: String): T =
        runCatching { PluginHostProtocol.json.decodeFromString<T>(arg ?: "") }
            .getOrElse { throw HostApiException(errorMessage) }

    private fun capturePhoto(app: LifeHubApplication, arg: String?, extras: Bundle?): Bundle {
        val pending = extras?.let {
            BundleCompat.getParcelable(
                it,
                PluginHostProtocol.KEY_PENDING_INTENT,
                android.app.PendingIntent::class.java,
            )
        } ?: throw HostApiException("缺少拍摄结果回调 PendingIntent")
        HostCameraActivity.launch(app, pending, arg)
        return hostJson(PluginHostProtocol.json.encodeToString(HostCameraCaptureResult(true)))
    }

    private fun requireCapability(
        app: LifeHubApplication,
        pluginId: String,
        capabilityId: String,
    ) {
        val ready = runBlocking {
            app.pluginRegistry.awaitReady(REGISTRY_READY_TIMEOUT_MS)
        }
        if (!ready) throw HostApiException("宿主尚未就绪")
        when (val decision = app.capabilityBroker.authorize(pluginId, capabilityId)) {
            CapabilityDecision.Granted -> Unit
            is CapabilityDecision.Denied -> throw HostApiException(decision.reason)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    private companion object {
        const val REGISTRY_READY_TIMEOUT_MS = 3_000L
    }
}

internal class HostApiException(message: String) : Exception(message)

internal fun hostJson(payload: String): Bundle = Bundle().apply {
    putBoolean(PluginHostProtocol.KEY_OK, true)
    putString(PluginHostProtocol.KEY_JSON, payload)
}

internal fun hostError(message: String): Bundle = Bundle().apply {
    putBoolean(PluginHostProtocol.KEY_OK, false)
    putString(PluginHostProtocol.KEY_ERROR, message)
}
