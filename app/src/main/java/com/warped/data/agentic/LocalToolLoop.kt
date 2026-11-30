package com.warped.data.agentic

import com.warped.data.grounding.GroundingResult
import com.warped.data.grounding.MultiUrlResult
import com.warped.data.grounding.SearchOutcome
import com.warped.domain.model.GroundedSource

/**
 * Schema-only `@Tool` bodies return this: the manual loop (plan 02)
 * executes every tool as a suspend repository call and feeds the result
 * back via `Content.ToolResponse`, so the engine never invokes a body.
 */
const val HOST_EXECUTED = "executed by host loop"

/**
 * Phase 56 (56-01): pure loop policy for the local agentic tool loop
 * (AGENT-02 result mapping, AGENT-04 allowlist).
 *
 * JVM-testable by design — NO `litertlm` imports (47 `ToolGating`
 * precedent). The provider loop in plan 02 consumes this object; every
 * function is total (never throws) so tool failures degrade to concise
 * English strings the model can continue from.
 *
 * Threat coverage (see plan threat model):
 * - T-56-01 (tampering, tool-result strings): [mapSearchOutcome] returns
 *   the fused `Source [N]` block verbatim — already passed through
 *   `WebContextSanitizer` + budget — never raw JSON.
 * - T-56-02 (tampering, fetch URL): [validateArgs] rejects non-http(s)
 *   URLs pre-fetch; `fetchAll`'s own allowlist verifies the public host
 *   before any socket.
 * - T-56-03 (info disclosure, tool args): inputs are arg-only
 *   (`query`/`url` authored by the model and validated here); conversation
 *   history is never serialized into tool calls.
 * - T-56-04 (denial, wallet): the [MAX_TOOL_CALLS] cap counts CALLS, and
 *   `web_search` is DDG-only (keyless, no credit burn) — worst
 *   case stays 5 calls/message; blank queries short-circuit
 *   pre-socket (no fetch).
 *
 * Executor gating order (cheapest first, plan 02 implements): grounding
 * armed check → validated-internet check (no socket offline) → repo call.
 */
object LocalToolLoop {

    /** Fixed allowlist tool names — dispatch is exact-match only (ASVS V4). */
    const val TOOL_WEB_SEARCH = "web_search"

    /** Fixed allowlist tool names — dispatch is exact-match only (ASVS V4). */
    const val TOOL_WEB_FETCH = "web_fetch"

    /**
     * Phase 70 (70-01): third allowlist entry — the document-reader tool.
     * Dispatch is exact-match only (ASVS V4), same as the web tools.
     */
    const val TOOL_READ_TEXT = "read_text_file"

    /** Offline local library search (BM25 + reranker over user's saved docs). */
    const val TOOL_SEARCH_LIBRARY = "search_library"

    /** Offline deterministic math evaluator. */
    const val TOOL_CALCULATE = "calculate"

    /** Offline current date, weekday, time, and timezone lookup. */
    const val TOOL_GET_DATETIME = "get_current_datetime"

    /** Tier 1 offline tools. */
    const val TOOL_CONVERT_UNITS = "convert_units"
    const val TOOL_MEMORY_SAVE = "memory_save"
    const val TOOL_MEMORY_SEARCH = "memory_search"
    const val TOOL_GENERATE_IMAGE = "generate_image"
    const val TOOL_GENERATE_VOICE = "generate_voice"
    const val TOOL_GENERATE_MUSIC = "generate_music"
    const val TOOL_SEARCH_HISTORY = "search_chat_history"
    const val TOOL_FORMAT_VALIDATE = "format_or_validate"

    /** Tier 2 Android intent-safe & device status tools. */
    const val TOOL_SET_ALARM_TIMER = "set_alarm_or_timer"
    const val TOOL_CREATE_CALENDAR = "create_calendar_event"
    const val TOOL_OPEN_MAPS = "open_maps"
    const val TOOL_DRAFT_EMAIL = "draft_email"
    const val TOOL_DEVICE_STATUS = "get_device_status"

