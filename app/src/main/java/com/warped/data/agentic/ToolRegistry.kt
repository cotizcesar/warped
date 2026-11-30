package com.warped.data.agentic

import com.warped.data.mcp.ResolvedMcpTool
import com.warped.data.remote.dto.AnthropicTool
import com.warped.data.remote.dto.OpenAiFunctionDef
import com.warped.data.remote.dto.OpenAiTool
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Per-turn runtime availability flags controlling which tools are advertised
 * to a tool-capable model.
 */
data class ToolAvailability(
    val webToolsEnabled: Boolean = false,
    val hasAttachedDocument: Boolean = false,
    val libraryEnabled: Boolean = false,
    val offlineToolsEnabled: Boolean = true,
    val extendedOfflineToolsEnabled: Boolean = false,
    val androidActionsEnabled: Boolean = false,
    val imageGenAvailable: Boolean = false,
    val voiceGenAvailable: Boolean = false,
    val musicGenAvailable: Boolean = false,
    val clipboardEnabled: Boolean = false,
    val mcpTools: List<ResolvedMcpTool> = emptyList(),
) {
    val hasAnyTool: Boolean
        get() = webToolsEnabled ||
            hasAttachedDocument ||
            libraryEnabled ||
            offlineToolsEnabled ||
            extendedOfflineToolsEnabled ||
            androidActionsEnabled ||
            imageGenAvailable ||
            voiceGenAvailable ||
            musicGenAvailable ||
            clipboardEnabled ||
            mcpTools.isNotEmpty()
}

data class ToolParamSpec(
    val name: String,
    val description: String,
    val required: Boolean = true,
)

/**
 * Single provider-neutral definition of a Warped built-in or dynamic MCP tool.
 */
data class ToolSpec(
    val name: String,
    val description: String,
    val params: List<ToolParamSpec>,
    val requiresInternet: Boolean = false,
    val riskLevel: ToolRiskLevel = ToolRiskLevel.READ_ONLY,
    /** Raw JSON Schema override for dynamically discovered MCP tools. */
    val rawInputSchemaJson: String? = null,
) {
    constructor(
        name: String,
        description: String,
        paramName: String,
        paramDescription: String,
        requiredParam: Boolean = true,
        requiresInternet: Boolean = false,
        riskLevel: ToolRiskLevel = ToolRiskLevel.READ_ONLY,
    ) : this(
        name = name,
        description = description,
        params = listOf(ToolParamSpec(paramName, paramDescription, requiredParam)),
        requiresInternet = requiresInternet,
        riskLevel = riskLevel,
    )

    fun parametersSchema(): JsonObject {
        val raw = rawInputSchemaJson
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching {
                schemaJson.parseToJsonElement(raw).jsonObject
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                for (p in params) {
                    putJsonObject(p.name) {
                        put("type", "string")
                        put("description", p.description)
                    }
                }
            }
            val req = params.filter { it.required }
            if (req.isNotEmpty()) {
                putJsonArray("required") {
                    for (p in req) add(JsonPrimitive(p.name))
                }
            }
            put("additionalProperties", false)
        }
    }

    fun toOpenAiTool(): OpenAiTool = OpenAiTool(
        function = OpenAiFunctionDef(
            name = name,
            description = description,
            parameters = parametersSchema(),
        ),
    )

    fun toAnthropicTool(): AnthropicTool = AnthropicTool(
        name = name,
        description = description,
        inputSchema = parametersSchema(),
    )

    private companion object {
        val schemaJson = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}

/**
 * Single source of truth for all Warped tools (built-in + dynamic MCP) across
 * every inference backend: LiteRT-LM, llama.cpp (GGUF), OpenAI-compatible remote
 * endpoints, and Anthropic.
 *
 * Pure JVM-testable — zero native or Android imports.
 */
object ToolRegistry {

    private val compactJson = Json { encodeDefaults = false }

    val WEB_SEARCH = ToolSpec(
        name = LocalToolLoop.TOOL_WEB_SEARCH,
        description = WEB_SEARCH_TOOL_DESCRIPTION,
        paramName = "query",
        paramDescription = WEB_SEARCH_QUERY_DESCRIPTION,
        requiresInternet = true,
    )

    val WEB_FETCH = ToolSpec(
        name = LocalToolLoop.TOOL_WEB_FETCH,
        description = WEB_FETCH_TOOL_DESCRIPTION,
        paramName = "url",
        paramDescription = WEB_FETCH_URL_DESCRIPTION,
        requiresInternet = true,
    )

