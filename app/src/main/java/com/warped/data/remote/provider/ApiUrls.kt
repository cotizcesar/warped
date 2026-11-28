package com.warped.data.remote.provider

/**
 * Pure URL building for OpenAI-compatible and Anthropic-compatible servers.
 *
 * Users (and the provider presets) enter base URLs in several shapes:
 *  - a plain host: `http://192.168.1.10:1234`, `https://api.openai.com`
 *  - a host plus a version path: `https://api.moonshot.ai/v1`,
 *    `https://generativelanguage.googleapis.com/v1beta/openai/`,
 *    `https://opencode.ai/inference/openai/v1`
 *  - a host plus a non-versioned prefix: `https://api.deepseek.com/anthropic`
 *  - occasionally the full operation URL pasted from docs:
 *    `https://api.openai.com/v1/chat/completions`
 *
 * Rule: if any path segment of the base is a version segment (`v1`,
 * `v1beta`, `v2alpha`, ...) the operation path is appended directly
 * (the base already names the API root). Otherwise `/v1` is inserted,
 * which keeps the historical behaviour for plain hosts.
 */
object ApiUrls {

    /** Operation paths, relative to the versioned API root. */
    const val CHAT_COMPLETIONS = "chat/completions"
    const val MODELS = "models"
    const val RESPONSES = "responses"
    const val COMPLETIONS = "completions"
    const val EMBEDDINGS = "embeddings"
    const val MESSAGES = "messages"

    private val VERSION_SEGMENT = Regex("^v\\d+[a-z0-9]*$", RegexOption.IGNORE_CASE)

    /** Operation suffixes stripped when a user pastes a full operation URL. */
    private val OPERATION_SUFFIXES = listOf(
        "/chat/completions",
        "/completions",
        "/responses",
        "/embeddings",
        "/messages",
        "/models",
    )

    /**
     * Full URL for [operation] (e.g. [CHAT_COMPLETIONS]) under [baseUrl].
     * Query strings / fragments on the base are dropped.
     */
    fun endpoint(baseUrl: String, operation: String): String {
        val root = apiRoot(baseUrl)
        return root + "/" + operation.trim().trim('/')
    }

    /**
     * Normalised versioned API root without a trailing slash, e.g.
     * `http://host:1234` -> `http://host:1234/v1`,
     * `https://generativelanguage.googleapis.com/v1beta/openai/` ->
     * `https://generativelanguage.googleapis.com/v1beta/openai`.
     */
    fun apiRoot(baseUrl: String): String {
        val stripped = stripOperation(baseUrl.trim().substringBefore('?').substringBefore('#').trimEnd('/'))
        return if (hasVersionSegment(stripped)) stripped else "$stripped/v1"
    }

    /**
     * A Retrofit-safe base (`scheme://host[:port]/`). Retrofit rejects a
     * base with path segments that does not end in `/`; every call site
     * passes absolute URLs via `@Url`, so only the origin matters here.
     */
    fun retrofitBase(baseUrl: String): String {
        val trimmed = baseUrl.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) return trimmed.trimEnd('/') + "/"
        val authorityEnd = trimmed.indexOf('/', startIndex = schemeEnd + 3)
            .let { if (it < 0) trimmed.length else it }
        return trimmed.substring(0, authorityEnd) + "/"
    }

    /** True when the URL path (not the host) contains a version segment. */
    fun hasVersionSegment(url: String): Boolean = pathSegments(url).any { VERSION_SEGMENT.matches(it) }

    private fun stripOperation(url: String): String {
        // Only strip when the remaining URL still carries a version segment,
        // so a custom server mounted at e.g. `https://host/models` keeps it.
        for (suffix in OPERATION_SUFFIXES) {
            if (url.endsWith(suffix, ignoreCase = true)) {
                val candidate = url.dropLast(suffix.length)
                if (hasVersionSegment(candidate)) return candidate
            }
        }
        return url
    }

    private fun pathSegments(url: String): List<String> {
        val afterScheme = url.substringAfter("://", missingDelimiterValue = url)
        val slash = afterScheme.indexOf('/')
        if (slash < 0) return emptyList()
        return afterScheme.substring(slash + 1).split('/').filter { it.isNotEmpty() }
    }
}
