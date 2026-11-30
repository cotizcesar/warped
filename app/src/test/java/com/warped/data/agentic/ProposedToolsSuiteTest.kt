package com.warped.data.agentic

import com.google.common.truth.Truth.assertThat
import com.warped.data.grounding.DuckDuckGoSearchRepository
import com.warped.data.grounding.GroundingResult
import com.warped.data.grounding.MultiUrlFetcher
import com.warped.data.grounding.MultiUrlResult
import com.warped.data.grounding.SearchOutcome
import com.warped.data.grounding.WebPageFetcher
import com.warped.data.local.db.dao.ConversationDao
import com.warped.data.local.db.dao.MessageDao
import com.warped.data.local.db.dao.UserMemoryDao
import com.warped.data.local.db.entity.ConversationEntity
import com.warped.data.local.db.entity.MessageEntity
import com.warped.data.local.db.entity.UserMemoryEntity
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.mcp.McpClient
import com.warped.data.mcp.McpRepository
import com.warped.data.mcp.ResolvedMcpTool
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

/**
 * Comprehensive JVM unit test suite covering all proposed tools, UX gates,
 * multi-provider search, weather, and MCP JSON-RPC 2.0 protocol helpers.
 */
class ProposedToolsSuiteTest {

    // ------------------------------------------------------------------
    // 1. UnitConverter (Tier 1 offline)
    // ------------------------------------------------------------------

    @Test
    fun `unit converter converts length, mass, temperature, speed, and data accurately`() {
        assertThat(UnitConverter.convert("10", "km", "mi")).contains("6.2137")
        assertThat(UnitConverter.convert("100", "C", "F")).isEqualTo("100 °C = 212 °F")
        assertThat(UnitConverter.convert("32", "fahrenheit", "celsius")).isEqualTo("32 °F = 0 °C")
        assertThat(UnitConverter.convert("0", "C", "K")).isEqualTo("0 °C = 273.15 K")
        assertThat(UnitConverter.convert("1", "GiB", "MiB")).isEqualTo("1 GiB = 1024 MiB")
        assertThat(UnitConverter.convert("1", "GB", "MB")).isEqualTo("1 GB = 1000 MB")
        assertThat(UnitConverter.convert("100", "km/h", "mph")).contains("62.137")
        assertThat(UnitConverter.convert("2", "kilogramos", "g")).isEqualTo("2 kg = 2000 g")
    }

    @Test
    fun `unit converter rejects incompatible units and invalid values`() {
        assertThat(UnitConverter.convert("10", "km", "kg")).contains("Incompatible")
        assertThat(UnitConverter.convert("25", "C", "m")).contains("Cannot convert between temperature")
        assertThat(UnitConverter.convert("abc", "km", "mi")).contains("Invalid numeric value")
        assertThat(UnitConverter.convert("10", "furlongs", "m")).contains("Unsupported source unit")
    }

    // ------------------------------------------------------------------
    // 2. DevFormatValidator (Tier 1 offline)
    // ------------------------------------------------------------------

