package com.lifehub.app.plugin

import com.lifehub.pluginapi.PluginBookData
import com.lifehub.pluginapi.PluginDataValidator
import com.lifehub.pluginapi.PluginMotionBoardData

/**
 * 薄委托至 [PluginDataValidator]，保持宿主现有 internal 签名与测试完全兼容。
 */
internal fun validateMotionBoardData(data: PluginMotionBoardData?): PluginMotionBoardData? =
    PluginDataValidator.validateMotionBoardData(data)

internal fun isSafeMotionAssetPath(path: String?): Boolean =
    PluginDataValidator.isSafeMotionAssetPath(path)

internal fun validateBookData(data: PluginBookData?): PluginBookData? =
    PluginDataValidator.validateBookData(data)
