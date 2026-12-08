package com.lifehub.pluginapi

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginAiToolContractTest {

    private val json = Json

    private fun manifest(
        tools: List<PluginAiTool> = emptyList(),
        file: String? = null,
    ): PluginManifest = parseManifest(
        manifestJson(
            aiTools = json.encodeToString(tools),
            aiToolsFile = file,
        ),
    )

    private fun tool(
        name: String = "search_memos",
        description: String = "按关键词搜索备忘",
        riskLevel: String = PluginAiToolRiskLevels.READ_ONLY,
    ): PluginAiTool = PluginAiTool(name, description, riskLevel)

    private fun validSchema(): String = """
        {
          "type": "object",
          "properties": {
            "query": { "type": "string", "minLength": 1, "maxLength": 100 },
            "limit": { "type": "integer", "minimum": 1, "maximum": 20 },
            "tags": {
              "type": "array",
              "items": { "type": "string" },
              "maxItems": 5
            }
          },
          "required": ["query"],
          "additionalProperties": false
        }
    """.trimIndent()

    private fun fileEntry(
        name: String = "search_memos",
        schema: String = validSchema(),
        riskLevel: String? = null,
    ): String {
        val risk = riskLevel?.let { ",\"riskLevel\":\"$it\"" }.orEmpty()
        return """{"name":"$name","inputSchema":$schema$risk}"""
    }

    private fun toolsFile(vararg entries: String): String =
        """{"version":1,"tools":[${entries.joinToString(",")}]}"""

    // ---- manifest parse ----

    @Test
    fun parsesAiToolIndexAndFile() {
        val parsed = manifest(
            tools = listOf(tool()),
            file = "plugins/com.lifehub.plugin.hello/ai_tools.json",
        )

        assertEquals(1, parsed.aiTools.size)
        assertEquals("search_memos", parsed.aiTools.single().name)
        assertEquals(
            "plugins/com.lifehub.plugin.hello/ai_tools.json",
            parsed.aiToolsFile,
        )
    }

    @Test
    fun legacyManifestHasEmptyAiTools() {
        val parsed = parseManifest()

        assertTrue(parsed.aiTools.isEmpty())
        assertEquals(null, parsed.aiToolsFile)
        assertTrue(PluginAiToolManifestValidator.validate(parsed).isValid)
    }

    // ---- manifest validation ----

    @Test
    fun acceptsValidManifestIndex() {
        val validation = PluginAiToolManifestValidator.validate(
            manifest(listOf(tool()), "ai_tools.json"),
        )

        assertTrue(validation.issues.toString(), validation.isValid)
    }

    @Test
    fun rejectsInvalidToolName() {
        val validation = PluginAiToolManifestValidator.validate(
            manifest(listOf(tool(name = "SearchMemos")), "ai_tools.json"),
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.INVALID_NAME })
    }

    @Test
    fun rejectsDuplicateToolName() {
        val validation = PluginAiToolManifestValidator.validate(
            manifest(listOf(tool(), tool()), "ai_tools.json"),
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.DUPLICATE_NAME })
    }

    @Test
    fun rejectsTooManyTools() {
        val tools = (0 until 16).map { tool(name = "tool_$it") }
        val validation = PluginAiToolManifestValidator.validate(
            manifest(tools, "ai_tools.json"),
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.TOO_MANY_TOOLS })
    }

    @Test
    fun rejectsBlankLongAndMultilineDescriptions() {
        val blank = PluginAiToolManifestValidator.validate(
            manifest(listOf(tool(description = " ")), "ai_tools.json"),
        )
        val long = PluginAiToolManifestValidator.validate(
            manifest(listOf(tool(description = "描".repeat(201))), "ai_tools.json"),
        )
        val multiline = PluginAiToolManifestValidator.validate(
            manifest(listOf(tool(description = "第一行\n第二行")), "ai_tools.json"),
        )

        assertTrue(blank.issues.any { it.code == AiToolIssueCode.INVALID_DESCRIPTION })
        assertTrue(long.issues.any { it.code == AiToolIssueCode.INVALID_DESCRIPTION })
        assertTrue(multiline.issues.any { it.code == AiToolIssueCode.INVALID_DESCRIPTION })
    }

    @Test
    fun rejectsUnknownRiskLevel() {
        val validation = PluginAiToolManifestValidator.validate(
            manifest(listOf(tool(riskLevel = "write")), "ai_tools.json"),
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.INVALID_RISK_LEVEL })
    }

    @Test
    fun rejectsMissingOrUnsafeFile() {
        val missing = PluginAiToolManifestValidator.validate(manifest(listOf(tool()), null))
        val unsafe = PluginAiToolManifestValidator.validate(
            manifest(listOf(tool()), "../ai_tools.json"),
        )

        assertTrue(missing.issues.any { it.code == AiToolIssueCode.MISSING_FILE })
        assertTrue(unsafe.issues.any { it.code == AiToolIssueCode.UNSAFE_FILE_PATH })
    }

    @Test
    fun rejectsFileWithoutIndex() {
        val validation = PluginAiToolManifestValidator.validate(
            manifest(emptyList(), "ai_tools.json"),
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.UNEXPECTED_FILE })
    }

    @Test
    fun rejectsOversizedIndex() {
        val tools = (0 until 15).map {
            tool(name = "tool_$it", description = "描".repeat(200))
        }
        val validation = PluginAiToolManifestValidator.validate(
            manifest(tools, "ai_tools.json"),
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.INDEX_TOO_LARGE })
    }

    @Test
    fun aiToolErrorsDoNotBecomePluginIssues() {
        val parsed = manifest(listOf(tool(name = "Bad-Name")), "ai_tools.json")
        val pluginIssues = PluginManifestValidator.validate(parsed, HostInfo(1, "1.0.0"))

        assertTrue(pluginIssues.none { it.code == PluginIssueCode.UNKNOWN_CAPABILITY })
        assertFalse(PluginAiToolManifestValidator.validate(parsed).isValid)
    }

    // ---- ai_tools.json validation ----

    @Test
    fun acceptsMatchingToolsFile() {
        val parsed = manifest(listOf(tool()), "ai_tools.json")
        val validation = PluginAiToolsFileValidator.validate(
            parsed,
            toolsFile(fileEntry()),
        )

        assertTrue(validation.issues.toString(), validation.isValid)
    }

    @Test
    fun rejectsWrongFileVersion() {
        val parsed = manifest(listOf(tool()), "ai_tools.json")
        val validation = PluginAiToolsFileValidator.validate(
            parsed,
            """{"version":2,"tools":[${fileEntry()}]}""",
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.INVALID_FILE_VERSION })
    }

    @Test
    fun rejectsToolSetMismatch() {
        val parsed = manifest(listOf(tool()), "ai_tools.json")
        val missing = PluginAiToolsFileValidator.validate(
            parsed,
            """{"version":1,"tools":[]}""",
        )
        val extra = PluginAiToolsFileValidator.validate(
            parsed,
            toolsFile(fileEntry(name = "other_tool")),
        )

        assertTrue(missing.issues.any { it.code == AiToolIssueCode.TOOL_SET_MISMATCH })
        assertTrue(extra.issues.any { it.code == AiToolIssueCode.TOOL_SET_MISMATCH })
    }

    @Test
    fun rejectsRiskLevelMismatch() {
        val parsed = manifest(
            listOf(tool(riskLevel = PluginAiToolRiskLevels.READ_ONLY)),
            "ai_tools.json",
        )
        val validation = PluginAiToolsFileValidator.validate(
            parsed,
            toolsFile(fileEntry(riskLevel = PluginAiToolRiskLevels.MUTATE)),
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.RISK_LEVEL_MISMATCH })
    }

    @Test
    fun rejectsInvalidSchemaShapes() {
        val parsed = manifest(listOf(tool()), "ai_tools.json")
        val nonObject = PluginAiToolsFileValidator.validate(
            parsed,
            toolsFile(fileEntry(schema = "\"not-an-object\"")),
        )
        val missing = PluginAiToolsFileValidator.validate(
            parsed,
            """{"version":1,"tools":[{"name":"search_memos"}]}""",
        )

        assertTrue(nonObject.issues.any { it.code == AiToolIssueCode.INVALID_SCHEMA })
        assertTrue(missing.issues.any { it.code == AiToolIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun rejectsUnknownFileField() {
        val parsed = manifest(listOf(tool()), "ai_tools.json")
        val validation = PluginAiToolsFileValidator.validate(
            parsed,
            """{"version":1,"future":true,"tools":[${fileEntry()}]}""",
        )

        assertTrue(validation.issues.any { it.code == AiToolIssueCode.INVALID_FILE })
    }

    // ---- schema subset ----

    @Test
    fun acceptsSupportedSchemaSubset() {
        val issues = PluginToolSchemaValidator.validateSchema(validSchema())

        assertTrue(issues.toString(), issues.isEmpty())
    }

    @Test
    fun rejectsUnsupportedSchemaKeyword() {
        val issues = PluginToolSchemaValidator.validateSchema(
            """{"type":"object","properties":{"q":{"type":"string","pattern":"^a"}}}""",
        )

        assertTrue(issues.any { it.message.contains("pattern") })
    }

    @Test
    fun rejectsAdditionalPropertiesTrue() {
        val issues = PluginToolSchemaValidator.validateSchema(
            """{"type":"object","additionalProperties":true}""",
        )

        assertTrue(issues.any { it.message.contains("additionalProperties") })
    }

    @Test
    fun rejectsRequiredNotInProperties() {
        val issues = PluginToolSchemaValidator.validateSchema(
            """{"type":"object","properties":{"q":{"type":"string"}},"required":["x"]}""",
        )

        assertTrue(issues.any { it.message.contains("未在 properties") })
    }

    @Test
    fun rejectsMisplacedKeyword() {
        val issues = PluginToolSchemaValidator.validateSchema(
            """{"type":"object","properties":{"limit":{"type":"integer","minLength":1}}}""",
        )

        assertTrue(issues.any { it.message.contains("不适用于") })
    }

    @Test
    fun rejectsSchemaOverSizeLimit() {
        val issues = PluginToolSchemaValidator.validateSchema(
            """{"type":"object","description":"${"a".repeat(9000)}"}""",
        )

        assertTrue(issues.any { it.message.contains("超过上限") })
    }

    // ---- arguments ----

    @Test
    fun acceptsValidArguments() {
        val issues = PluginToolSchemaValidator.validateArguments(
            validSchema(),
            """{"query":"报销","limit":10,"tags":["a","b"]}""",
        )

        assertTrue(issues.toString(), issues.isEmpty())
    }

    @Test
    fun rejectsMissingRequiredAndExtraFields() {
        val missing = PluginToolSchemaValidator.validateArguments(
            validSchema(),
            """{"limit":10}""",
        )
        val extra = PluginToolSchemaValidator.validateArguments(
            validSchema(),
            """{"query":"x","unknown":1}""",
        )

        assertTrue(missing.any { it.path == "$.query" })
        assertTrue(extra.any { it.path == "$.unknown" })
    }

    @Test
    fun rejectsWrongArgumentTypes() {
        val issues = PluginToolSchemaValidator.validateArguments(
            validSchema(),
            """{"query":1,"limit":"10","tags":["a",2]}""",
        )

        assertTrue(issues.any { it.path == "$.query" })
        assertTrue(issues.any { it.path == "$.limit" })
        assertTrue(issues.any { it.path == "$.tags[1]" })
    }

    @Test
    fun enforcesEnumBoundsAndArrayLimits() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "status": { "type": "string", "enum": ["open", "done"] },
                "score": { "type": "number", "minimum": 0, "maximum": 1 },
                "items": { "type": "array", "items": { "type": "integer" }, "maxItems": 2 }
              }
            }
        """.trimIndent()
        val issues = PluginToolSchemaValidator.validateArguments(
            schema,
            """{"status":"later","score":2,"items":[1,2,3]}""",
        )

        assertTrue(issues.any { it.path == "$.status" })
        assertTrue(issues.any { it.path == "$.score" })
        assertTrue(issues.any { it.path == "$.items" })
    }

    @Test
    fun rejectsNullAndFractionalInteger() {
        val issues = PluginToolSchemaValidator.validateArguments(
            validSchema(),
            """{"query":null,"limit":1.5}""",
        )

        assertTrue(issues.any { it.path == "$.query" })
        assertTrue(issues.any { it.path == "$.limit" })
    }

    @Test
    fun rejectsOversizedArguments() {
        val issues = PluginToolSchemaValidator.validateArguments(
            validSchema(),
            "\"${"a".repeat(17 * 1024)}\"",
        )

        assertTrue(issues.any { it.message.contains("超过上限") })
    }
}
