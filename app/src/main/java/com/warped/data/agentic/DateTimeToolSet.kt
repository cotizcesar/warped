package com.warped.data.agentic

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet

const val GET_DATETIME_TOOL_DESCRIPTION =
    "Get the current date, day of the week, local time, and timezone offline. " +
        "Call when the user asks what day or time it is, or when you need today's date " +
        "to answer relative time questions (today, yesterday, this week, current year)."

const val GET_DATETIME_TIMEZONE_DESCRIPTION =
    "IANA timezone ID (e.g. 'America/New_York', 'Europe/Madrid', 'UTC') or 'local' for the device timezone."

class DateTimeToolSet : ToolSet {

    @Suppress("FunctionName")
    @Tool(description = GET_DATETIME_TOOL_DESCRIPTION)
    fun get_current_datetime(
        @ToolParam(description = GET_DATETIME_TIMEZONE_DESCRIPTION) timezone: String,
    ): String = HOST_EXECUTED
}