    @Test
    fun `dev format validator handles JSON, Base64, JWT, SHA-256, URL, regex, and word count`() {
        assertThat(DevFormatValidator.execute("json_validate", """{"a":1,"b":[true]}"""))
            .contains("Valid JSON")
        assertThat(DevFormatValidator.execute("json_validate", "{bad json"))
            .contains("Error")

        val formatted = DevFormatValidator.execute("json_format", """{"k":"v"}""")
        assertThat(formatted).contains("\n")
        assertThat(formatted).contains("\"k\": \"v\"")

        val b64 = DevFormatValidator.execute("base64_encode", "Warped AI")
        assertThat(b64).isEqualTo("V2FycGVkIEFJ")
        assertThat(DevFormatValidator.execute("base64_decode", b64)).isEqualTo("Warped AI")

        // Standard test JWT: {"alg":"HS256","typ":"JWT"}.{"sub":"123","name":"Cesar"}.sig
        val jwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjMiLCJuYW1lIjoiQ2VzYXIifQ.sig"
        val decodedJwt = DevFormatValidator.execute("jwt_decode", jwt)
        assertThat(decodedJwt).contains("HS256")
        assertThat(decodedJwt).contains("Cesar")
        assertThat(decodedJwt).contains("signature NOT verified")

        assertThat(DevFormatValidator.execute("sha256", "hello"))
            .isEqualTo("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824")

        val encodedUrl = DevFormatValidator.execute("url_encode", "a b&c=1")
        assertThat(encodedUrl).isEqualTo("a+b%26c%3D1")
        assertThat(DevFormatValidator.execute("url_decode", encodedUrl)).isEqualTo("a b&c=1")

        val regexOut = DevFormatValidator.execute("regex_test", "\\d+\n---\nItem 42 and 99")
        assertThat(regexOut).contains("Found 2 match(es)")
        assertThat(regexOut).contains("\"42\"")
        assertThat(regexOut).contains("\"99\"")

        val stats = DevFormatValidator.execute("word_count", "one two\nthree")
        assertThat(stats).contains("Words: 3")
        assertThat(stats).contains("Lines: 2")

        assertThat(DevFormatValidator.execute("unknown_op", "x")).contains("Unsupported operation")
    }

    // ------------------------------------------------------------------
    // 3. AndroidSystemTools pure time/date parsers
    // ------------------------------------------------------------------

    @Test
    fun `android system tool parsers validate timers, alarms, and ISO timestamps`() {
        assertThat(AndroidSystemTools.parseTimerSeconds("300")).isEqualTo(300)
        assertThat(AndroidSystemTools.parseTimerSeconds("5m")).isEqualTo(300)
        assertThat(AndroidSystemTools.parseTimerSeconds("1h30m")).isEqualTo(5400)
        assertThat(AndroidSystemTools.parseTimerSeconds("1h 2m 3s")).isEqualTo(3723)
        assertThat(AndroidSystemTools.parseTimerSeconds("0")).isNull()
        assertThat(AndroidSystemTools.parseTimerSeconds("invalid")).isNull()

        assertThat(AndroidSystemTools.parseAlarmTime("07:30")).isEqualTo(7 to 30)
        assertThat(AndroidSystemTools.parseAlarmTime("23:59")).isEqualTo(23 to 59)
        assertThat(AndroidSystemTools.parseAlarmTime("25:00")).isNull()
        assertThat(AndroidSystemTools.parseAlarmTime("07:60")).isNull()

        assertThat(AndroidSystemTools.parseIsoMillis("2026-11-30T09:00:00Z")).isNotNull()
        assertThat(AndroidSystemTools.parseIsoMillis("2026-11-30T09:00:00")).isNotNull()
        assertThat(AndroidSystemTools.parseIsoMillis("not-a-date")).isNull()
    }

    // ------------------------------------------------------------------
    // 4. OpenMeteoWeatherClient JSON parsers
    // ------------------------------------------------------------------

    @Test
    fun `open-meteo client parses geocoding and 3-day forecast responses`() {
        val weather = OpenMeteoWeatherClient()
        val geoJson = """
            {"results":[{"name":"Bogota","admin1":"Bogota D.C.","country":"Colombia","latitude":4.6097,"longitude":-74.0817}]}
        """.trimIndent()
        val place = weather.parseFirstLocation(geoJson)
        assertThat(place).isNotNull()
        assertThat(place!!.label).isEqualTo("Bogota, Bogota D.C., Colombia")
        assertThat(place.lat).isWithin(0.001).of(4.6097)

        val forecastJson = """
            {
              "current": {
                "temperature_2m": 18.4,
                "apparent_temperature": 17.8,
                "relative_humidity_2m": 65,
                "wind_speed_10m": 11.2,
                "weather_code": 2
              },
              "daily": {
                "time": ["2026-11-30", "2026-12-01", "2026-12-02"],
                "weather_code": [2, 61, 0],
                "temperature_2m_max": [20.0, 18.0, 21.0],
                "temperature_2m_min": [9.0, 10.0, 8.0],
                "precipitation_probability_max": [20, 80, 10]
              }
            }
        """.trimIndent()
        val report = weather.formatWeatherReport(place.label, forecastJson)
        assertThat(report).isNotNull()
        assertThat(report).contains("Weather for Bogota, Bogota D.C., Colombia:")
        assertThat(report).contains("Partly cloudy, 18.4°C")
        assertThat(report).contains("2026-12-01: Rain, 10°C..18°C, rain 80%")
    }

