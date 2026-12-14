package com.lifehub.app.host

/**
 * 宿主设备服务 provider 的调用方解析。
 *
 * 缓存命中优先；宿主被系统回收后由插件的 Binder 调用拉起时缓存为空，
 * 退回只读静态发现（不回调插件 provider）；两者都拿不到即视为未授权调用方。
 */
internal class HostCallerAuthorizer(
    private val cachedLookup: (String) -> String?,
    private val staticLookup: (String) -> String?,
) {

    fun pluginIdFor(callerPackage: String): String? =
        cachedLookup(callerPackage) ?: staticLookup(callerPackage)
}