    val GET_WEATHER = ToolSpec(
        name = LocalToolLoop.TOOL_GET_WEATHER,
        description = GET_WEATHER_TOOL_DESCRIPTION,
        paramName = "location",
        paramDescription = "City or location name, e.g. 'Bogota', 'Madrid', 'Tokyo'.",
        requiresInternet = true,
    )

    val READ_TEXT = ToolSpec(
        name = LocalToolLoop.TOOL_READ_TEXT,
        description = READ_TEXT_TOOL_DESCRIPTION,
        paramName = "filename",
        paramDescription = READ_TEXT_FILENAME_DESCRIPTION,
    )

    val SEARCH_LIBRARY = ToolSpec(
        name = LocalToolLoop.TOOL_SEARCH_LIBRARY,
        description = SEARCH_LIBRARY_TOOL_DESCRIPTION,
        paramName = "query",
        paramDescription = SEARCH_LIBRARY_QUERY_DESCRIPTION,
    )

    val CALCULATE = ToolSpec(
        name = LocalToolLoop.TOOL_CALCULATE,
        description = CALCULATE_TOOL_DESCRIPTION,
        paramName = "expression",
        paramDescription = CALCULATE_EXPRESSION_DESCRIPTION,
    )

    val GET_DATETIME = ToolSpec(
        name = LocalToolLoop.TOOL_GET_DATETIME,
        description = GET_DATETIME_TOOL_DESCRIPTION,
        paramName = "timezone",
        paramDescription = GET_DATETIME_TIMEZONE_DESCRIPTION,
    )

    val CONVERT_UNITS = ToolSpec(
        name = LocalToolLoop.TOOL_CONVERT_UNITS,
        description = CONVERT_UNITS_TOOL_DESCRIPTION,
        params = listOf(
            ToolParamSpec("value", "Numeric value to convert, e.g. '100'."),
            ToolParamSpec("from_unit", "Source unit, e.g. 'km', 'lb', 'C', 'GiB'."),
            ToolParamSpec("to_unit", "Target unit, e.g. 'mi', 'kg', 'F', 'GB'."),
        ),
    )

    val MEMORY_SAVE = ToolSpec(
        name = LocalToolLoop.TOOL_MEMORY_SAVE,
        description = MEMORY_SAVE_TOOL_DESCRIPTION,
        params = listOf(
            ToolParamSpec("key", "Short snake_case key, e.g. 'home_city'."),
            ToolParamSpec("fact", "Concise fact to remember."),
        ),
        riskLevel = ToolRiskLevel.ACTION,
    )

    val MEMORY_SEARCH = ToolSpec(
        name = LocalToolLoop.TOOL_MEMORY_SEARCH,
        description = MEMORY_SEARCH_TOOL_DESCRIPTION,
        paramName = "query",
        paramDescription = "Keywords to search in saved memories, or '*' for all.",
    )

    val GENERATE_IMAGE = ToolSpec(
        name = LocalToolLoop.TOOL_GENERATE_IMAGE,
        description = GENERATE_IMAGE_TOOL_DESCRIPTION,
        paramName = "prompt",
        paramDescription = "Detailed visual prompt in English describing the image to generate.",
        riskLevel = ToolRiskLevel.ACTION,
    )

    val GENERATE_VOICE = ToolSpec(
        name = LocalToolLoop.TOOL_GENERATE_VOICE,
        description = GENERATE_VOICE_TOOL_DESCRIPTION,
        params = listOf(
            ToolParamSpec("text", "Text script to speak aloud."),
            ToolParamSpec("language", "Optional ISO language code ('es', 'en', 'fr', 'pt', 'ko').", required = false),
            ToolParamSpec("style", "Optional speaker voice ID ('F1'..'F5', 'M1'..'M5').", required = false),
        ),
        riskLevel = ToolRiskLevel.ACTION,
    )

    val GENERATE_MUSIC = ToolSpec(
        name = LocalToolLoop.TOOL_GENERATE_MUSIC,
        description = GENERATE_MUSIC_TOOL_DESCRIPTION,
        params = listOf(
            ToolParamSpec("prompt", "Detailed music description in English (genre, mood, instruments, tempo)."),
            ToolParamSpec("duration_sec", "Clip duration in seconds between 3 and 10 (default '5').", required = false),
        ),
        riskLevel = ToolRiskLevel.ACTION,
    )

