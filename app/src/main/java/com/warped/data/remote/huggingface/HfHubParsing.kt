package com.warped.data.remote.huggingface

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Hugging Face Hub search for LiteRT-LM repos beyond the curated catalog.
 *
 * Endpoints (public, no auth):
 * - `GET /api/models?filter=litert-lm&search=<q>&sort=downloads&direction=-1&limit=30
 *    &expand[]=downloads&expand[]=likes&expand[]=gated&expand[]=lastModified&expand[]=tags&expand[]=cardData`
 * - `GET /api/models/{repo}/tree/main?recursive=true` — exact file sizes.
 *
 * Everything in this file is pure (no Android) so it is JVM unit-tested.
 */
const val HF_BASE_URL = "https://huggingface.co"
const val HF_SEARCH_LIMIT = 30
const val LITERTLM_EXTENSION = ".litertlm"
const val GGUF_EXTENSION = ".gguf"
private val GGUF_SHARD_REGEX = Regex("""-\d{5}-of-\d{5}\.gguf$""", RegexOption.IGNORE_CASE)

/** Gating mode of a repo: `gated` is `false`, `"auto"`, `"manual"` (or legacy `true`). */
enum class HfGate { NONE, AUTO, MANUAL }

data class HfRepoSummary(
    val id: String,
    val downloads: Long,
    val likes: Long,
    val license: String?,
    val gate: HfGate,
    /** ISO-8601 timestamp as returned by the Hub, e.g. `2026-11-20T06:46:34.000Z`. */
    val lastModified: String?,
) {
    /** Gated repos need an accepted license + token; the download pipeline sends none. */
    val isGated: Boolean get() = gate != HfGate.NONE
}

data class HfModelFile(
    /** Repo-relative path (may contain `/` for files in sub-folders). */
    val path: String,
    val sizeBytes: Long,
) {
    val fileName: String get() = path.substringAfterLast('/')
}

@Serializable
internal data class HfModelSummaryDto(
    val id: String = "",
    val downloads: Long = 0,
    val likes: Long = 0,
    val gated: JsonElement? = null,
    val lastModified: String? = null,
    val tags: List<String> = emptyList(),
    val cardData: JsonObject? = null,
)

@Serializable
internal data class HfLfsDto(val size: Long = 0)

@Serializable
internal data class HfTreeEntryDto(
    val type: String = "",
    val path: String = "",
    val size: Long = 0,
    val lfs: HfLfsDto? = null,
)

internal val hfJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/** Maps the polymorphic `gated` field (false | "auto" | "manual" | true). */
internal fun parseGate(element: JsonElement?): HfGate {
    val primitive = element as? JsonPrimitive ?: return HfGate.NONE
    primitive.booleanOrNull?.let { return if (it) HfGate.MANUAL else HfGate.NONE }
    return when (primitive.contentOrNull?.lowercase()) {
        null, "", "false" -> HfGate.NONE
        "auto" -> HfGate.AUTO
        else -> HfGate.MANUAL
    }
}

/** License from `cardData.license`, falling back to the `license:<id>` tag. */
internal fun parseLicense(dto: HfModelSummaryDto): String? {
    val fromCard = (dto.cardData?.get("license") as? JsonPrimitive)?.contentOrNull
    if (!fromCard.isNullOrBlank()) return fromCard
    return dto.tags.firstOrNull { it.startsWith("license:") }
        ?.removePrefix("license:")
        ?.takeIf { it.isNotBlank() }
}

/** Parses a `/api/models` search response. Throws on malformed JSON. */
fun parseHfSearchResponse(body: String): List<HfRepoSummary> =
    hfJson.decodeFromString<List<HfModelSummaryDto>>(body)
        .filter { it.id.isNotBlank() }
        .map { dto ->
            HfRepoSummary(
                id = dto.id,
                downloads = dto.downloads,
                likes = dto.likes,
                license = parseLicense(dto),
                gate = parseGate(dto.gated),
                lastModified = dto.lastModified,
            )
        }

/**
 * Parses a `/tree/main` listing and keeps only downloadable `.litertlm`
 * files (case-insensitive, files only, non-empty), smallest first.
 * Uses the LFS size when present — the plain `size` is exact for LFS files
 * too, but the LFS record is authoritative.
 */
fun parseLitertlmFiles(body: String): List<HfModelFile> =
    hfJson.decodeFromString<List<HfTreeEntryDto>>(body)
        .asSequence()
        .filter { it.type == "file" && isLitertlmPath(it.path) }
        .map { HfModelFile(path = it.path, sizeBytes = it.lfs?.size?.takeIf { s -> s > 0 } ?: it.size) }
        .filter { it.sizeBytes > 0 }
        .sortedBy { it.sizeBytes }
        .toList()

fun isLitertlmPath(path: String): Boolean =
    path.isNotBlank() && !path.endsWith("/") && path.lowercase().endsWith(LITERTLM_EXTENSION)

/** Single-file downloadable GGUF weights (excludes mmproj vision projectors and multi-part shards). */
fun isGgufPath(path: String): Boolean {
    if (path.isBlank() || path.endsWith("/")) return false
    val low = path.lowercase()
    if (!low.endsWith(GGUF_EXTENSION)) return false
    if ("mmproj" in low) return false
    if (GGUF_SHARD_REGEX.containsMatchIn(low)) return false
    return true
}

fun isDownloadableModelPath(path: String): Boolean =
    isLitertlmPath(path) || isGgufPath(path)

/** Parses `/tree/main` keeping both `.litertlm` and single-file `.gguf` weights, smallest first. */
fun parseDownloadableModelFiles(body: String): List<HfModelFile> =
    hfJson.decodeFromString<List<HfTreeEntryDto>>(body)
        .asSequence()
        .filter { it.type == "file" && isDownloadableModelPath(it.path) }
        .map { HfModelFile(path = it.path, sizeBytes = it.lfs?.size?.takeIf { s -> s > 0 } ?: it.size) }
        .filter { it.sizeBytes > 0 }
        .sortedBy { it.sizeBytes }
        .toList()

/** Query parameters for the search call (pure so the URL shape is tested). */
fun hfSearchUrl(query: String): String = hfSearchUrl(query, filter = "litert-lm")

fun hfGgufSearchUrl(query: String): String = hfSearchUrl(query, filter = "gguf")

private fun hfSearchUrl(query: String, filter: String): String {
    val q = query.trim()
    val sb = StringBuilder("$HF_BASE_URL/api/models?filter=$filter&sort=downloads&direction=-1&limit=$HF_SEARCH_LIMIT")
    if (q.isNotEmpty()) sb.append("&search=").append(encodeQueryComponent(q))
    listOf("downloads", "likes", "gated", "lastModified", "tags", "cardData").forEach {
        sb.append("&expand%5B%5D=").append(it)
    }
    return sb.toString()
}

fun hfTreeUrl(repoId: String): String =
    "$HF_BASE_URL/api/models/${encodePath(repoId)}/tree/main?recursive=true"

/** Same URL the curated catalog builds for the download worker. */
fun hfResolveUrl(repoId: String, path: String): String =
    "$HF_BASE_URL/${encodePath(repoId)}/resolve/main/${encodePath(path)}"

private fun encodeQueryComponent(value: String): String =
    java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

private fun encodePath(path: String): String =
    path.split("/").joinToString("/") { encodeQueryComponent(it) }

/** `2026-11-20T06:46:34.000Z` → `2026-11-20`; null-safe. */
fun shortDate(iso: String?): String? = iso?.takeIf { it.length >= 10 }?.substring(0, 10)

