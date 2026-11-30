package com.warped.data.agentic

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Deterministic, sandboxed recursive-descent mathematical expression evaluator.
 *
 * Zero reflection, zero script engine, zero external dependencies, bounded input
 * length and recursion depth — safe for untrusted model-authored tool arguments.
 */
object MathExpressionEvaluator {

    private const val MAX_EXPR_LENGTH = 256
    private const val MAX_DEPTH = 32

    sealed class EvalResult {
        data class Ok(val value: Double, val formatted: String) : EvalResult()
        data class Error(val message: String) : EvalResult()
    }

    fun evaluate(raw: String): EvalResult {
        val expr = raw.trim()
        if (expr.isEmpty()) return EvalResult.Error("Expression is empty.")
        if (expr.length > MAX_EXPR_LENGTH) {
            return EvalResult.Error("Expression is too long (max $MAX_EXPR_LENGTH chars).")
        }
        return try {
            val parser = Parser(expr)
            val result = parser.parseExpression(0)
            parser.skipWhitespace()
            if (!parser.isAtEnd()) {
                return EvalResult.Error("Unexpected token near '${expr.substring(parser.pos).take(20)}'.")
            }
            if (result.isNaN() || result.isInfinite()) {
                return EvalResult.Error("Math error: result is undefined or infinite.")
            }
            EvalResult.Ok(result, formatNumber(result))
        } catch (e: EvalException) {
            EvalResult.Error(e.message ?: "Invalid expression.")
        } catch (_: Exception) {
            EvalResult.Error("Could not evaluate expression.")
        }
    }

    internal fun formatNumber(value: Double): String {
        val normalized = if (abs(value) < 1e-12 && value != 0.0) 0.0 else value
        val clean = if (normalized == -0.0) 0.0 else normalized
        if (abs(clean) < 1e15 && clean == floor(clean)) {
            return clean.toLong().toString()
        }
        val rounded = "%.10g".format(java.util.Locale.US, clean)
        // Strip redundant trailing zeros in non-scientific decimals
        return if ('.' in rounded && 'e' !in rounded && 'E' !in rounded) {
            rounded.trimEnd('0').trimEnd('.')
        } else {
            rounded
        }
    }

    private class EvalException(message: String) : RuntimeException(message)

    private class Parser(private val s: String) {
        var pos = 0

        fun isAtEnd(): Boolean = pos >= s.length

        fun skipWhitespace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? {
            skipWhitespace()
            return if (pos < s.length) s[pos] else null
        }

        private fun match(c: Char): Boolean {
            if (peek() == c) {
                pos++
                return true
            }
            return false
        }

        fun parseExpression(depth: Int): Double {
            if (depth > MAX_DEPTH) throw EvalException("Expression nesting too deep.")
            var left = parseTerm(depth + 1)
            while (true) {
                left = when {
                    match('+') -> left + parseTerm(depth + 1)
                    match('-') -> left - parseTerm(depth + 1)
                    else -> return left
                }
            }
        }

        private fun parseTerm(depth: Int): Double {
            if (depth > MAX_DEPTH) throw EvalException("Expression nesting too deep.")
            var left = parsePower(depth + 1)
            while (true) {
                val c = peek()
                left = when {
                    c == '*' || c == '×' -> {
                        pos++
                        left * parsePower(depth + 1)
                    }
                    c == '/' || c == '÷' -> {
                        pos++
                        val right = parsePower(depth + 1)
                        if (right == 0.0) throw EvalException("Division by zero.")
                        left / right
                    }
                    c == '%' -> {
                        pos++
                        val right = parsePower(depth + 1)
                        if (right == 0.0) throw EvalException("Modulo by zero.")
                        left % right
                    }
                    // Implicit multiplication: 2(3+4) or 2pi
                    c == '(' || (c != null && c.isLetter()) -> {
                        left * parsePower(depth + 1)
                    }
                    else -> return left
                }
            }
        }

        private fun parsePower(depth: Int): Double {
            if (depth > MAX_DEPTH) throw EvalException("Expression nesting too deep.")
            val base = parseUnary(depth + 1)
            if (match('^')) {
                val exponent = parsePower(depth + 1)
                return base.pow(exponent)
            }
            // Support ** as power operator
            skipWhitespace()
            if (pos + 1 < s.length && s[pos] == '*' && s[pos + 1] == '*') {
                pos += 2
                val exponent = parsePower(depth + 1)
                return base.pow(exponent)
            }
            return base
        }

        private fun parseUnary(depth: Int): Double {
            if (depth > MAX_DEPTH) throw EvalException("Expression nesting too deep.")
            return when {
                match('+') -> parseUnary(depth + 1)
                match('-') -> -parseUnary(depth + 1)
                else -> parsePrimary(depth + 1)
            }
        }

