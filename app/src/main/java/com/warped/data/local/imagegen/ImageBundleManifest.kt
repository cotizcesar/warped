package com.warped.data.local.imagegen

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Portable on-device text-to-image bundle ("word-image-litert-v1"): a
 * declarative graph plan. The diffusion scheduler is baked into small
 * graphs, so the app only needs a generic executor: create the external
 * tensors (tokens, Gaussian noise, constants), then run each action (one
 * LiteRT graph + signature) in order, wiring named tensors between them.
 */
@Serializable
data class ImageBundleManifest(
    val format: String,
    val modelId: String = "",
    val width: Int,
    val height: Int,
    val steps: Int = 1,
    val compiled: Boolean = false,
    val externals: List<External>,
    val actions: List<Action>,
    val output: String,
    val files: Map<String, FileSpec> = emptyMap(),
) {
    @Serializable
    data class External(
        val tensor: String,
        val kind: String, // tokens | mask | normal | constant
        val shape: List<Int>,
        val dtype: String,
        val tokenizer: String? = null,
        val path: String? = null,
    )

    @Serializable
    data class Action(
        val model: String,
        val signature: String,
        val inputs: List<Binding>,
        val outputs: List<OutputSpec>,
        val phase: String = "",
        val step: Int = 0,
    )

    @Serializable
    data class Binding(val name: String, val tensor: String)

    @Serializable
    data class OutputSpec(val name: String, val tensor: String, val dtype: String, val shape: List<Int>)

    @Serializable
    data class FileSpec(val bytes: Long, val sha256: String)

    companion object {
        const val FORMAT = "word-image-litert-v1"
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): ImageBundleManifest = json.decodeFromString(serializer(), text)
    }
}

/** CLIP tokenizer spec shipped next to the bundle (tokenizer0/bpe.json). */
@Serializable
data class ClipTokenizerSpec(
    val kind: String,
    val vocab: Map<String, Int>,
    val merges: List<String>,
    val length: Int,
    val pad: Int,
    val bos: Int,
    val eos: Int,
    val prefix: String = "",
    val suffix: String = "",
    val specialTokens: List<SpecialToken> = emptyList(),
    val fixtures: List<Fixture> = emptyList(),
) {
    @Serializable
    data class SpecialToken(val text: String, val id: Int)

    @Serializable
    data class Fixture(val prompt: String, val ids: List<Int>, @SerialName("mask") val mask: List<Int> = emptyList())

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): ClipTokenizerSpec = json.decodeFromString(serializer(), text)
    }
}