    /** Tier 3 weather & opt-in clipboard tools. */
    const val TOOL_GET_WEATHER = "get_weather"
    const val TOOL_READ_CLIPBOARD = "read_clipboard"
    const val TOOL_COPY_CLIPBOARD = "copy_to_clipboard"

    /** Degradation fed when `search_library` finds no matching excerpts or library is off. */
    const val LIBRARY_EMPTY_STRING =
        "No matching excerpts were found in the user's local library. Answer without library context or refine the search."

    /** Degradation fed when the user declines an ACTION tool confirmation. */
    const val USER_DECLINED_STRING =
        "The user declined to run this tool. Continue answering without executing it."

    /**
     * Step cap: max TOOL CALLS per message (not rounds). Call-counting
     * bounds worst-case work 1:1 (5 keyless DDG calls max per message);
     * multi-call rounds cannot multiply the work.
     */
    const val MAX_TOOL_CALLS = 5

    /**
     * Cap-reached continuation (locked: graceful, no hard error). Fed as
     * the final tool result so the model answers with gathered context.
     */
    const val CAP_REACHED_STRING =
        "Tool budget reached (5 calls). Answer with the context gathered so far."

    // Phase-55 copy twins. UI source of truth is
    // MessageBubble.ModelOnlyBanner; these carry the same actionable copy
    // into model context (tool-result strings), minus UI-only suffixes
    // ("Queued." belongs to the retry banner, never to the model).
    const val OFFLINE_STRING = "Offline. Model-only answer, no page content."
    const val FETCH_FAILED_STRING =
        "Couldn't read the page. Model-only answer — " +
            "check your connection or paste another link."
    const val MODEL_ONLY_STRING =
        "Search returned no usable results. Answer from model knowledge."

    /**
     * Phase 70 (70-01): degradation fed when `read_text_file` fires with no
     * document bound to the current turn (T-70-04: never a previous turn's
     * content, never a throw — the model answers without the document).
     */
    const val DOCUMENT_READ_FAILED_STRING =
        "Couldn't read the attached document — answering without it."

    /** True once the call budget is exhausted — the next tool result must be [CAP_REACHED_STRING]. */
    fun isCapReached(callsUsed: Int): Boolean = callsUsed >= MAX_TOOL_CALLS

    /**
     * Phase 56 (56-02): single loop-arming predicate shared by the provider
     * (owns the authoritative per-turn decision) and ChatViewModel (must
     * skip its VM-side DDG pre-search when the loop is armed, or the
     * model would never need to search itself and the 5-call wallet bound
     * would stack on top of the pre-search call). All three inputs are
     * ANDed — grounding off, incapable model, or unvalidated internet each
     * independently force the exact pre-56 plain-turn behavior. The provider
     * being LiteRT-LM is structural (this object is only consumed there).
     */
    fun isLoopArmed(
        groundingOn: Boolean,
        supportsFunctionCalling: Boolean,
        hasValidatedInternet: Boolean,
    ): Boolean = groundingOn && supportsFunctionCalling && hasValidatedInternet

