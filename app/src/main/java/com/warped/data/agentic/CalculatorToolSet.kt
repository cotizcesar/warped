package com.warped.data.agentic

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet

const val CALCULATE_TOOL_DESCRIPTION =
    "Evaluate a mathematical expression accurately offline. " +
        "Supports +, -, *, /, ^, %, parentheses, constants (pi, e), and functions " +
        "(sqrt, abs, sin, cos, tan, ln, log, exp, floor, ceil, round, min, max, pow). " +
        "Call whenever exact arithmetic or numeric calculation is needed."

const val CALCULATE_EXPRESSION_DESCRIPTION =
    "The mathematical expression to evaluate, e.g. '(1450 * 1.16) / 12' or 'sqrt(144) + 2^8'."

class CalculatorToolSet : ToolSet {

    @Suppress("FunctionName")
    @Tool(description = CALCULATE_TOOL_DESCRIPTION)
    fun calculate(
        @ToolParam(description = CALCULATE_EXPRESSION_DESCRIPTION) expression: String,
    ): String = HOST_EXECUTED
}