        private fun parsePrimary(depth: Int): Double {
            if (depth > MAX_DEPTH) throw EvalException("Expression nesting too deep.")
            val c = peek() ?: throw EvalException("Unexpected end of expression.")

            if (c == '(') {
                pos++
                val value = parseExpression(depth + 1)
                if (!match(')')) throw EvalException("Missing closing parenthesis ')'.")
                return applyPostfixPercent(value)
            }

            if (c.isDigit() || c == '.') {
                return applyPostfixPercent(parseNumber())
            }

            if (c.isLetter()) {
                val ident = parseIdentifier().lowercase(java.util.Locale.US)
                if (match('(')) {
                    val args = mutableListOf<Double>()
                    if (!match(')')) {
                        do {
                            args += parseExpression(depth + 1)
                        } while (match(','))
                        if (!match(')')) throw EvalException("Missing ')' after $ident arguments.")
                    }
                    return applyPostfixPercent(evalFunction(ident, args))
                }
                return applyPostfixPercent(
                    when (ident) {
                        "pi" -> Math.PI
                        "e" -> Math.E
                        else -> throw EvalException("Unknown identifier '$ident'.")
                    },
                )
            }

            throw EvalException("Unexpected character '$c'.")
        }

        private fun applyPostfixPercent(value: Double): Double {
            // Treat trailing '%' as /100 only when NOT followed by a number/ident/'(' (which is modulo).
            val saved = pos
            if (match('%')) {
                val next = peek()
                if (next == null || next == ')' || next == ',' || next == '+' || next == '-' || next == '*' || next == '/' || next == '^') {
                    return value / 100.0
                }
                pos = saved
            }
            return value
        }

        private fun parseNumber(): Double {
            skipWhitespace()
            val start = pos
            var hasDot = false
            while (pos < s.length) {
                val ch = s[pos]
                when {
                    ch.isDigit() || ch == '_' -> pos++
                    ch == '.' && !hasDot -> {
                        hasDot = true
                        pos++
                    }
                    else -> break
                }
            }
            // Optional scientific notation: 1e-5, 2.5E6
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                val expStart = pos
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                val digitsStart = pos
                while (pos < s.length && s[pos].isDigit()) pos++
                if (pos == digitsStart) pos = expStart // not scientific notation, backtrack
            }
            val token = s.substring(start, pos).replace("_", "")
            return token.toDoubleOrNull() ?: throw EvalException("Invalid number '$token'.")
        }

        private fun parseIdentifier(): String {
            skipWhitespace()
            val start = pos
            while (pos < s.length && (s[pos].isLetterOrDigit() || s[pos] == '_')) pos++
            return s.substring(start, pos)
        }

        private fun evalFunction(name: String, args: List<Double>): Double = when (name) {
            "sqrt" -> {
                requireArgs(name, args, 1)
                if (args[0] < 0) throw EvalException("Square root of negative number.")
                sqrt(args[0])
            }
            "abs" -> { requireArgs(name, args, 1); abs(args[0]) }
            "sin" -> { requireArgs(name, args, 1); sin(args[0]) }
            "cos" -> { requireArgs(name, args, 1); cos(args[0]) }
            "tan" -> { requireArgs(name, args, 1); tan(args[0]) }
            "asin" -> { requireArgs(name, args, 1); asin(args[0]) }
            "acos" -> { requireArgs(name, args, 1); acos(args[0]) }
            "atan" -> { requireArgs(name, args, 1); atan(args[0]) }
            "ln" -> {
                requireArgs(name, args, 1)
                if (args[0] <= 0) throw EvalException("Logarithm of non-positive number.")
                ln(args[0])
            }
            "log", "log10" -> {
                requireArgs(name, args, 1)
                if (args[0] <= 0) throw EvalException("Logarithm of non-positive number.")
                log10(args[0])
            }
            "exp" -> { requireArgs(name, args, 1); exp(args[0]) }
            "floor" -> { requireArgs(name, args, 1); floor(args[0]) }
            "ceil" -> { requireArgs(name, args, 1); ceil(args[0]) }
            "round" -> { requireArgs(name, args, 1); round(args[0]) }
            "pow" -> { requireArgs(name, args, 2); args[0].pow(args[1]) }
            "min" -> {
                if (args.isEmpty()) throw EvalException("min() requires at least 1 argument.")
                args.reduce { a, b -> min(a, b) }
            }
            "max" -> {
                if (args.isEmpty()) throw EvalException("max() requires at least 1 argument.")
                args.reduce { a, b -> max(a, b) }
            }
            else -> throw EvalException("Unknown function '$name'.")
        }

        private fun requireArgs(name: String, args: List<Double>, expected: Int) {
            if (args.size != expected) {
                throw EvalException("$name() expects $expected argument(s), got ${args.size}.")
            }
        }
    }
}