    /**
     * Phase 56 (56-02): transient status-row display string for a tool call
     * (Loop Visibility decision). User-facing copy only — never the raw
     * tool identifiers: search shows `Searching for "<query>"…`, fetch shows
     * `Reading <host>…` (host-only, never the full URL which may carry
     * tracking params or tokens). Display args are capped at
     * [MAX_STATUS_ARG_CHARS]; blank args fall back to the bare verb
     * ("Searching…"/"Reading…"). Null for unknown names (the driver falls
     * back to the raw name and the executor returns the unknown-tool error
     * without executing). Carries model-authored text only, never history.
     */
    fun statusDisplay(toolName: String, args: Map<String, Any?>): String? =
        when (mapToolCallName(toolName)) {
            TOOL_WEB_SEARCH -> {
                val query = (args["query"] as? String)?.trim().orEmpty()
                if (query.isEmpty()) "Searching…"
                else "Searching for \"${query.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_WEB_FETCH -> {
                val url = (args["url"] as? String)?.trim().orEmpty()
                if (url.isEmpty()) "Reading…" else "Reading ${urlHost(url)}…"
            }
            TOOL_READ_TEXT -> {
                val filename = (args["filename"] as? String)?.trim().orEmpty()
                if (filename.isEmpty()) "Reading document…"
                else "Reading document \"${filename.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_SEARCH_LIBRARY -> {
                val query = (args["query"] as? String)?.trim().orEmpty()
                if (query.isEmpty()) "Searching library…"
                else "Searching library for \"${query.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_CALCULATE -> {
                val expr = (args["expression"] as? String)?.trim().orEmpty()
                if (expr.isEmpty()) "Calculating…"
                else "Calculating ${expr.take(MAX_STATUS_ARG_CHARS)}…"
            }
            TOOL_GET_DATETIME -> {
                val tz = (args["timezone"] as? String)?.trim().orEmpty()
                if (tz.isEmpty() || tz.equals("local", ignoreCase = true)) "Checking date & time…"
                else "Checking time in ${tz.take(MAX_STATUS_ARG_CHARS)}…"
            }
            TOOL_CONVERT_UNITS -> {
                val v = asToolString(args["value"])?.trim().orEmpty()
                val f = asToolString(args["from_unit"])?.trim().orEmpty()
                val t = asToolString(args["to_unit"])?.trim().orEmpty()
                if (v.isEmpty()) "Converting units…" else "Converting $v $f → $t…"
            }
            TOOL_MEMORY_SAVE -> {
                val key = asToolString(args["key"])?.trim().orEmpty()
                if (key.isEmpty()) "Saving memory…" else "Saving memory \"$key\"…"
            }
            TOOL_MEMORY_SEARCH -> "Searching saved memories…"
            TOOL_GENERATE_IMAGE -> {
                val prompt = asToolString(args["prompt"])?.trim().orEmpty()
                if (prompt.isEmpty()) "Generating image…" else "Generating \"${prompt.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_GENERATE_VOICE -> {
                val t = asToolString(args["text"])?.trim().orEmpty()
                if (t.isEmpty()) "Synthesizing voice…" else "Synthesizing \"${t.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_GENERATE_MUSIC -> {
                val p = asToolString(args["prompt"])?.trim().orEmpty()
                if (p.isEmpty()) "Composing music…" else "Composing \"${p.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_SEARCH_HISTORY -> {
                val q = asToolString(args["query"])?.trim().orEmpty()
                if (q.isEmpty()) "Searching chat history…" else "Searching history for \"${q.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_FORMAT_VALIDATE -> {
                val op = asToolString(args["operation"])?.trim().orEmpty()
                if (op.isEmpty()) "Running utility…" else "Running $op…"
            }
            TOOL_SET_ALARM_TIMER -> "Opening Clock app…"
            TOOL_CREATE_CALENDAR -> {
                val title = asToolString(args["title"])?.trim().orEmpty()
                if (title.isEmpty()) "Creating calendar event…" else "Creating event \"${title.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_OPEN_MAPS -> {
                val q = asToolString(args["query"])?.trim().orEmpty()
                if (q.isEmpty()) "Opening Maps…" else "Opening Maps for \"${q.take(MAX_STATUS_ARG_CHARS)}\"…"
            }
            TOOL_DRAFT_EMAIL -> "Drafting email…"
            TOOL_DEVICE_STATUS -> "Checking device status…"
            TOOL_GET_WEATHER -> {
                val loc = asToolString(args["location"])?.trim().orEmpty()
                if (loc.isEmpty()) "Checking weather…" else "Checking weather in ${loc.take(MAX_STATUS_ARG_CHARS)}…"
            }
            TOOL_READ_CLIPBOARD -> "Reading clipboard…"
            TOOL_COPY_CLIPBOARD -> "Copying to clipboard…"
            else -> {
                if (com.warped.data.mcp.McpRepository.isMcpToolName(toolName)) {
                    val short = toolName.removePrefix(com.warped.data.mcp.McpRepository.MCP_PREFIX)
                        .replace("__", " · ")
                    "Running MCP ($short)…"
                } else {
                    null
                }
            }
        }