    // ------------------------------------------------------------------
    // 5. MultiProviderWebSearchClient parsers & fallback
    // ------------------------------------------------------------------

    @Test
    fun `multi-provider search parses SearXNG and Brave JSON and falls back to DDG`() = runTest {
        val ddg = mockk<DuckDuckGoSearchRepository>()
        val prefs = mockk<AdvancedPreferences>()
        every { prefs.webSearchProvider } returns flowOf("searxng")
        every { prefs.searxngBaseUrl } returns flowOf("") // unconfigured -> fallback to DDG
        every { prefs.braveSearchApiKey } returns flowOf("")
        coEvery { ddg.search("kotlin", any(), any(), any()) } returns SearchOutcome.ModelOnly(
            MultiUrlResult.AllFailed(GroundingResult.Reason.FETCH_FAILED),
        )

        val client = MultiProviderWebSearchClient(ddg, prefs)

        val searx = client.parseSearxngJson(
            """{"results":[{"url":"https://kotlinlang.org","title":"Kotlin","content":"Modern JVM language"}]}""",
        )
        assertThat(searx).isNotNull()
        assertThat(searx!!.sources).hasSize(1)
        assertThat(searx.sources[0].ogTitle).isEqualTo("Kotlin")
        assertThat(searx.text).contains("https://kotlinlang.org")

        val brave = client.parseBraveJson(
            """{"web":{"results":[{"url":"https://developer.android.com","title":"Android Developers","description":"Official docs"}]}}""",
        )
        assertThat(brave).isNotNull()
        assertThat(brave!!.sources).hasSize(1)
        assertThat(brave.sources[0].url).isEqualTo("https://developer.android.com")

        // Unconfigured SearXNG automatically falls back to DDG
        val fallback = client.search("kotlin", 4096)
        assertThat(fallback.text).isEqualTo(LocalToolLoop.MODEL_ONLY_STRING)
        coVerify(exactly = 1) { ddg.search("kotlin", any(), any(), any()) }
    }

    // ------------------------------------------------------------------
    // 6. MCP Client & Repository protocol + namespacing
    // ------------------------------------------------------------------

    @Test
    fun `mcp client parses JSON and SSE payloads and repository namespaces tool names`() {
        val client = McpClient()

        val direct = client.parseRpcPayload(
            """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"Lights turned on"}]}}""",
        )
        assertThat(direct).isNotNull()
        assertThat(client.extractCallResultText(direct!!)).isEqualTo("Lights turned on")

        val sse = client.parseRpcPayload(
            "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"SSE ok\"}]}}\n\n",
        )
        assertThat(sse).isNotNull()
        assertThat(client.extractCallResultText(sse!!)).isEqualTo("SSE ok")

        assertThat(McpRepository.slugify("Home Assistant!", 1L)).isEqualTo("home_assistant")
        assertThat(McpRepository.slugify("!!!", 7L)).isEqualTo("srv_7")
        assertThat(McpRepository.sanitizeToolName("toggle.light/1")).isEqualTo("toggle_light_1")
        assertThat(McpRepository.isMcpToolName("mcp__home__toggle")).isTrue()
        assertThat(LocalToolLoop.mapToolCallName("mcp__home__toggle")).isEqualTo("mcp__home__toggle")
        assertThat(LocalToolLoop.mapToolCallName("mcp__bad name!")).isNull()
        assertThat(LocalToolLoop.riskLevelFor("mcp__home__toggle")).isEqualTo(ToolRiskLevel.ACTION)
    }

    // ------------------------------------------------------------------
    // 7. ToolConfirmationGate (Ask before running)
    // ------------------------------------------------------------------

