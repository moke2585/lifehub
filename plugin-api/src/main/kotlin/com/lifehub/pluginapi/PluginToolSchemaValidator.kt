package com.lifehub.pluginapi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

data class PluginSchemaIssue(
    val path: String,
    val message: String,
)

/**
 * AI 工具参数 schema 的受限 JSON Schema 子集校验。
 *
 * 只接受契约第 5 节列出的关键字；宿主与插件共用同一实现，
 * 避免两边对参数是否合法产生分歧。
 */
object PluginToolSchemaValidator {
    private val allowedTypes = setOf("object", "string", "number", "integer", "boolean", "array")
    private val primitiveTypes = setOf("string", "number", "integer", "boolean")
    private val allowedKeywords = setOf(
        "type",
        "properties",
        "required",
        "additionalProperties",
        "enum",
        "minimum",
        "maximum",
        "minLength",
        "maxLength",
        "minItems",
        "maxItems",
        "items",
        "description",
        "default",
    )
    private val json = Json {
        ignoreUnknownKeys = false
        isLenient = false
    }

    fun validateSchema(schemaJson: String): List<PluginSchemaIssue> {
        val bytes = schemaJson.toByteArray(Charsets.UTF_8).size
        if (bytes > PluginAiToolLimits.MAX_SCHEMA_BYTES) {
            return listOf(
                PluginSchemaIssue(
                    "$",
                    "schema 为 $bytes 字节，超过上限 ${PluginAiToolLimits.MAX_SCHEMA_BYTES}",
                ),
            )
        }
        val element = runCatching { json.parseToJsonElement(schemaJson) }.getOrElse { error ->
            return listOf(PluginSchemaIssue("$", "schema 不是合法 JSON：${error.message ?: "未知错误"}"))
        }
        val schema = element as? JsonObject
            ?: return listOf(PluginSchemaIssue("$", "schema 必须是 JSON 对象"))
        return validateSchema(schema)
    }

    fun validateSchema(schema: JsonObject): List<PluginSchemaIssue> {
        val issues = mutableListOf<PluginSchemaIssue>()
        if (schema.typeName() != "object") {
            issues += PluginSchemaIssue("$", "根 schema 必须声明 type: object")
            return issues
        }
        validateSchemaNode(schema, "$", 1, issues)
        return issues
    }

    fun validateArguments(schemaJson: String, argumentsJson: String): List<PluginSchemaIssue> {
        val argumentBytes = argumentsJson.toByteArray(Charsets.UTF_8).size
        if (argumentBytes > PluginAiToolLimits.MAX_ARGUMENTS_BYTES) {
            return listOf(
                PluginSchemaIssue(
                    "$",
                    "参数为 $argumentBytes 字节，超过上限 ${PluginAiToolLimits.MAX_ARGUMENTS_BYTES}",
                ),
            )
        }
        val schema = parseSchema(schemaJson) ?: return listOf(
            PluginSchemaIssue("$", "schema 不是合法 JSON 对象"),
        )
        val arguments = runCatching { json.parseToJsonElement(argumentsJson) }.getOrElse { error ->
            return listOf(PluginSchemaIssue("$", "参数不是合法 JSON：${error.message ?: "未知错误"}"))
        }
        return validateArguments(schema, arguments)
    }

    fun validateArguments(schema: JsonObject, arguments: JsonElement): List<PluginSchemaIssue> {
        val issues = mutableListOf<PluginSchemaIssue>()
        if (schema.typeName() != "object") {
            return listOf(PluginSchemaIssue("$", "根 schema 必须声明 type: object"))
        }
        if (arguments !is JsonObject) {
            return listOf(PluginSchemaIssue("$", "参数必须是 JSON 对象"))
        }
        validateArgumentValue(schema, arguments, "$", issues)
        return issues
    }

    private fun parseSchema(schemaJson: String): JsonObject? =
        runCatching { json.parseToJsonElement(schemaJson) as? JsonObject }.getOrNull()