    /**
     * Host-only display for fetch URLs (UI-REVIEW fix #1). Never throws —
     * unparseable input falls back to a scheme-stripped, delimiter-cut
     * prefix so the row can never leak a full URL.
     */
    private fun urlHost(url: String): String {
        val parsed = runCatching { java.net.URI(url).host }.getOrNull()
        if (!parsed.isNullOrBlank()) return parsed.take(MAX_STATUS_ARG_CHARS)
        val noScheme = url.substringAfter("://", url)
        val host = noScheme.split('/', '?', '#').firstOrNull().orEmpty()
        return host.ifEmpty { url }.take(MAX_STATUS_ARG_CHARS)
    }

    /** Calls left in the budget; floors at 0 for over-cap inputs. */
    fun callsRemaining(callsUsed: Int): Int = (MAX_TOOL_CALLS - callsUsed).coerceAtLeast(0)

    /**
     * Exact-name dispatch (AGENT-04, ASVS V4): returns the canonical tool
     * name for allowlisted tools, null for anything else. Unknown names are
     * never executed — the caller feeds [unknownToolMessage].
     */
    fun mapToolCallName(name: String): String? =
        when (name) {
            TOOL_WEB_SEARCH,
            TOOL_WEB_FETCH,
            TOOL_READ_TEXT,
            TOOL_SEARCH_LIBRARY,
            TOOL_CALCULATE,
            TOOL_GET_DATETIME,
            TOOL_CONVERT_UNITS,
            TOOL_MEMORY_SAVE,
            TOOL_MEMORY_SEARCH,
            TOOL_GENERATE_IMAGE,
            TOOL_GENERATE_VOICE,
            TOOL_GENERATE_MUSIC,
            TOOL_SEARCH_HISTORY,
            TOOL_FORMAT_VALIDATE,
            TOOL_SET_ALARM_TIMER,
            TOOL_CREATE_CALENDAR,
            TOOL_OPEN_MAPS,
            TOOL_DRAFT_EMAIL,
            TOOL_DEVICE_STATUS,
            TOOL_GET_WEATHER,
            TOOL_READ_CLIPBOARD,
            TOOL_COPY_CLIPBOARD -> name
            else -> if (com.warped.data.mcp.McpRepository.isMcpToolName(name) &&
                name.length <= 96 &&
                name.matches(Regex("^mcp__[a-z0-9_]+__[a-zA-Z0-9_\\-]+$"))
            ) {
                name
            } else {
                null
            }
        }

    /** Risk classification for user confirmation gating ("Ask before running"). */
    fun riskLevelFor(toolName: String): ToolRiskLevel = when (mapToolCallName(toolName)) {
        TOOL_WEB_SEARCH,
        TOOL_WEB_FETCH,
        TOOL_GET_WEATHER,
        TOOL_READ_TEXT,
        TOOL_SEARCH_LIBRARY,
        TOOL_CALCULATE,
        TOOL_GET_DATETIME,
        TOOL_CONVERT_UNITS,
        TOOL_MEMORY_SEARCH,
        TOOL_SEARCH_HISTORY,
        TOOL_FORMAT_VALIDATE,
        TOOL_DEVICE_STATUS -> ToolRiskLevel.READ_ONLY
        else -> ToolRiskLevel.ACTION
    }

    /** Concise single-line human-readable summary of tool arguments for cards & confirmation dialogs. */
    fun formatArgsSummary(args: Map<String, Any?>): String =
        args.entries
            .filter { it.value != null && it.value.toString().isNotBlank() }
            .joinToString(", ") { (k, v) -> "$k=${v.toString().trim().replace(FAILURE_WHITESPACE, " ").take(60)}" }
            .take(160)

    /** Concise English error for unknown tool names — never executed, never thrown. */
    fun unknownToolMessage(name: String): String =
        "Unknown tool \"$name\". Available tools: " +
            "$TOOL_WEB_SEARCH, $TOOL_WEB_FETCH, $TOOL_READ_TEXT, " +
            "$TOOL_SEARCH_LIBRARY, $TOOL_CALCULATE, $TOOL_GET_DATETIME."

