package com.warped.data.agentic

import java.util.Locale

/**
 * Deterministic, 100% offline unit converter across length, mass, temperature,
 * volume, area, speed, time, digital storage, pressure, and energy.
 */
object UnitConverter {

    private enum class Category { LENGTH, MASS, VOLUME, AREA, SPEED, TIME, DATA, PRESSURE, ENERGY }

    private data class LinearUnit(val category: Category, val toBase: Double, val canonical: String)

    private val linearUnits: Map<String, LinearUnit> = buildMap {
        fun add(cat: Category, factor: Double, canonical: String, vararg aliases: String) {
            val u = LinearUnit(cat, factor, canonical)
            put(canonical.lowercase(Locale.US), u)
            aliases.forEach { put(it.lowercase(Locale.US), u) }
        }
        // Length (base: meter)
        add(Category.LENGTH, 1.0, "m", "meter", "meters", "metro", "metros")
        add(Category.LENGTH, 1000.0, "km", "kilometer", "kilometers", "kilometro", "kilometros", "kilómetro", "kilómetros")
        add(Category.LENGTH, 0.01, "cm", "centimeter", "centimeters", "centimetro", "centimetros")
        add(Category.LENGTH, 0.001, "mm", "millimeter", "millimeters", "milimetro", "milimetros")
        add(Category.LENGTH, 1e-6, "um", "µm", "micrometer", "micrometers")
        add(Category.LENGTH, 1609.344, "mi", "mile", "miles", "milla", "millas")
        add(Category.LENGTH, 0.9144, "yd", "yard", "yards", "yarda", "yardas")
        add(Category.LENGTH, 0.3048, "ft", "foot", "feet", "pie", "pies")
        add(Category.LENGTH, 0.0254, "in", "inch", "inches", "pulgada", "pulgadas")
        add(Category.LENGTH, 1852.0, "nmi", "nm", "nautical_mile", "nautical miles")

        // Mass (base: kilogram)
        add(Category.MASS, 1.0, "kg", "kilogram", "kilograms", "kilo", "kilos", "kilogramo", "kilogramos")
        add(Category.MASS, 0.001, "g", "gram", "grams", "gramo", "gramos")
        add(Category.MASS, 1e-6, "mg", "milligram", "milligrams", "miligramo", "miligramos")
        add(Category.MASS, 1000.0, "t", "tonne", "tonnes", "ton", "tons", "tonelada", "toneladas")
        add(Category.MASS, 0.45359237, "lb", "lbs", "pound", "pounds", "libra", "libras")
        add(Category.MASS, 0.028349523125, "oz", "ounce", "ounces", "onza", "onzas")
        add(Category.MASS, 6.35029318, "st", "stone", "stones")

        // Volume (base: liter)
        add(Category.VOLUME, 1.0, "L", "l", "liter", "liters", "litre", "litres", "litro", "litros")
        add(Category.VOLUME, 0.001, "mL", "ml", "milliliter", "milliliters", "mililitro", "mililitros", "cc")
        add(Category.VOLUME, 1000.0, "m3", "m^3", "cubic_meter", "cubic meters")
        add(Category.VOLUME, 3.785411784, "gal", "gallon", "gallons", "galon", "galones", "galón")
        add(Category.VOLUME, 0.946352946, "qt", "quart", "quarts")
        add(Category.VOLUME, 0.473176473, "pt", "pint", "pints")
        add(Category.VOLUME, 0.2365882365, "cup", "cups", "taza", "tazas")
        add(Category.VOLUME, 0.0295735295625, "fl_oz", "floz", "fl oz")
        add(Category.VOLUME, 0.01478676478125, "tbsp", "tablespoon", "tablespoons", "cucharada")
        add(Category.VOLUME, 0.00492892159375, "tsp", "teaspoon", "teaspoons", "cucharadita")

        // Area (base: square meter)
        add(Category.AREA, 1.0, "m2", "m^2", "sqm", "sq_m")
        add(Category.AREA, 1e6, "km2", "km^2", "sqkm")
        add(Category.AREA, 1e-4, "cm2", "cm^2")
        add(Category.AREA, 10000.0, "ha", "hectare", "hectares", "hectarea", "hectareas")
        add(Category.AREA, 4046.8564224, "acre", "acres")
        add(Category.AREA, 0.09290304, "ft2", "ft^2", "sqft", "sq_ft")
        add(Category.AREA, 2589988.110336, "mi2", "mi^2", "sqmi")

        // Speed (base: m/s)
        add(Category.SPEED, 1.0, "m/s", "mps")
        add(Category.SPEED, 1.0 / 3.6, "km/h", "kmh", "kph")
        add(Category.SPEED, 0.44704, "mph", "mi/h")
        add(Category.SPEED, 0.5144444444, "kn", "kt", "knot", "knots", "nudo", "nudos")

        // Time (base: second)
        add(Category.TIME, 0.001, "ms", "millisecond", "milliseconds")
        add(Category.TIME, 1.0, "s", "sec", "secs", "second", "seconds", "segundo", "segundos")
        add(Category.TIME, 60.0, "min", "mins", "minute", "minutes", "minuto", "minutos")
        add(Category.TIME, 3600.0, "h", "hr", "hrs", "hour", "hours", "hora", "horas")
        add(Category.TIME, 86400.0, "d", "day", "days", "dia", "dias", "día", "días")
        add(Category.TIME, 604800.0, "wk", "week", "weeks", "semana", "semanas")
        add(Category.TIME, 31557600.0, "yr", "year", "years", "año", "años")

        // Data (base: byte)
        add(Category.DATA, 0.125, "bit", "bits", "b")
        add(Category.DATA, 1.0, "B", "byte", "bytes")
        add(Category.DATA, 1e3, "KB", "kilobyte", "kilobytes")
        add(Category.DATA, 1e6, "MB", "megabyte", "megabytes")
        add(Category.DATA, 1e9, "GB", "gigabyte", "gigabytes")
        add(Category.DATA, 1e12, "TB", "terabyte", "terabytes")
        add(Category.DATA, 1024.0, "KiB", "kibibyte", "kibibytes")
        add(Category.DATA, 1024.0 * 1024.0, "MiB", "mebibyte", "mebibytes")
        add(Category.DATA, 1024.0 * 1024.0 * 1024.0, "GiB", "gibibyte", "gibibytes")
        add(Category.DATA, 1024.0 * 1024.0 * 1024.0 * 1024.0, "TiB", "tebibyte", "tebibytes")

        // Pressure (base: pascal)
        add(Category.PRESSURE, 1.0, "Pa", "pascal", "pascals")
        add(Category.PRESSURE, 1000.0, "kPa")
        add(Category.PRESSURE, 100000.0, "bar")
        add(Category.PRESSURE, 101325.0, "atm")
        add(Category.PRESSURE, 6894.757293168, "psi")

        // Energy (base: joule)
        add(Category.ENERGY, 1.0, "J", "joule", "joules")
        add(Category.ENERGY, 1000.0, "kJ")
        add(Category.ENERGY, 4.184, "cal", "calorie", "calories")
        add(Category.ENERGY, 4184.0, "kcal", "kilocalorie", "kilocalories")
        add(Category.ENERGY, 3600.0, "Wh")
        add(Category.ENERGY, 3600000.0, "kWh")
    }