    private fun validateSchemaNode(
        schema: JsonObject,
        path: String,
        depth: Int,
        issues: MutableList<PluginSchemaIssue>,
    ) {
        if (depth > PluginAiToolLimits.MAX_SCHEMA_DEPTH) {
            issues += PluginSchemaIssue(path, "schema 嵌套超过 ${PluginAiToolLimits.MAX_SCHEMA_DEPTH} 层")
            return
        }

        schema.keys.filterNot { it in allowedKeywords }.forEach { key ->
            issues += PluginSchemaIssue("$path.$key", "不支持的 schema 关键字：$key")
        }

        val type = schema.typeName()
        if (type == null) {
            issues += PluginSchemaIssue(path, "缺少 type 或 type 不是字符串")
            return
        }
        if (type !in allowedTypes) {
            issues += PluginSchemaIssue(path, "不支持的 type：$type")
            return
        }

        schema["description"]?.let { element ->
            if (element !is JsonPrimitive || !element.isString) {
                issues += PluginSchemaIssue("$path.description", "description 必须是字符串")
            }
        }

        val applicable = when (type) {
            "object" -> setOf("type", "properties", "required", "additionalProperties", "description", "default")
            "array" -> setOf("type", "items", "minItems", "maxItems", "description", "default")
            "string" -> setOf("type", "minLength", "maxLength", "enum", "description", "default")
            "number", "integer" -> setOf("type", "minimum", "maximum", "enum", "description", "default")
            "boolean" -> setOf("type", "enum", "description", "default")
            else -> emptySet()
        }
        schema.keys.filter { it in allowedKeywords && it !in applicable }.forEach { key ->
            issues += PluginSchemaIssue("$path.$key", "关键字 $key 不适用于 type=$type")
        }

        when (type) {
            "object" -> validateObjectSchema(schema, path, depth, issues)
            "array" -> validateArraySchema(schema, path, depth, issues)
            "string" -> validateStringSchema(schema, path, issues)
            "number", "integer" -> validateNumberSchema(schema, path, issues)
        }

        if (type in primitiveTypes) {
            validateSchemaEnum(schema, path, type, issues)
        }
    }

    private fun validateObjectSchema(
        schema: JsonObject,
        path: String,
        depth: Int,
        issues: MutableList<PluginSchemaIssue>,
    ) {
        val properties = when (val element = schema["properties"]) {
            null -> emptyMap()
            is JsonObject -> element
            else -> {
                issues += PluginSchemaIssue("$path.properties", "properties 必须是对象")
                emptyMap()
            }
        }
        properties.forEach { (name, element) ->
            val child = element as? JsonObject
            if (child == null) {
                issues += PluginSchemaIssue("$path.properties.$name", "属性 schema 必须是对象")
            } else {
                validateSchemaNode(child, "$path.properties.$name", depth + 1, issues)
            }
        }

        val requiredNames = mutableSetOf<String>()
        val required = schema["required"]
        if (required != null) {
            if (required !is JsonArray) {
                issues += PluginSchemaIssue("$path.required", "required 必须是字符串数组")
            } else {
                required.forEachIndexed { index, element ->
                    val name = (element as? JsonPrimitive)?.takeIf { it.isString }?.content
                    if (name == null) {
                        issues += PluginSchemaIssue("$path.required[$index]", "required 只能包含字符串")
                    } else if (!requiredNames.add(name)) {
                        issues += PluginSchemaIssue("$path.required[$index]", "required 字段重复：$name")
                    } else if (name !in properties) {
                        issues += PluginSchemaIssue(
                            "$path.required[$index]",
                            "required 字段 $name 未在 properties 中声明",
                        )
                    }
                }
            }
        }

        schema["additionalProperties"]?.let { element ->
            val valid = element is JsonPrimitive &&
                !element.isString &&
                element.booleanOrNull == false
            if (!valid) {
                issues += PluginSchemaIssue(
                    "$path.additionalProperties",
                    "additionalProperties 只能为 false 或省略",
                )
            }
        }
    }