    @Test
    fun `confirmation gate fails closed without UI, approves or declines interactively, and cancels cleanly`() = runTest {
        val gate = ToolConfirmationGate()

        // Without attached UI, fail closed (false)
        assertThat(gate.requestApproval("memory_save", "Saving…", "key=city")).isFalse()

        // With UI attached, suspends until user responds
        gate.setUiAttached(true)
        val approvedDeferred = async {
            gate.requestApproval("memory_save", "Saving…", "key=city")
        }
        yield()
        val pending = gate.pending.value
        assertThat(pending).isNotNull()
        assertThat(pending!!.toolName).isEqualTo("memory_save")
        gate.respond(pending.id, approved = true)
        assertThat(approvedDeferred.await()).isTrue()
        assertThat(gate.pending.value).isNull()

        // Cancel clears pending and declines
        val cancelledDeferred = async {
            gate.requestApproval("open_maps", "Opening Maps…", "query=Bogota")
        }
        yield()
        assertThat(gate.pending.value).isNotNull()
        gate.cancelPending()
        assertThat(cancelledDeferred.await()).isFalse()
        assertThat(gate.pending.value).isNull()
    }

    // ------------------------------------------------------------------
    // 8. ToolRegistry full matrix & MCP dynamic schemas
    // ------------------------------------------------------------------

