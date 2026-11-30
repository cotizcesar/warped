package com.warped.domain.model

import java.time.Instant
import java.util.UUID

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: Role,
    val content: String,
    val tokenCount: Int = 0,
    val createdAt: Instant = Instant.now(),
    val reasoning: String? = null,
    val stats: String? = null,
    val imageUris: List<String> = emptyList(), // base64 data URLs
    // Phase 50 (WEB-06): ephemeral grounding state — never persisted to Room
    // (EntityMappers maps field-by-field, no migration).
    val groundedSources: List<String> = emptyList(),
    // Phase 53 (SRC-01/02): ephemeral per-source details (url + text + status)
    // hydrated from the grounded_sources table on history load. groundedSources
    // stays as the ephemeral render list; no source columns on MessageEntity.
    val groundedSourceDetails: List<GroundedSource> = emptyList(),
    // Quick-task (image-grid): ephemeral http(s) image URLs fused from the
    // search `images[]` array on image-intent turns. Render-only, like its
    // siblings — never a Room column (EntityMappers maps field-by-field).
    val groundedImages: List<String> = emptyList(),
    val modelOnlyNotice: ModelOnlyNotice? = null,
    // Phase 52 (FETCH-02): attempted-URL count behind an all-fail banner so
    // the copy pluralizes for M > 1. Ephemeral, same as its siblings.
    val modelOnlySourceCount: Int = 1,
    // Phase 68 (VMSG-06): voice-message metadata — Room-PERSISTED (unlike
    // the ephemeral grounding siblings above), hydrated into domain on
    // history load. transcript is Phase-69-owned (VMSG-07): write-never and
    // render-never in Phase 68, NULL = no transcript yet.
    val audioPath: String? = null,
    val audioDurationMs: Long = 0,
    val transcript: String? = null,
    /** Collapsible per-turn tool-call audit trace rendered above assistant answers. */
    val toolCalls: List<ToolCallRecord> = emptyList(),
)

/** Structured summary of a single tool invocation for collapsible UI cards. */
data class ToolCallRecord(
    val toolName: String,
    val displayTitle: String,
    val argumentsSummary: String,
    val resultSummary: String,
    val failed: Boolean = false,
    val generatedImageDataUrl: String? = null,
    val generatedAudioPath: String? = null,
    val generatedAudioDurationMs: Long = 0L,
)

/** Phase 50 (WEB-06): why a grounded turn fell back to the model-only path. */
enum class ModelOnlyNotice {
    OFFLINE,
    FETCH_FAILED,
    /**
     * Phase 57 (57-02): the endpoint rejected `tools[]` — the loop retried
     * once without tools and the turn completed model-only (actionable
     * copy, English). Never OFFLINE so `retryGrounding` stays OFFLINE-only.
     */
    TOOLS_UNSUPPORTED,
}
