package com.warped.data.remote.huggingface

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class HfHubParsingTest {

    // Trimmed real responses (curl, 2026-11-27).
    private val searchBody = """
        [{"_id":"69c4","id":"litert-community/gemma-4-E2B-it-litert-lm",
          "cardData":{"license":"apache-2.0","tags":["litert-lm"]},"gated":false,
          "lastModified":"2026-11-20T06:46:34.000Z","likes":563,"downloads":1586284,
          "tags":["litert-lm","license:apache-2.0"]},
         {"_id":"67d0","id":"litert-community/Gemma3-1B-IT","gated":"auto",
          "likes":1252,"downloads":11466,"tags":["litert-lm","license:gemma"],"trendingScore":16},
         {"_id":"x","id":"someone/manual-gated","gated":"manual","tags":[]},
         {"_id":"y","id":"","downloads":5}]
    """.trimIndent()

    @Test
    fun `search response maps metadata, license and gating`() {
        val repos = parseHfSearchResponse(searchBody)
        assertThat(repos.map { it.id }).containsExactly(
            "litert-community/gemma-4-E2B-it-litert-lm",
            "litert-community/Gemma3-1B-IT",
            "someone/manual-gated",
        ).inOrder()

        val first = repos[0]
        assertThat(first.downloads).isEqualTo(1_586_284)
        assertThat(first.likes).isEqualTo(563)
        assertThat(first.license).isEqualTo("apache-2.0")
        assertThat(first.gate).isEqualTo(HfGate.NONE)
        assertThat(first.isGated).isFalse()
        assertThat(shortDate(first.lastModified)).isEqualTo("2026-11-20")

        // License falls back to the license: tag when cardData is absent.
        assertThat(repos[1].license).isEqualTo("gemma")
        assertThat(repos[1].gate).isEqualTo(HfGate.AUTO)
        assertThat(repos[1].isGated).isTrue()
        assertThat(repos[1].lastModified).isNull()

        assertThat(repos[2].gate).isEqualTo(HfGate.MANUAL)
        assertThat(repos[2].license).isNull()
    }

    @Test
    fun `legacy boolean gated true is treated as gated`() {
        val repos = parseHfSearchResponse("""[{"id":"a/b","gated":true}]""")
        assertThat(repos.single().isGated).isTrue()
    }

    @Test
    fun `empty search response yields empty list`() {
        assertThat(parseHfSearchResponse("[]")).isEmpty()
    }

    @Test
    fun `malformed search response throws`() {
        assertThrows<IllegalArgumentException> { parseHfSearchResponse("""{"error":"Invalid"}""") }
    }

    @Test
    fun `tree listing keeps only litertlm files with exact sizes, smallest first`() {
        val body = """
            [{"type":"file","oid":"a","size":2560,"path":".gitattributes"},
             {"type":"file","oid":"b","size":16916,"path":"README.md"},
             {"type":"file","size":2340870772,"lfs":{"oid":"c","size":2340870772,"pointerSize":135},"path":"gemma-4-E2B-it-gpu.litertlm"},
             {"type":"file","size":584417280,"lfs":{"oid":"d","size":584417280},"path":"gemma3-1b-it-int4.litertlm"},
             {"type":"file","size":554661243,"path":"gemma3-1b-it-int4.task"},
             {"type":"directory","size":0,"path":"weights.litertlm"},
             {"type":"file","size":690143232,"path":"sub/Gemma3-1B-IT_q4_SM8550.LITERTLM"},
             {"type":"file","size":0,"path":"empty.litertlm"}]
        """.trimIndent()
        val files = parseLitertlmFiles(body)
        assertThat(files.map { it.path }).containsExactly(
            "gemma3-1b-it-int4.litertlm",
            "sub/Gemma3-1B-IT_q4_SM8550.LITERTLM",
            "gemma-4-E2B-it-gpu.litertlm",
        ).inOrder()
        assertThat(files.first().sizeBytes).isEqualTo(584_417_280)
        assertThat(files[2].sizeBytes).isEqualTo(2_340_870_772)
        assertThat(files[1].fileName).isEqualTo("Gemma3-1B-IT_q4_SM8550.LITERTLM")
    }

    @Test
    fun `litertlm path filter`() {
        assertThat(isLitertlmPath("model.litertlm")).isTrue()
        assertThat(isLitertlmPath("dir/Model.LiteRtLm")).isTrue()
        assertThat(isLitertlmPath("model.task")).isFalse()
        assertThat(isLitertlmPath("model.litertlm.json")).isFalse()
        assertThat(isLitertlmPath("")).isFalse()
    }

    @Test
    fun `urls match the verified Hub endpoints`() {
        val url = hfSearchUrl("  gemma 3 ")
        assertThat(url).startsWith(
            "https://huggingface.co/api/models?filter=litert-lm&sort=downloads&direction=-1&limit=30"
        )
        assertThat(url).contains("&search=gemma%203")
        assertThat(url).contains("&expand%5B%5D=gated")
        assertThat(url).contains("&expand%5B%5D=lastModified")
        assertThat(hfSearchUrl("")).doesNotContain("search=")

        assertThat(hfTreeUrl("litert-community/Gemma3-1B-IT"))
            .isEqualTo("https://huggingface.co/api/models/litert-community/Gemma3-1B-IT/tree/main?recursive=true")
        assertThat(hfResolveUrl("org/repo", "sub/my model.litertlm"))
            .isEqualTo("https://huggingface.co/org/repo/resolve/main/sub/my%20model.litertlm")
    }
}