    @Test
    fun `tool registry exposes extended offline, android, clipboard, image gen, and dynamic MCP tools`() {
        val mcpTool = ResolvedMcpTool(
            fullName = "mcp__home__set_temp",
            serverId = 1L,
            serverName = "Home",
            serverUrl = "http://192.168.1.10:8080/mcp",
            authHeader = null,
            remoteToolName = "set_temp",
            description = "[MCP: Home] Set thermostat",
            inputSchemaJson = """{"type":"object","properties":{"celsius":{"type":"number"}},"required":["celsius"]}""",
        )
        val avail = ToolAvailability(
            webToolsEnabled = true,
            hasAttachedDocument = false,
            libraryEnabled = false,
            offlineToolsEnabled = true,
            extendedOfflineToolsEnabled = true,
            androidActionsEnabled = true,
            imageGenAvailable = true,
            clipboardEnabled = true,
            mcpTools = listOf(mcpTool),
        )
        val specs = ToolRegistry.activeSpecs(avail)
        val names = specs.map { it.name }
        assertThat(names).containsAtLeast(
            LocalToolLoop.TOOL_WEB_SEARCH,
            LocalToolLoop.TOOL_GET_WEATHER,
            LocalToolLoop.TOOL_CONVERT_UNITS,
            LocalToolLoop.TOOL_MEMORY_SAVE,
            LocalToolLoop.TOOL_MEMORY_SEARCH,
            LocalToolLoop.TOOL_SEARCH_HISTORY,
            LocalToolLoop.TOOL_FORMAT_VALIDATE,
            LocalToolLoop.TOOL_DEVICE_STATUS,
            LocalToolLoop.TOOL_GENERATE_IMAGE,
            LocalToolLoop.TOOL_SET_ALARM_TIMER,
            LocalToolLoop.TOOL_CREATE_CALENDAR,
            LocalToolLoop.TOOL_OPEN_MAPS,
            LocalToolLoop.TOOL_DRAFT_EMAIL,
            LocalToolLoop.TOOL_READ_CLIPBOARD,
            LocalToolLoop.TOOL_COPY_CLIPBOARD,
            "mcp__home__set_temp",
        )

        // Verify multi-param JSON schema & raw MCP schema serialization
        val openAiJson = ToolRegistry.openAiToolsJson(avail)
        val arr = Json.parseToJsonElement(openAiJson).jsonArray
        val convertObj = arr.first {
            it.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content == "convert_units"
        }.jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject
        assertThat(convertObj["required"]!!.jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("value", "from_unit", "to_unit")

        val mcpObj = arr.first {
            it.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content == "mcp__home__set_temp"
        }.jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject
        assertThat(mcpObj["properties"]!!.jsonObject).containsKey("celsius")
    }

    // ------------------------------------------------------------------
    // 9. UnifiedToolExecutor end-to-end with Memory, History & Confirmation
    // ------------------------------------------------------------------

    @Test
    fun `unified executor enforces confirmation gate for memory_save and runs offline tools`() = runTest {
        val ddg = mockk<DuckDuckGoSearchRepository>(relaxed = true)
        val multi = mockk<MultiUrlFetcher>(relaxed = true)
        val net = mockk<WebPageFetcher>()
        every { net.hasValidatedInternet() } returns false

        val stored = mutableMapOf<String, UserMemoryEntity>()
        val memDao = mockk<UserMemoryDao>()
        coEvery { memDao.findByKey(any()) } answers { stored[firstArg()] }
        coEvery { memDao.upsert(any()) } answers {
            val e = firstArg<UserMemoryEntity>()
            stored[e.memoryKey] = e.copy(id = 1L)
            1L
        }
        coEvery { memDao.getAll() } answers { stored.values.toList() }

        val msgDao = mockk<MessageDao>()
        val convDao = mockk<ConversationDao>()
        coEvery { msgDao.searchByContent("%warped%", 12) } returns listOf(
            MessageEntity(id = 1L, conversationId = 5L, role = "user", content = "Warped runs Gemma 4", createdAt = 1_700_000_000_000L),
        )
        coEvery { convDao.getById(5L) } returns ConversationEntity(
            id = 5L,
            title = "Local Models",
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L,
            providerType = "LITE_RT_LM",
            endpointId = 0L,
            modelId = "gemma-4",
            systemPrompt = null,
        )

        val prefs = mockk<AdvancedPreferences>()
        every { prefs.requireToolConfirmation } returns flowOf(true)
        every { prefs.clipboardToolsEnabled } returns flowOf(false)

        val gate = ToolConfirmationGate()
        val executor = UnifiedToolExecutor(
            ddg = ddg,
            multiUrlFetcher = multi,
            webPageFetcher = net,
            retrieveContextUseCase = mockk(relaxed = true),
            multiSearch = MultiProviderWebSearchClient(ddg, prefs),
            memoryRepository = UserMemoryRepository(memDao),
            chatHistorySearch = ChatHistorySearchTool(msgDao, convDao),
            androidSystemTools = mockk(relaxed = true),
            weatherClient = OpenMeteoWeatherClient(),
            mcpRepository = mockk(relaxed = true),
            imageGenerationEngine = mockk(relaxed = true),
            confirmationGate = gate,
            advancedPreferences = prefs,
        )
        val ctx = UnifiedToolExecutor.ExecutionContext(contextSize = 4096, webToolsAllowed = false)

        // READ_ONLY tools execute immediately without confirmation
        val unitOut = executor.execute(
            LocalToolLoop.TOOL_CONVERT_UNITS,
            mapOf("value" to "10", "from_unit" to "km", "to_unit" to "mi"),
            ctx,
        )
        assertThat(unitOut.text).contains("6.2137")

        val fmtOut = executor.execute(
            LocalToolLoop.TOOL_FORMAT_VALIDATE,
            mapOf("operation" to "sha256", "payload" to "hello"),
            ctx,
        )
        assertThat(fmtOut.text).startsWith("2cf24dba")

        val histOut = executor.execute(
            LocalToolLoop.TOOL_SEARCH_HISTORY,
            mapOf("query" to "warped"),
            ctx,
        )
        assertThat(histOut.text).contains("Local Models")
        assertThat(histOut.text).contains("Gemma 4")

        // ACTION tool (`memory_save`) is blocked when UI is not attached (fail-closed)
        val declined = executor.execute(
            LocalToolLoop.TOOL_MEMORY_SAVE,
            mapOf("key" to "home_city", "fact" to "Bogota"),
            ctx,
        )
        assertThat(declined.text).isEqualTo(LocalToolLoop.USER_DECLINED_STRING)
        assertThat(stored).isEmpty()

        // ACTION tool succeeds once user approves via ToolConfirmationGate
        gate.setUiAttached(true)
        val saveDeferred = async {
            executor.execute(
                LocalToolLoop.TOOL_MEMORY_SAVE,
                mapOf("key" to "home_city", "fact" to "Bogota"),
                ctx,
            )
        }
        yield()
        gate.respond(gate.pending.value!!.id, approved = true)
        val saved = saveDeferred.await()
        assertThat(saved.text).contains("Saved memory [home_city]: Bogota")

        // READ_ONLY `memory_search` retrieves saved fact offline
        val searched = executor.execute(
            LocalToolLoop.TOOL_MEMORY_SEARCH,
            mapOf("query" to "city"),
            ctx,
        )
        assertThat(searched.text).contains("Bogota")
    }

    // ------------------------------------------------------------------
    // 10. E2E Audit Regression Tests
    // ------------------------------------------------------------------

    @Test
    fun `audit regressions - parseToolArgs preserves quoted numbers, nested MCP JSON, UnitConverter bit vs byte and thousands, confirmation ref-count, octet-stream md, and Gemma 4 channel tags`() = runTest {
        // C1: Quoted strings stay String, unquoted numbers coerce cleanly in validateArgs & executor
        val parsedQuoted = parseToolArgs("""{"value":"100","from_unit":"km","to_unit":"mi"}""")
        assertThat(parsedQuoted?.get("value")).isEqualTo("100")
        assertThat(LocalToolLoop.validateArgs("convert_units", parsedQuoted!!)).isNull()

        val parsedUnquoted = parseToolArgs("""{"value":100,"from_unit":"km","to_unit":"mi"}""")
        assertThat(parsedUnquoted?.get("value")).isEqualTo(100L)
        assertThat(LocalToolLoop.validateArgs("convert_units", parsedUnquoted!!)).isNull()

        // Nested MCP object/array preserved as Map/List (not stringified)
        val nested = parseToolArgs("""{"filter":{"active":true},"tags":["a","b"]}""")
        assertThat(nested?.get("filter")).isInstanceOf(Map::class.java)
        assertThat(nested?.get("tags")).isInstanceOf(List::class.java)

        // C10: bit ('b') vs byte ('B') and comma thousands separator ('1,000')
        assertThat(UnitConverter.convert("8", "b", "B")).isEqualTo("8 bit = 1 B")
        assertThat(UnitConverter.convert("1,000", "m", "km")).isEqualTo("1000 m = 1 km")
        assertThat(UnitConverter.convert("12,5", "km", "m")).isEqualTo("12.5 km = 12500 m")

        // C5: ToolConfirmationGate reference counting survives NavHost crossfade
        val gate = ToolConfirmationGate()
        gate.setUiAttached(true) // incoming ChatScreen attaches
        gate.setUiAttached(true) // second ChatScreen attaches during crossfade
        gate.setUiAttached(false) // outgoing ChatScreen disposes — incoming still attached!
        val approval = async { gate.requestApproval("memory_save", "Saving…", "key=a") }
        yield()
        assertThat(gate.pending.value).isNotNull()
        gate.respond(gate.pending.value!!.id, true)
        assertThat(approval.await()).isTrue()

        // DocumentReader allows .md/.txt even when SAF reports application/octet-stream
        assertThat(com.warped.data.grounding.DocumentReader.gate("application/octet-stream", "notes.md")).isTrue()
        assertThat(com.warped.data.grounding.DocumentReader.gate("application/octet-stream", "photo.bin")).isFalse()

        // read_text_file validates non-blank filename
        assertThat(LocalToolLoop.validateArgs(LocalToolLoop.TOOL_READ_TEXT, mapOf("filename" to "doc.md"))).isNull()

        // ThinkStripFilter buffers split <think> / </think> tags across chunks
        val filter = com.warped.data.remote.provider.ThinkStripFilter()
        val combined = listOf("Hello ", "<th", "ink>secret", " plan</th", "ink>world").joinToString("") {
            filter.filterDelta(it)
        } + filter.flush()
        assertThat(combined).isEqualTo("Hello world")

        // ThinkBlockParser parses Gemma 4 <|channel>thought\n...<channel|> blocks
        val (cleanG4, thinkG4) = com.warped.ui.chat.parseThinkBlocks(
            "<|channel>thought\nCompute 2+2\n<channel|>The answer is 4.",
            enabled = true,
        )
        assertThat(cleanG4).isEqualTo("The answer is 4.")
        assertThat(thinkG4).isEqualTo("Compute 2+2")
    }
}