    /**
     * Quick-task (agentic-rows): the richer tool-call record threaded from
     * executors to the `ToolCompleted` emission. [text] is the exact string
     * the model continues from (identical to [mapSearchOutcome]/
     * [mapFetchResult] output); [sources] carries the structured details
     * alongside the mapped string in the SAME row shape (incl. OG columns)
     * as pre-search grounded turns — captured from the outcome object, never
     * re-parsed from the fused string. Empty when the call produced no
     * persistable rows.
     *
     * Quick-task (loop-images): [images] carries the fused search `images`
     * URLs verbatim (http(s)-gated upstream). Fetch outcomes and
     * non-grounded search outcomes carry an empty list.
     */
    data class ToolCallOutcome(
        val text: String,
        val sources: List<GroundedSource> = emptyList(),
        val images: List<String> = emptyList(),
        /**
         * Quick-task (tool-failure-note): true only when the tool was
         * attempted and threw (executor catch-all → [toolFailureMessage]).
         * Validation short-circuits, unknown names, offline, cap, and
         * model-only degradations are NOT failures (they never
         * executed or carry their own surfaces) — drivers use this to
         * decide the transient note, never the outcome text.
         */
        val failed: Boolean = false,
        /** Base64 PNG data URL produced by `generate_image`, if any. */
        val generatedImageDataUrl: String? = null,
        /** Saved local WAV path produced by `generate_voice` / `generate_music`, if any. */
        val generatedAudioPath: String? = null,
        /** Duration in ms of [generatedAudioPath], if any. */
        val generatedAudioDurationMs: Long = 0L,
    )

    /**
     * Quick-task (agentic-rows): structured Fuentes details for a search
     * outcome — the `Fused.details` union verbatim (resolved URLs + texts +
     * OG columns, OK and OMITIDA rows), empty for the non-grounded
     * outcome (ModelOnly persists no rows).
     */
    fun searchSources(outcome: SearchOutcome): List<GroundedSource> =
        (outcome as? SearchOutcome.Grounded)?.fused?.details.orEmpty()

    /**
     * Quick-task (loop-images): fused `images[]` URLs verbatim for a
     * search outcome — empty for the non-grounded outcome (ModelOnly
     * carries no images). Sits next to [searchSources]; the 4 loop
     * executors populate `ToolCallOutcome.images` from this.
     */
    fun searchImages(outcome: SearchOutcome): List<String> =
        (outcome as? SearchOutcome.Grounded)?.fused?.images.orEmpty()

    /**
     * Quick-task (agentic-rows): structured Fuentes details for a fetch
     * result — the `Fused.details` union verbatim, empty for `AllFailed`.
     */
    fun fetchSources(result: MultiUrlResult): List<GroundedSource> =
        (result as? MultiUrlResult.Fused)?.details.orEmpty()

    /**
     * Maps every [SearchOutcome] to the model-facing result string.
     * `Grounded` passes the fused block through VERBATIM (already
     * sanitized + budgeted, AGENT-02 trust falls out for free — never raw
     * JSON); the model-only outcome reuses the Phase-55 copy.
     */
    fun mapSearchOutcome(outcome: SearchOutcome): String =
        when (outcome) {
            is SearchOutcome.Grounded -> outcome.fused.block
            is SearchOutcome.ModelOnly -> when (outcome.failed.reason) {
                GroundingResult.Reason.OFFLINE -> OFFLINE_STRING
                GroundingResult.Reason.FETCH_FAILED -> MODEL_ONLY_STRING
            }
        }

    /**
     * Maps `fetchAll` output the same way: fused blocks pass through
     * verbatim, total failure collapses with the OFFLINE distinction
     * preserved (offline short-circuit opens no socket).
     */
    fun mapFetchResult(result: MultiUrlResult): String =
        when (result) {
            is MultiUrlResult.Fused -> result.block
            is MultiUrlResult.AllFailed -> when (result.reason) {
                GroundingResult.Reason.OFFLINE -> OFFLINE_STRING
                GroundingResult.Reason.FETCH_FAILED -> FETCH_FAILED_STRING
            }
        }