    private val caseSensitiveUnits: Map<String, LinearUnit> = mapOf(
        "b" to LinearUnit(Category.DATA, 0.125, "bit"),
        "B" to LinearUnit(Category.DATA, 1.0, "B"),
    )

    private val tempUnits = mapOf(
        "c" to "°C", "°c" to "°C", "celsius" to "°C", "centigrade" to "°C",
        "f" to "°F", "°f" to "°F", "fahrenheit" to "°F",
        "k" to "K", "kelvin" to "K",
    )

    internal fun parseNumericValue(raw: String): Double? {
        val trimmed = raw.trim().replace(" ", "")
        if (trimmed.isEmpty()) return null
        val normalized = when {
            trimmed.contains(',') && trimmed.contains('.') -> trimmed.replace(",", "")
            trimmed.contains(',') -> {
                // Treat "1,000" or "1,234,567" as thousands separators; "12,5" as decimal comma.
                if (Regex("^-?\\d{1,3}(,\\d{3})+$").matches(trimmed)) {
                    trimmed.replace(",", "")
                } else if (trimmed.count { it == ',' } == 1) {
                    trimmed.replace(',', '.')
                } else {
                    trimmed.replace(",", "")
                }
            }
            else -> trimmed
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    fun convert(valueRaw: String, fromRaw: String, toRaw: String): String {
        val value = parseNumericValue(valueRaw)
            ?: return "Invalid numeric value '$valueRaw'."
        val fromTrim = fromRaw.trim()
        val toTrim = toRaw.trim()
        val fromKey = fromTrim.lowercase(Locale.US)
        val toKey = toTrim.lowercase(Locale.US)

        // Temperature special case (non-linear offset)
        val fromTemp = tempUnits[fromKey]
        val toTemp = tempUnits[toKey]
        if (fromTemp != null || toTemp != null) {
            if (fromTemp == null || toTemp == null) {
                return "Cannot convert between temperature and non-temperature unit ('$fromRaw' -> '$toRaw')."
            }
            val inCelsius = when (fromTemp) {
                "°C" -> value
                "°F" -> (value - 32.0) * 5.0 / 9.0
                "K" -> value - 273.15
                else -> value
            }
            val outVal = when (toTemp) {
                "°C" -> inCelsius
                "°F" -> inCelsius * 9.0 / 5.0 + 32.0
                "K" -> inCelsius + 273.15
                else -> inCelsius
            }
            return "${MathExpressionEvaluator.formatNumber(value)} $fromTemp = ${MathExpressionEvaluator.formatNumber(outVal)} $toTemp"
        }

        // Case-sensitive check first for 'b' (bit) vs 'B' (byte)
        val fromUnit = caseSensitiveUnits[fromTrim] ?: linearUnits[fromKey]
            ?: return "Unsupported source unit '$fromRaw'."
        val toUnit = caseSensitiveUnits[toTrim] ?: linearUnits[toKey]
            ?: return "Unsupported target unit '$toRaw'."

        if (fromUnit.category != toUnit.category) {
            return "Incompatible units: '${fromUnit.canonical}' (${fromUnit.category.name.lowercase()}) " +
                "cannot be converted to '${toUnit.canonical}' (${toUnit.category.name.lowercase()})."
        }

        val out = (value * fromUnit.toBase) / toUnit.toBase
        return "${MathExpressionEvaluator.formatNumber(value)} ${fromUnit.canonical} = " +
            "${MathExpressionEvaluator.formatNumber(out)} ${toUnit.canonical}"
    }
}