    val SEARCH_HISTORY = ToolSpec(
        name = LocalToolLoop.TOOL_SEARCH_HISTORY,
        description = SEARCH_HISTORY_TOOL_DESCRIPTION,
        paramName = "query",
        paramDescription = "Keyword or phrase to search across past conversations.",
    )

    val FORMAT_VALIDATE = ToolSpec(
        name = LocalToolLoop.TOOL_FORMAT_VALIDATE,
        description = FORMAT_VALIDATE_TOOL_DESCRIPTION,
        params = listOf(
            ToolParamSpec("operation", "json_validate, json_format, base64_encode, base64_decode, jwt_decode, sha256, url_encode, url_decode, regex_test, or word_count."),
            ToolParamSpec("payload", "Input text payload to process."),
        ),
    )

    val DEVICE_STATUS = ToolSpec(
        name = LocalToolLoop.TOOL_DEVICE_STATUS,
        description = DEVICE_STATUS_TOOL_DESCRIPTION,
        paramName = "scope",
        paramDescription = "'all', 'battery', 'network', 'storage', or 'memory'.",
    )

    val SET_ALARM_TIMER = ToolSpec(
        name = LocalToolLoop.TOOL_SET_ALARM_TIMER,
        description = SET_ALARM_TIMER_TOOL_DESCRIPTION,
        params = listOf(
            ToolParamSpec("kind", "'timer' or 'alarm'."),
            ToolParamSpec("value", "Seconds/'5m' for timer, or 24h 'HH:mm' for alarm."),
            ToolParamSpec("label", "Short label.", required = false),
        ),
        riskLevel = ToolRiskLevel.ACTION,
    )

    val CREATE_CALENDAR = ToolSpec(
        name = LocalToolLoop.TOOL_CREATE_CALENDAR,
        description = CREATE_CALENDAR_TOOL_DESCRIPTION,
        params = listOf(
            ToolParamSpec("title", "Event title."),
            ToolParamSpec("start_iso", "Start ISO-8601, e.g. '2026-11-30T09:00:00'."),
            ToolParamSpec("end_iso", "End ISO-8601, or empty for +1h.", required = false),
            ToolParamSpec("location", "Optional location.", required = false),
        ),
        riskLevel = ToolRiskLevel.ACTION,
    )

    val OPEN_MAPS = ToolSpec(
        name = LocalToolLoop.TOOL_OPEN_MAPS,
        description = OPEN_MAPS_TOOL_DESCRIPTION,
        paramName = "query",
        paramDescription = "Place, address, or coordinates to open in Maps.",
        riskLevel = ToolRiskLevel.ACTION,
    )

    val DRAFT_EMAIL = ToolSpec(
        name = LocalToolLoop.TOOL_DRAFT_EMAIL,
        description = DRAFT_EMAIL_TOOL_DESCRIPTION,
        params = listOf(
            ToolParamSpec("to", "Recipient email address."),
            ToolParamSpec("subject", "Subject line."),
            ToolParamSpec("body", "Email body text."),
        ),
        riskLevel = ToolRiskLevel.ACTION,
    )

    val READ_CLIPBOARD = ToolSpec(
        name = LocalToolLoop.TOOL_READ_CLIPBOARD,
        description = READ_CLIPBOARD_TOOL_DESCRIPTION,
        paramName = "reason",
        paramDescription = "Short reason for reading clipboard.",
        riskLevel = ToolRiskLevel.ACTION,
    )

    val COPY_CLIPBOARD = ToolSpec(
        name = LocalToolLoop.TOOL_COPY_CLIPBOARD,
        description = COPY_CLIPBOARD_TOOL_DESCRIPTION,
        paramName = "text",
        paramDescription = "Text to copy to clipboard.",
        riskLevel = ToolRiskLevel.ACTION,
    )

