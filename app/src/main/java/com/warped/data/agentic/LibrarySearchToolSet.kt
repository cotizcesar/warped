package com.warped.data.agentic

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet

const val SEARCH_LIBRARY_TOOL_DESCRIPTION =
    "Search the user's local document library offline. " +
        "Call when the user asks about their personal notes, saved PDFs, or documents stored in the library. " +
        "Returns ranked excerpts with [L1]..[Ln] citations."

const val SEARCH_LIBRARY_QUERY_DESCRIPTION =
    "Keywords or short phrase to search inside the user's local library."

class LibrarySearchToolSet : ToolSet {

    @Suppress("FunctionName")
    @Tool(description = SEARCH_LIBRARY_TOOL_DESCRIPTION)
    fun search_library(
        @ToolParam(description = SEARCH_LIBRARY_QUERY_DESCRIPTION) query: String,
    ): String = HOST_EXECUTED
}
