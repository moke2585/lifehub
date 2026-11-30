package com.lifehub.app.plugins

import com.lifehub.app.plugin.BuiltInPluginActions
import com.lifehub.pluginapi.PluginActionHandler
import com.lifehub.pluginapi.PluginPageDataHandler

/**
 * 第一方内置插件 action 与动态数据源注册表。
 * 任务清单、记账与旅迹均已迁移为独立 APK 插件，不再在宿主内注册。
 */
object FirstPartyPluginHandlers {
    val actionHandlers: Map<String, PluginActionHandler> = BuiltInPluginActions.handlers

    val dataHandlers: Map<String, PluginPageDataHandler> = emptyMap()
}
