package com.warped.data.agentic

import com.google.ai.edge.litertlm.ToolProvider
import com.google.ai.edge.litertlm.tool

/**
 * Bridges [ToolRegistry] / [ToolAvailability] into fresh LiteRT-LM [ToolProvider]
 * instances per conversation (never singletons — 47 precedent).
 */
object LiteRtToolAdapter {

    fun toolProvidersFor(availability: ToolAvailability): List<ToolProvider> =
        ToolRegistry.activeSpecs(availability).mapNotNull { spec ->
            when (spec.name) {
                LocalToolLoop.TOOL_WEB_SEARCH -> tool(WebSearchToolSet())
                LocalToolLoop.TOOL_WEB_FETCH -> tool(WebFetchToolSet())
                LocalToolLoop.TOOL_GET_WEATHER -> tool(WeatherToolSet())
                LocalToolLoop.TOOL_READ_TEXT -> tool(ReadTextToolSet())
                LocalToolLoop.TOOL_SEARCH_LIBRARY -> tool(LibrarySearchToolSet())
                LocalToolLoop.TOOL_CALCULATE -> tool(CalculatorToolSet())
                LocalToolLoop.TOOL_GET_DATETIME -> tool(DateTimeToolSet())
                LocalToolLoop.TOOL_CONVERT_UNITS -> tool(UnitConverterToolSet())
                LocalToolLoop.TOOL_MEMORY_SAVE -> tool(MemorySaveToolSet())
                LocalToolLoop.TOOL_MEMORY_SEARCH -> tool(MemorySearchToolSet())
                LocalToolLoop.TOOL_GENERATE_IMAGE -> tool(GenerateImageToolSet())
                LocalToolLoop.TOOL_GENERATE_VOICE -> tool(GenerateVoiceToolSet())
                LocalToolLoop.TOOL_GENERATE_MUSIC -> tool(GenerateMusicToolSet())
                LocalToolLoop.TOOL_SEARCH_HISTORY -> tool(ChatHistoryToolSet())
                LocalToolLoop.TOOL_FORMAT_VALIDATE -> tool(DevFormatToolSet())
                LocalToolLoop.TOOL_DEVICE_STATUS -> tool(DeviceStatusToolSet())
                LocalToolLoop.TOOL_SET_ALARM_TIMER -> tool(AlarmTimerToolSet())
                LocalToolLoop.TOOL_CREATE_CALENDAR -> tool(CalendarEventToolSet())
                LocalToolLoop.TOOL_OPEN_MAPS -> tool(OpenMapsToolSet())
                LocalToolLoop.TOOL_DRAFT_EMAIL -> tool(DraftEmailToolSet())
                LocalToolLoop.TOOL_READ_CLIPBOARD -> tool(ReadClipboardToolSet())
                LocalToolLoop.TOOL_COPY_CLIPBOARD -> tool(CopyClipboardToolSet())
                else -> null
            }
        }
}