    /**
     * Maps the turn-bound document block back to the model-facing result
     * string. Passes through VERBATIM — already sanitized
     * (`DocumentPrompt.sanitize`) + budgeted (`DocumentReader.capFor`)
     * upstream (AGENT-02 trust falls out for free, same shape as
     * [mapFetchResult] — never raw file bytes).
     */
    fun mapDocumentResult(text: String): String = text

    /**
     * Validates model-authored tool args BEFORE any socket or credit burn
     * (AGENT-02 input validation). Returns null when valid; otherwise the
     * short-circuit/error string the executor feeds back WITHOUT calling
     * the repository. Non-`String` arg values fail closed (0.17.1
     * nullable-optional precedent). Never throws.
     */
    /** Coerces scalar JSON argument values (String/Number/Boolean) cleanly to String; rejects maps/lists/null. */
    fun asToolString(value: Any?): String? = when (value) {
        is String -> value
        is Number -> value.toString()
        is Boolean -> value.toString()
        else -> null
    }

    fun validateArgs(toolName: String, args: Map<String, Any?>): String? {
        val canonical = mapToolCallName(toolName) ?: return unknownToolMessage(toolName)
        return when (canonical) {
            TOOL_WEB_SEARCH -> {
                val query = args["query"] as? String
                if (query.isNullOrBlank()) MODEL_ONLY_STRING else null
            }
            TOOL_READ_TEXT -> {
                val filename = args["filename"] as? String
                if (!filename.isNullOrBlank()) null else MODEL_ONLY_STRING
            }
            TOOL_SEARCH_LIBRARY -> {
                val query = args["query"] as? String
                if (!query.isNullOrBlank()) null else LIBRARY_EMPTY_STRING
            }
            TOOL_CALCULATE -> {
                val expression = asToolString(args["expression"])
                if (expression.isNullOrBlank()) "Invalid expression. Provide a mathematical expression such as '2 + 2'."
                else null
            }
            TOOL_GET_DATETIME -> {
                val tz = args["timezone"]
                if (tz != null && tz !is String) "Invalid timezone. Provide an IANA timezone ID or 'local'."
                else null
            }
            TOOL_CONVERT_UNITS -> {
                val v = asToolString(args["value"])
                val f = asToolString(args["from_unit"])
                val t = asToolString(args["to_unit"])
                if (v.isNullOrBlank() || f.isNullOrBlank() || t.isNullOrBlank()) {
                    "Provide value, from_unit, and to_unit."
                } else null
            }
            TOOL_MEMORY_SAVE -> {
                val k = asToolString(args["key"])
                val f = asToolString(args["fact"])
                if (k.isNullOrBlank() || f.isNullOrBlank()) "Provide both key and fact." else null
            }
            TOOL_MEMORY_SEARCH -> {
                val q = args["query"]
                if (q != null && asToolString(q) == null) "Invalid query." else null
            }
            TOOL_GENERATE_IMAGE -> {
                val p = asToolString(args["prompt"])
                if (p.isNullOrBlank()) "Provide a visual prompt to generate an image." else null
            }
            TOOL_GENERATE_VOICE -> {
                val t = asToolString(args["text"])
                if (t.isNullOrBlank()) "Provide text to synthesize into speech." else null
            }
            TOOL_GENERATE_MUSIC -> {
                val p = asToolString(args["prompt"])
                if (p.isNullOrBlank()) "Provide a music description prompt." else null
            }
            TOOL_SEARCH_HISTORY -> {
                val q = asToolString(args["query"])
                if (q.isNullOrBlank()) "Provide a search query for chat history." else null
            }
            TOOL_FORMAT_VALIDATE -> {
                val op = asToolString(args["operation"])
                val p = asToolString(args["payload"])
                if (op.isNullOrBlank() || p == null) "Provide operation and payload." else null
            }
            TOOL_SET_ALARM_TIMER -> {
                val k = asToolString(args["kind"])
                val v = asToolString(args["value"])
                if (k.isNullOrBlank() || v.isNullOrBlank()) "Provide kind ('timer' or 'alarm') and value." else null
            }
            TOOL_CREATE_CALENDAR -> {
                val title = asToolString(args["title"])
                val start = asToolString(args["start_iso"])
                if (title.isNullOrBlank() || start.isNullOrBlank()) "Provide event title and start_iso." else null
            }
            TOOL_OPEN_MAPS -> {
                val q = asToolString(args["query"])
                if (q.isNullOrBlank()) "Provide a location query for Maps." else null
            }
            TOOL_DRAFT_EMAIL -> {
                val to = args["to"]
                val subject = args["subject"]
                val body = args["body"]
                if ((to != null && asToolString(to) == null) ||
                    (subject != null && asToolString(subject) == null) ||
                    (body != null && asToolString(body) == null)
                ) {
                    "Email fields must be strings."
                } else null
            }
            TOOL_DEVICE_STATUS -> {
                val scope = args["scope"]
                if (scope != null && asToolString(scope) == null) "Invalid scope." else null
            }
            TOOL_GET_WEATHER -> {
                val loc = asToolString(args["location"])
                if (loc.isNullOrBlank()) "Provide a city or location name." else null
            }
            TOOL_READ_CLIPBOARD -> null
            TOOL_COPY_CLIPBOARD -> {
                val t = asToolString(args["text"])
                if (t.isNullOrBlank()) "Provide text to copy to the clipboard." else null
            }
            TOOL_WEB_FETCH -> {
                val url = (args["url"] as? String)?.trim().orEmpty()
                when {
                    url.isEmpty() ->
                        "Invalid URL. Provide a full page URL " +
                            "starting with http:// or https://."
                    !url.startsWith("http://", ignoreCase = true) &&
                        !url.startsWith("https://", ignoreCase = true) ->
                        "Unsupported URL \"${url.take(MAX_URL_IN_ERROR)}\". " +
                            "Only http:// and https:// pages can be fetched."
                    else -> null
                }
            }
            else -> if (com.warped.data.mcp.McpRepository.isMcpToolName(canonical)) {
                null
            } else {
                unknownToolMessage(toolName)
            }
        }
    }