    /** Resolves the exact ordered subset of tools available for this turn. */
    fun activeSpecs(availability: ToolAvailability): List<ToolSpec> = buildList {
        if (availability.webToolsEnabled) {
            add(WEB_SEARCH)
            add(WEB_FETCH)
            if (availability.extendedOfflineToolsEnabled) {
                add(GET_WEATHER)
            }
        }
        if (availability.hasAttachedDocument) {
            add(READ_TEXT)
        }
        if (availability.libraryEnabled) {
            add(SEARCH_LIBRARY)
        }
        if (availability.offlineToolsEnabled) {
            add(CALCULATE)
            add(GET_DATETIME)
        }
        if (availability.extendedOfflineToolsEnabled) {
            add(CONVERT_UNITS)
            add(MEMORY_SEARCH)
            add(MEMORY_SAVE)
            add(SEARCH_HISTORY)
            add(FORMAT_VALIDATE)
            add(DEVICE_STATUS)
        }
        if (availability.imageGenAvailable) {
            add(GENERATE_IMAGE)
        }
        if (availability.voiceGenAvailable) {
            add(GENERATE_VOICE)
        }
        if (availability.musicGenAvailable) {
            add(GENERATE_MUSIC)
        }
        if (availability.androidActionsEnabled) {
            add(SET_ALARM_TIMER)
            add(CREATE_CALENDAR)
            add(OPEN_MAPS)
            add(DRAFT_EMAIL)
        }
        if (availability.clipboardEnabled) {
            add(READ_CLIPBOARD)
            add(COPY_CLIPBOARD)
        }
        for (mcp in availability.mcpTools) {
            add(
                ToolSpec(
                    name = mcp.fullName,
                    description = mcp.description,
                    params = emptyList(),
                    requiresInternet = true,
                    riskLevel = ToolRiskLevel.ACTION,
                    rawInputSchemaJson = mcp.inputSchemaJson,
                ),
            )
        }
    }

    fun openAiTools(availability: ToolAvailability): List<OpenAiTool> =
        activeSpecs(availability).map { it.toOpenAiTool() }

    fun anthropicTools(availability: ToolAvailability): List<AnthropicTool> =
        activeSpecs(availability).map { it.toAnthropicTool() }

    /**
     * Serializes the active OpenAI-compatible `tools[]` JSON array for
     * `llama.cpp`'s native `common_chat_tools_parse_oaicompat()`.
     */
    fun openAiToolsJson(availability: ToolAvailability): String {
        val tools = openAiTools(availability)
        if (tools.isEmpty()) return ""
        return compactJson.encodeToString(ListSerializer(OpenAiTool.serializer()), tools)
    }

    /**
     * Builds a concise, per-turn system hint describing ONLY the tools
     * actually registered in this turn — never advertising unavailable tools.
     */
    fun buildSystemHint(availability: ToolAvailability): String {
        val parts = mutableListOf<String>()
        if (availability.webToolsEnabled) {
            parts += "Use web_search when the question needs current or external facts, " +
                "web_fetch to read a full page from results or a user URL" +
                (if (availability.extendedOfflineToolsEnabled) ", and get_weather for weather forecasts. " else ". ") +
                "Answer with the gathered context. " +
                "Resolve pronouns and references (he/she/it/this/that, él/ella/su/eso/este, and names) " +
                "against the conversation history first, and include the resolved names in web_search queries; " +
                "if the current answer needs facts not covered by earlier tool results, " +
                "call web_search again instead of answering from stale results. " +
                "Cite only sources fetched for the current answer; never reuse citation numbers from earlier turns. " +
                "Write code from your own knowledge first; call web_search only for fresh or versioned API facts."
        }
        if (availability.hasAttachedDocument) {
            parts += "When the user asks about the attached document, call read_text_file to inspect it."
        }
        if (availability.libraryEnabled) {
            parts += "When the user asks about their saved notes or documents, call search_library."
        }
        if (availability.offlineToolsEnabled) {
            parts += "Use calculate for arithmetic/math and get_current_datetime for today's date or current time."
        }
        if (availability.extendedOfflineToolsEnabled) {
            parts += "Use convert_units for unit conversions, format_or_validate for JSON/Base64/JWT/SHA256/regex, " +
                "memory_search/memory_save for user facts, search_chat_history for past chats, and get_device_status for battery/storage/network."
        }
        if (availability.imageGenAvailable) {
            parts += "When the user asks to create or draw an image, call generate_image with a clear English prompt."
        }
        if (availability.voiceGenAvailable) {
            parts += "When the user asks to generate speech or a voiceover clip, call generate_voice with the spoken script."
        }
        if (availability.musicGenAvailable) {
            parts += "When the user asks to compose or create music, a beat, or a jingle, call generate_music with a clear English description."
        }
        if (availability.androidActionsEnabled) {
            parts += "You can also help set alarms/timers, draft calendar events, open maps, or draft emails using their respective tools."
        }
        if (availability.mcpTools.isNotEmpty()) {
            parts += "External MCP tools (${availability.mcpTools.joinToString(", ") { it.fullName }}) are also available when relevant."
        }
        if (parts.isNotEmpty()) {
            parts += "Do not call tools for greetings, thanks, general knowledge you already know, or questions about yourself."
        }
        return parts.joinToString(" ")
    }
}
