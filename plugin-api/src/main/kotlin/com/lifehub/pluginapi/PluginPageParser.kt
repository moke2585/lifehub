package com.lifehub.pluginapi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/**
 * 页面解析器。
 *
 * 与 v1 的差别：不再用「整页一次多态反序列化」，而是先递归清洗节点树，
 * 再把未知节点降级为 [PluginNode.Unknown] 占位。未知节点无论出现在顶层，
 * 还是 section/row/when/pane 的嵌套子节点里，都不会让整个页面解析失败；
 * 已知类型但结构错误仍然报错，避免把真正的配置问题静默吞掉。
 *
 * 未知字段依旧被忽略，便于后续小版本扩展。
 */
object PluginPageParser {
    private const val UNKNOWN_NODE_TYPE = "__unknown__"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        classDiscriminator = "type"
    }

    fun parse(raw: String): Result<PluginPageDocument> = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val nodes = root["nodes"]
        if (nodes != null && nodes !is JsonArray) {
            throw IllegalArgumentException("nodes 必须是数组")
        }
        val sanitizedRoot = JsonObject(
            root + mapOf(
                "nodes" to JsonArray((nodes as? JsonArray).orEmpty().map(::sanitizeNode)),
            ),
        )
        json.decodeFromJsonElement(PluginPageDocument.serializer(), sanitizedRoot)
    }

    /**
     * 递归清洗节点树：未知类型替换为占位节点，已知容器节点继续向下处理。
     *
     * 占位节点使用 `__unknown__` 判别值，并通过 originalType 保留原始类型名，
     * 供宿主展示“需要更新宿主”的提示。
     */
    private fun sanitizeNode(element: JsonElement): JsonElement {
        val node = element as? JsonObject ?: return element
        val type = (node["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return element
        if (type !in PluginNodeTypes.ALL) {
            return buildJsonObject {
                put("type", JsonPrimitive(UNKNOWN_NODE_TYPE))
                put("originalType", JsonPrimitive(type))
                put("raw", JsonPrimitive(element.toString()))
            }
        }
        return when (type) {
            "section", "row", "when" -> node.mapNodeArray("children")
            "pane" -> node.mapNodeArray("primary").mapNodeArray("secondary")
            else -> node
        }
    }

    private fun JsonObject.mapNodeArray(key: String): JsonObject {
        val children = this[key]
        if (children !is JsonArray) return this
        return JsonObject(this + mapOf(key to JsonArray(children.map(::sanitizeNode))))
    }
}