    private fun validateArraySchema(
        schema: JsonObject,
        path: String,
        depth: Int,
        issues: MutableList<PluginSchemaIssue>,
    ) {
        when (val items = schema["items"]) {
            null -> Unit
            is JsonObject -> validateSchemaNode(items, "$path.items", depth + 1, issues)
            else -> issues += PluginSchemaIssue("$path.items", "items 只支持单个 schema 对象")
        }

        val min = schema.nonNegativeInt("minItems")
        val max = schema.nonNegativeInt("maxItems")
        if (min != null && max != null && min > max) {
            issues += PluginSchemaIssue(path, "minItems 不能大于 maxItems")
        }
    }

    private fun validateStringSchema(
        schema: JsonObject,
        path: String,
        issues: MutableList<PluginSchemaIssue>,
    ) {
        val min = schema.nonNegativeInt("minLength")
        val max = schema.nonNegativeInt("maxLength")
        if (min != null && max != null && min > max) {
            issues += PluginSchemaIssue(path, "minLength 不能大于 maxLength")
        }
    }

    private fun validateNumberSchema(
        schema: JsonObject,
        path: String,
        issues: MutableList<PluginSchemaIssue>,
    ) {
        val min = schema.numberKeyword("minimum")
        val max = schema.numberKeyword("maximum")
        if (min != null && max != null && min > max) {
            issues += PluginSchemaIssue(path, "minimum 不能大于 maximum")
        }
    }

    private fun validateSchemaEnum(
        schema: JsonObject,
        path: String,
        type: String,
        issues: MutableList<PluginSchemaIssue>,
    ) {
        val enum = schema["enum"] as? JsonArray ?: run {
            if (schema["enum"] != null) {
                issues += PluginSchemaIssue("$path.enum", "enum 必须是数组")
            }
            return
        }
        if (enum.isEmpty()) {
            issues += PluginSchemaIssue("$path.enum", "enum 不能为空")
            return
        }
        enum.forEachIndexed { index, element ->
            if (!element.matchesType(type)) {
                issues += PluginSchemaIssue("$path.enum[$index]", "enum 值不符合 type=$type")
            }
        }
    }

    private fun validateArgumentValue(
        schema: JsonObject,
        value: JsonElement,
        path: String,
        issues: MutableList<PluginSchemaIssue>,
    ) {
        if (value is JsonNull) {
            issues += PluginSchemaIssue(path, "不允许 null")
            return
        }

        val type = schema.typeName()
        if (type == null) {
            issues += PluginSchemaIssue(path, "schema 缺少 type")
            return
        }

        when (type) {
            "object" -> {
                if (value !is JsonObject) {
                    issues += PluginSchemaIssue(path, "应为对象")
                    return
                }
                val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
                schema.requiredNames().forEach { name ->
                    if (name !in value) {
                        issues += PluginSchemaIssue("$path.$name", "缺少必填字段")
                    }
                }
                value.forEach { (name, child) ->
                    val propertySchema = properties[name] as? JsonObject
                    if (propertySchema == null) {
                        issues += PluginSchemaIssue("$path.$name", "不允许的字段")
                    } else {
                        validateArgumentValue(propertySchema, child, "$path.$name", issues)
                    }
                }
            }

            "array" -> {
                if (value !is JsonArray) {
                    issues += PluginSchemaIssue(path, "应为数组")
                    return
                }
                val min = schema.nonNegativeInt("minItems")
                val max = schema.nonNegativeInt("maxItems")
                if (min != null && value.size < min) {
                    issues += PluginSchemaIssue(path, "数组元素少于 $min")
                }
                if (max != null && value.size > max) {
                    issues += PluginSchemaIssue(path, "数组元素多于 $max")
                }
                val items = schema["items"] as? JsonObject
                if (items != null) {
                    value.forEachIndexed { index, item ->
                        validateArgumentValue(items, item, "$path[$index]", issues)
                    }
                }
            }

            "string" -> {
                if (!value.matchesType("string")) {
                    issues += PluginSchemaIssue(path, "应为字符串")
                    return
                }
                val text = (value as JsonPrimitive).content
                val min = schema.nonNegativeInt("minLength")
                val max = schema.nonNegativeInt("maxLength")
                if (min != null && text.length < min) {
                    issues += PluginSchemaIssue(path, "字符串长度少于 $min")
                }
                if (max != null && text.length > max) {
                    issues += PluginSchemaIssue(path, "字符串长度超过 $max")
                }
            }

            "number" -> {
                if (!value.matchesType("number")) {
                    issues += PluginSchemaIssue(path, "应为数字")
                    return
                }
                validateNumberBounds(schema, (value as JsonPrimitive).content.toDouble(), path, issues)
            }

            "integer" -> {
                if (!value.matchesType("integer")) {
                    issues += PluginSchemaIssue(path, "应为整数")
                    return
                }
                validateNumberBounds(schema, (value as JsonPrimitive).content.toLong().toDouble(), path, issues)
            }

            "boolean" -> {
                if (!value.matchesType("boolean")) {
                    issues += PluginSchemaIssue(path, "应为布尔值")
                }
            }

            else -> issues += PluginSchemaIssue(path, "不支持的 type：$type")
        }

        if (!matchesEnum(schema, value, type)) {
            issues += PluginSchemaIssue(path, "值不在 enum 允许范围内")
        }
    }