    /**
     * Quick-task (tool-failure-note): user-facing transient copy for an
     * attempted-but-thrown tool call. The model-facing [toolFailureMessage]
     * text may carry exception detail — never shown in UI; this note is
     * generic, English, and auto-clearing (Snackbar one-shot, never
     * persisted). Unknown names fall through to the generic note.
     */
    fun failureNote(toolName: String): String = when (mapToolCallName(toolName)) {
        TOOL_WEB_SEARCH -> "Web search failed \u2014 answering from model knowledge."
        TOOL_WEB_FETCH -> "Couldn't read the page \u2014 answering from model knowledge."
        TOOL_SEARCH_LIBRARY -> "Library search failed \u2014 answering from model knowledge."
        TOOL_CALCULATE -> "Calculation failed \u2014 answering from model knowledge."
        TOOL_GET_DATETIME -> "Couldn't read device clock \u2014 answering from model knowledge."
        else -> "Tool call failed \u2014 answering from model knowledge."
    }

    /**
     * Maps an unexpected tool failure (exception detail from the executor's
     * catch-all) to a concise single-line English string. Never throws —
     * executors never throw (47 never-throw lesson).
     */
    fun toolFailureMessage(detail: String): String {
        val clean = detail.trim().replace(FAILURE_WHITESPACE, " ").take(MAX_FAILURE_CHARS)
        return if (clean.isEmpty()) "Error: the tool call failed." else "Error: $clean"
    }

    private const val MAX_URL_IN_ERROR = 200
    private const val MAX_FAILURE_CHARS = 300
    private const val MAX_STATUS_ARG_CHARS = 80
    private val FAILURE_WHITESPACE = Regex("\\s+")
}
