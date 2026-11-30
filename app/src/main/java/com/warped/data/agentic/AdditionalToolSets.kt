package com.warped.data.agentic

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet

// --- Tier 1 Offline Tools ---

const val CONVERT_UNITS_TOOL_DESCRIPTION =
    "Convert a numeric measurement between units offline (length, mass, temperature, volume, area, speed, time, data/bytes, pressure, energy)."

class UnitConverterToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = CONVERT_UNITS_TOOL_DESCRIPTION)
    fun convert_units(
        @ToolParam(description = "Numeric value to convert, e.g. '100'.") value: String,
        @ToolParam(description = "Source unit, e.g. 'km', 'lb', 'C', 'GiB', 'mph'.") from_unit: String,
        @ToolParam(description = "Target unit, e.g. 'mi', 'kg', 'F', 'GB', 'km/h'.") to_unit: String,
    ): String = HOST_EXECUTED
}

const val MEMORY_SAVE_TOOL_DESCRIPTION =
    "Save a durable user fact or preference to Warped's local memory (requires user confirmation). " +
        "Call only when the user explicitly asks to remember something or shares a persistent preference."

const val MEMORY_SEARCH_TOOL_DESCRIPTION =
    "Search Warped's local saved memories about the user offline. Pass '*' to list all saved facts."

class MemorySaveToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = MEMORY_SAVE_TOOL_DESCRIPTION)
    fun memory_save(
        @ToolParam(description = "Short snake_case key, e.g. 'home_city' or 'preferred_language'.") key: String,
        @ToolParam(description = "Concise fact to remember.") fact: String,
    ): String = HOST_EXECUTED
}

class MemorySearchToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = MEMORY_SEARCH_TOOL_DESCRIPTION)
    fun memory_search(
        @ToolParam(description = "Keywords to search in saved memories, or '*' for all.") query: String,
    ): String = HOST_EXECUTED
}

const val GENERATE_IMAGE_TOOL_DESCRIPTION =
    "Generate an image locally on-device using the active Stable Diffusion model (requires user confirmation). " +
        "Call when the user asks you to draw, create, or generate an image."

class GenerateImageToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = GENERATE_IMAGE_TOOL_DESCRIPTION)
    fun generate_image(
        @ToolParam(description = "Detailed visual prompt in English describing the image to generate.") prompt: String,
    ): String = HOST_EXECUTED
}

const val GENERATE_VOICE_TOOL_DESCRIPTION =
    "Synthesize natural speech audio locally on-device (requires user confirmation). " +
        "Call when the user asks you to generate a voiceover, narration, or spoken audio clip."

class GenerateVoiceToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = GENERATE_VOICE_TOOL_DESCRIPTION)
    fun generate_voice(
        @ToolParam(description = "Text script to speak aloud.") text: String,
        @ToolParam(description = "Optional ISO language code ('es', 'en', 'fr', 'pt', 'ko').") language: String = "",
        @ToolParam(description = "Optional speaker voice ID ('F1'..'F5', 'M1'..'M5').") style: String = "",
    ): String = HOST_EXECUTED
}

const val GENERATE_MUSIC_TOOL_DESCRIPTION =
    "Compose an original music audio clip locally on-device using MusicGen (requires user confirmation). " +
        "Call when the user asks you to compose, create, or generate music, a beat, or a jingle."

class GenerateMusicToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = GENERATE_MUSIC_TOOL_DESCRIPTION)
    fun generate_music(
        @ToolParam(description = "Detailed music description in English (genre, mood, instruments, tempo).") prompt: String,
        @ToolParam(description = "Clip duration in seconds between 3 and 10 (default '5').") duration_sec: String = "5",
    ): String = HOST_EXECUTED
}

const val SEARCH_HISTORY_TOOL_DESCRIPTION =
    "Search the user's past Warped chat conversations offline. Call when the user refers to a previous conversation."

class ChatHistoryToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = SEARCH_HISTORY_TOOL_DESCRIPTION)
    fun search_chat_history(
        @ToolParam(description = "Keyword or phrase to search across past conversations.") query: String,
    ): String = HOST_EXECUTED
}

const val FORMAT_VALIDATE_TOOL_DESCRIPTION =
    "Run deterministic offline developer utilities: json_validate, json_format, base64_encode, base64_decode, " +
        "jwt_decode, sha256, url_encode, url_decode, regex_test ('pattern\\n---\\ntext'), or word_count."

class DevFormatToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = FORMAT_VALIDATE_TOOL_DESCRIPTION)
    fun format_or_validate(
        @ToolParam(description = "Operation name: json_validate, json_format, base64_encode, base64_decode, jwt_decode, sha256, url_encode, url_decode, regex_test, or word_count.") operation: String,
        @ToolParam(description = "Input text payload to process.") payload: String,
    ): String = HOST_EXECUTED
}

// --- Tier 2 Android Intent-Safe & Device-Status Tools ---

const val SET_ALARM_TIMER_TOOL_DESCRIPTION =
    "Open the Android Clock app prefilled to set a timer or alarm (requires user confirmation)."

class AlarmTimerToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = SET_ALARM_TIMER_TOOL_DESCRIPTION)
    fun set_alarm_or_timer(
        @ToolParam(description = "'timer' or 'alarm'.") kind: String,
        @ToolParam(description = "For timer: seconds (e.g. '300') or '5m'. For alarm: 24h time 'HH:mm' (e.g. '07:30').") value: String,
        @ToolParam(description = "Short label for the alarm or timer.") label: String = "",
    ): String = HOST_EXECUTED
}

const val CREATE_CALENDAR_TOOL_DESCRIPTION =
    "Open the Android Calendar app prefilled to create an event for the user to save (requires user confirmation)."

class CalendarEventToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = CREATE_CALENDAR_TOOL_DESCRIPTION)
    fun create_calendar_event(
        @ToolParam(description = "Event title.") title: String,
        @ToolParam(description = "Start time in ISO-8601 format, e.g. '2026-11-30T09:00:00'.") start_iso: String,
        @ToolParam(description = "End time in ISO-8601 format, or empty for +1 hour.") end_iso: String = "",
        @ToolParam(description = "Optional location or empty string.") location: String = "",
    ): String = HOST_EXECUTED
}

const val OPEN_MAPS_TOOL_DESCRIPTION =
    "Open Android Maps showing a place, address, or search query (requires user confirmation)."

class OpenMapsToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = OPEN_MAPS_TOOL_DESCRIPTION)
    fun open_maps(
        @ToolParam(description = "Place name, address, or coordinates to open in Maps.") query: String,
    ): String = HOST_EXECUTED
}

const val DRAFT_EMAIL_TOOL_DESCRIPTION =
    "Open the user's email app with a prefilled draft (requires user confirmation; never sends automatically)."

class DraftEmailToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = DRAFT_EMAIL_TOOL_DESCRIPTION)
    fun draft_email(
        @ToolParam(description = "Recipient email address.") to: String,
        @ToolParam(description = "Email subject line.") subject: String,
        @ToolParam(description = "Email body text.") body: String,
    ): String = HOST_EXECUTED
}

const val DEVICE_STATUS_TOOL_DESCRIPTION =
    "Read offline device status: battery percentage & charging state, network type (Wi-Fi/Cellular/Offline), available RAM, free storage, and system language."

class DeviceStatusToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = DEVICE_STATUS_TOOL_DESCRIPTION)
    fun get_device_status(
        @ToolParam(description = "'all', 'battery', 'network', 'storage', or 'memory'.") scope: String,
    ): String = HOST_EXECUTED
}

// --- Tier 3 Weather & Clipboard Tools ---

const val GET_WEATHER_TOOL_DESCRIPTION =
    "Get current weather and a 3-day forecast for any city or location using Open-Meteo (fast, structured, no scraping)."

class WeatherToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = GET_WEATHER_TOOL_DESCRIPTION)
    fun get_weather(
        @ToolParam(description = "City or location name, e.g. 'Bogota', 'Madrid', 'Tokyo'.") location: String,
    ): String = HOST_EXECUTED
}

const val READ_CLIPBOARD_TOOL_DESCRIPTION =
    "Read the current text on the device clipboard (opt-in, requires user confirmation)."

const val COPY_CLIPBOARD_TOOL_DESCRIPTION =
    "Copy text to the device clipboard (opt-in, requires user confirmation)."

class ReadClipboardToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = READ_CLIPBOARD_TOOL_DESCRIPTION)
    fun read_clipboard(
        @ToolParam(description = "Short reason for reading clipboard, shown to user for confirmation.") reason: String,
    ): String = HOST_EXECUTED
}

class CopyClipboardToolSet : ToolSet {
    @Suppress("FunctionName")
    @Tool(description = COPY_CLIPBOARD_TOOL_DESCRIPTION)
    fun copy_to_clipboard(
        @ToolParam(description = "Text to copy to clipboard.") text: String,
    ): String = HOST_EXECUTED
}