    private fun validateNumberBounds(
        schema: JsonObject,
        value: Double,
        path: String,
        issues: MutableList<PluginSchemaIssue>,
    ) {
        val min = schema.numberKeyword("minimum")
        val max = schema.numberKeyword("maximum")
        if (min != null && value < min) {
            issues += PluginSchemaIssue(path, "数值小于 minimum $min")
        }
        if (max != null && value > max) {
            issues += PluginSchemaIssue(path, "数值大于 maximum $max")
        }
    }

    private fun matchesEnum(schema: JsonObject, value: JsonElement, type: String): Boolean {
        val enum = schema["enum"] as? JsonArray ?: return true
        if (enum.isEmpty()) return false
        return enum.any { candidate -> matchesEnumValue(candidate, value, type) }
    }

    private fun matchesEnumValue(candidate: JsonElement, value: JsonElement, type: String): Boolean {
        if (candidate !is JsonPrimitive || value !is JsonPrimitive) return false
        return when (type) {
            "string" -> candidate.isString &&
                value.isString &&
                candidate.content == value.content
            "number" -> candidate.doubleOrNull != null &&
                value.doubleOrNull != null &&
                candidate.doubleOrNull == value.doubleOrNull
            "integer" -> candidate.longOrNull != null &&
                value.longOrNull != null &&
                candidate.longOrNull == value.longOrNull
            "boolean" -> candidate.booleanOrNull != null &&
                value.booleanOrNull != null &&
                candidate.booleanOrNull == value.booleanOrNull
            else -> false
        }
    }

    private fun JsonElement.matchesType(type: String): Boolean = when (type) {
        "string" -> this is JsonPrimitive && isString
        "number" -> this is JsonPrimitive &&
            !isString &&
            doubleOrNull != null &&
            booleanOrNull == null
        "integer" -> this is JsonPrimitive &&
            !isString &&
            longOrNull != null &&
            booleanOrNull == null
        "boolean" -> this is JsonPrimitive &&
            !isString &&
            booleanOrNull != null
        else -> false
    }

    private fun JsonObject.typeName(): String? =
        (this["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.requiredNames(): List<String> {
        val required = this["required"] as? JsonArray ?: return emptyList()
        return required.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    }

    private fun JsonObject.nonNegativeInt(key: String): Int? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.intOrNull
            ?.takeIf { it >= 0 }

    private fun JsonObject.numberKeyword(key: String): Double? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { !it.isString && it.booleanOrNull == null }
            ?.doubleOrNull
}
