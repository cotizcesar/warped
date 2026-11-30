package com.warped.data.local.musicgen

import com.warped.data.local.imagegen.L10n
import java.io.File

/**
 * Verified, publicly downloadable (ungated) on-device neural music generation
 * bundles powered by Meta MusicGen Small on ONNX Runtime Android (32 kHz audio).
 *
 * Tiers range from compact 475 MB Q4 to the 986 MB Master bundle combining the
 * full-precision FP32 T5 text encoder, INT8 4-codebook decoder, and lossless
 * FP32 32 kHz EnCodec vocoder (eliminating quantized cymbal/reverb artifacts).
 */
object MusicBundles {

    data class BundleFile(val path: String, val bytes: Long)

    data class Bundle(
        val id: String,
        val displayName: String,
        val repo: String,
        val textEncoderFile: String,
        val decoderFile: String,
        val encodecFile: String,
        val files: List<BundleFile>,
        val sampleRate: Int = 32_000,
        val frameRate: Int = 50,
        val numCodebooks: Int = 4,
        val license: String = "CC-BY-NC-4.0",
        val licenseUrl: String = "https://huggingface.co/facebook/musicgen-small",
        val tagline: L10n,
    ) {
        val totalBytes: Long get() = files.sumOf { it.bytes }
    }

    private val COMMON_METADATA_FILES = listOf(
        BundleFile("config.json", 7_796L),
        BundleFile("generation_config.json", 224L),
        BundleFile("tokenizer.json", 2_422_191L),
    )

    private val TEXT_ENCODER_INT8 = BundleFile("onnx/text_encoder_int8.onnx", 110_027_935L)
    private val TEXT_ENCODER_FP32 = BundleFile("onnx/text_encoder.onnx", 438_689_759L)
    private val DECODER_Q4 = BundleFile("onnx/decoder_model_merged_q4.onnx", 302_373_739L)
    private val DECODER_INT8 = BundleFile("onnx/decoder_model_merged_int8.onnx", 426_777_507L)
    private val ENCODEC_INT8 = BundleFile("onnx/encodec_decode_int8.onnx", 59_796_619L)
    private val ENCODEC_FP32 = BundleFile("onnx/encodec_decode.onnx", 118_056_304L)

    /** Highest fidelity: FP32 T5 text encoder + INT8 decoder + lossless FP32 32 kHz EnCodec. */
    val MUSICGEN_MASTER = Bundle(
        id = "musicgen-small-master",
        displayName = "MusicGen Small (Master FP32)",
        repo = "Xenova/musicgen-small",
        textEncoderFile = TEXT_ENCODER_FP32.path,
        decoderFile = DECODER_INT8.path,
        encodecFile = ENCODEC_FP32.path,
        files = COMMON_METADATA_FILES + listOf(TEXT_ENCODER_FP32, DECODER_INT8, ENCODEC_FP32),
        tagline = L10n(
            "Maximum fidelity · 986 MB · FP32 T5 + INT8 decoder + lossless FP32 EnCodec",
            "Máxima fidelidad · 986 MB · T5 FP32 + decoder INT8 + EnCodec FP32 sin pérdida",
        ),
    )

    /** Studio sweet-spot: INT8 text/decoder paired with lossless FP32 32 kHz EnCodec vocoder. */
    val MUSICGEN_INT8 = Bundle(
        id = "musicgen-small-int8",
        displayName = "MusicGen Small (INT8 + FP32 EnCodec)",
        repo = "Xenova/musicgen-small",
        textEncoderFile = TEXT_ENCODER_INT8.path,
        decoderFile = DECODER_INT8.path,
        encodecFile = ENCODEC_FP32.path,
        files = COMMON_METADATA_FILES + listOf(TEXT_ENCODER_INT8, DECODER_INT8, ENCODEC_FP32),
        tagline = L10n(
            "Studio 657 MB · INT8 decoder + lossless FP32 32 kHz vocoder for clean highs",
            "Estudio 657 MB · decoder INT8 + vocoder FP32 32 kHz para agudos limpios",
        ),
    )

    /** Compact & fast: Q4 decoder + INT8 text/EnCodec (475 MB). */
    val MUSICGEN_Q4 = Bundle(
        id = "musicgen-small-q4",
        displayName = "MusicGen Small (Q4 Fast)",
        repo = "Xenova/musicgen-small",
        textEncoderFile = TEXT_ENCODER_INT8.path,
        decoderFile = DECODER_Q4.path,
        encodecFile = ENCODEC_INT8.path,
        files = COMMON_METADATA_FILES + listOf(TEXT_ENCODER_INT8, DECODER_Q4, ENCODEC_INT8),
        tagline = L10n(
            "Compact 475 MB Meta MusicGen · fast 32 kHz music & beats offline",
            "Meta MusicGen compacto de 475 MB · música y ritmos 32 kHz rápidos sin internet",
        ),
    )

    /** Ordered highest quality first so UI and fallback selection prefer best fidelity. */
    val ALL: List<Bundle> = listOf(
        MUSICGEN_MASTER,
        MUSICGEN_INT8,
        MUSICGEN_Q4,
    )

    fun byId(id: String): Bundle? = ALL.firstOrNull { it.id == id }

    fun safePath(relative: String): String {
        require(!relative.startsWith("/") && relative.split('/').none { it == ".." || it.isEmpty() }) {
            "Unsafe music bundle path: $relative"
        }
        return relative
    }

    fun isComplete(bundle: Bundle, dir: File): Boolean =
        bundle.files.all { spec ->
            val f = File(dir, safePath(spec.path))
            f.isFile && f.length() == spec.bytes
        }

    fun resolveUrl(bundle: Bundle, path: String): String =
        "https://huggingface.co/${bundle.repo}/resolve/main/${safePath(path)}"
}
