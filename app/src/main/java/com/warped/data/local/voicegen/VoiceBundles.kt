package com.warped.data.local.voicegen

import com.warped.data.local.imagegen.L10n
import java.io.File

/**
 * Verified, publicly downloadable (ungated) on-device neural voice synthesis
 * bundles running on ONNX Runtime Android (16 KB ELF aligned).
 */
object VoiceBundles {

    enum class Architecture(val label: String) {
        SUPERTONIC("ONNX · Flow"),
        MMS_VITS("ONNX · VITS"),
    }

    data class BundleFile(val path: String, val bytes: Long)

    data class VoiceStyle(
        val id: String,
        val name: L10n,
        val gender: String,
        val timbre: L10n,
    )

    data class Bundle(
        val id: String,
        val displayName: String,
        val repo: String,
        val architecture: Architecture,
        val files: List<BundleFile>,
        val languages: List<String>,
        val defaultLang: String,
        val sampleRate: Int,
        val styles: List<VoiceStyle>,
        val license: String,
        val licenseUrl: String,
        val tagline: L10n,
        /** Relative path to the VITS `.onnx` graph (used by [Architecture.MMS_VITS]). */
        val vitsModelFile: String = "onnx/model_quantized.onnx",
    ) {
        val totalBytes: Long get() = files.sumOf { it.bytes }
    }

    /** 10 studio voice styles bundled with Supertonic 2 & Supertonic 3. */
    val SUPERTONIC_STYLES: List<VoiceStyle> = listOf(
        VoiceStyle("F1", L10n("Aria (F1)", "Aria (F1)"), "F", L10n("Warm, clear narrator", "Narradora cálida y clara")),
        VoiceStyle("F2", L10n("Luna (F2)", "Luna (F2)"), "F", L10n("Soft, calm & gentle", "Suave, calmada y serena")),
        VoiceStyle("F3", L10n("Maya (F3)", "Maya (F3)"), "F", L10n("Bright & conversational", "Brillante y conversacional")),
        VoiceStyle("F4", L10n("Elena (F4)", "Elena (F4)"), "F", L10n("Crisp broadcast anchor", "Presentadora nítida")),
        VoiceStyle("F5", L10n("Sofía (F5)", "Sofía (F5)"), "F", L10n("Expressive storyteller", "Narradora expresiva")),
        VoiceStyle("M1", L10n("Mateo (M1)", "Mateo (M1)"), "M", L10n("Natural studio host", "Presentador natural de estudio")),
        VoiceStyle("M2", L10n("Lucas (M2)", "Lucas (M2)"), "M", L10n("Deep, cinematic voice", "Voz profunda y cinematográfica")),
        VoiceStyle("M3", L10n("David (M3)", "David (M3)"), "M", L10n("Friendly & energetic", "Amigable y energético")),
        VoiceStyle("M4", L10n("Carlos (M4)", "Carlos (M4)"), "M", L10n("Calm documentary tone", "Tono documental sereno")),
        VoiceStyle("M5", L10n("Nolan (M5)", "Nolan (M5)"), "M", L10n("Warm audiobook narrator", "Narrador cálido de audiolibros")),
    )

    private val MMS_DEFAULT_STYLE = listOf(
        VoiceStyle("default", L10n("Default voice", "Voz estándar"), "N", L10n("Single neural speaker", "Voz neuronal única")),
    )

    val SUPERTONIC_3 = Bundle(
        id = "supertonic-3",
        displayName = "Supertonic 3 Studio (31 Langs)",
        repo = "Supertone/supertonic-3",
        architecture = Architecture.SUPERTONIC,
        files = listOf(
            BundleFile("onnx/tts.json", 8_253L),
            BundleFile("onnx/unicode_indexer.json", 277_676L),
            BundleFile("onnx/duration_predictor.onnx", 3_700_147L),
            BundleFile("onnx/text_encoder.onnx", 36_416_150L),
            BundleFile("onnx/vector_estimator.onnx", 256_534_781L),
            BundleFile("onnx/vocoder.onnx", 101_424_195L),
            BundleFile("voice_styles/F1.json", 292_046L),
            BundleFile("voice_styles/F2.json", 292_423L),
            BundleFile("voice_styles/F3.json", 290_794L),
            BundleFile("voice_styles/F4.json", 291_808L),
            BundleFile("voice_styles/F5.json", 291_479L),
            BundleFile("voice_styles/M1.json", 291_748L),
            BundleFile("voice_styles/M2.json", 292_055L),
            BundleFile("voice_styles/M3.json", 290_198L),
            BundleFile("voice_styles/M4.json", 291_522L),
            BundleFile("voice_styles/M5.json", 291_469L),
        ),
        languages = listOf("en", "es", "fr", "de", "it", "pt", "ja", "ko", "nl", "pl", "ru", "tr", "ar", "hi", "vi"),
        defaultLang = "es",
        sampleRate = 44_100,
        styles = SUPERTONIC_STYLES,
        license = "OpenRAIL",
        licenseUrl = "https://huggingface.co/Supertone/supertonic-3",
        tagline = L10n(
            "Flagship 44.1 kHz studio voices · 31 languages & peak stability",
            "Voces de estudio insignia 44.1 kHz · 31 idiomas y máxima estabilidad",
        ),
    )

    val SUPERTONIC_2 = Bundle(
        id = "supertonic-2",
        displayName = "Supertonic 2 (10 Voices)",
        repo = "Supertone/supertonic-2",
        architecture = Architecture.SUPERTONIC,
        files = listOf(
            BundleFile("onnx/tts.json", 8_699L),
            BundleFile("onnx/unicode_indexer.json", 262_196L),
            BundleFile("onnx/duration_predictor.onnx", 1_521_526L),
            BundleFile("onnx/text_encoder.onnx", 27_431_318L),
            BundleFile("onnx/vector_estimator.onnx", 132_471_364L),
            BundleFile("onnx/vocoder.onnx", 101_405_066L),
            BundleFile("voice_styles/F1.json", 420_050L),
            BundleFile("voice_styles/F2.json", 420_293L),
            BundleFile("voice_styles/F3.json", 419_887L),
            BundleFile("voice_styles/F4.json", 419_642L),
            BundleFile("voice_styles/F5.json", 419_709L),
            BundleFile("voice_styles/M1.json", 420_510L),
            BundleFile("voice_styles/M2.json", 420_285L),
            BundleFile("voice_styles/M3.json", 420_005L),
            BundleFile("voice_styles/M4.json", 419_957L),
            BundleFile("voice_styles/M5.json", 419_619L),
        ),
        languages = listOf("en", "es", "fr", "pt", "ko"),
        defaultLang = "es",
        sampleRate = 44_100,
        styles = SUPERTONIC_STYLES,
        license = "OpenRAIL",
        licenseUrl = "https://huggingface.co/Supertone/supertonic-2",
        tagline = L10n(
            "Lightning-fast 44.1 kHz studio voices in EN, ES, FR, PT, KO",
            "Voces de estudio ultrarrápidas 44.1 kHz en ES, EN, FR, PT, KO",
        ),
    )

    val MMS_TTS_SPA_HD = Bundle(
        id = "mms-tts-spa-fp32",
        displayName = "MMS-TTS Español HD (FP32)",
        repo = "Xenova/mms-tts-spa",
        architecture = Architecture.MMS_VITS,
        files = listOf(
            BundleFile("config.json", 1_656L),
            BundleFile("vocab.json", 497L),
            BundleFile("tokenizer_config.json", 650L),
            BundleFile("onnx/model.onnx", 114_264_182L),
        ),
        languages = listOf("es"),
        defaultLang = "es",
        sampleRate = 16_000,
        styles = MMS_DEFAULT_STYLE,
        license = "CC-BY-NC-4.0",
        licenseUrl = "https://huggingface.co/facebook/mms-tts-spa",
        tagline = L10n(
            "Full-precision FP32 Meta Spanish VITS (zero INT8 hiss)",
            "Voz Meta VITS español en precisión completa FP32 (sin ruido INT8)",
        ),
        vitsModelFile = "onnx/model.onnx",
    )

    val MMS_TTS_ENG_HD = Bundle(
        id = "mms-tts-eng-fp32",
        displayName = "MMS-TTS English HD (FP32)",
        repo = "Xenova/mms-tts-eng",
        architecture = Architecture.MMS_VITS,
        files = listOf(
            BundleFile("config.json", 1_656L),
            BundleFile("vocab.json", 413L),
            BundleFile("tokenizer_config.json", 623L),
            BundleFile("onnx/model.onnx", 114_258_806L),
        ),
        languages = listOf("en"),
        defaultLang = "en",
        sampleRate = 16_000,
        styles = MMS_DEFAULT_STYLE,
        license = "CC-BY-NC-4.0",
        licenseUrl = "https://huggingface.co/facebook/mms-tts-eng",
        tagline = L10n(
            "Full-precision FP32 Meta English VITS (zero INT8 hiss)",
            "Voz Meta VITS inglés en precisión completa FP32 (sin ruido INT8)",
        ),
        vitsModelFile = "onnx/model.onnx",
    )

    val MMS_TTS_SPA = Bundle(
        id = "mms-tts-spa-int8",
        displayName = "MMS-TTS Español (INT8)",
        repo = "Xenova/mms-tts-spa",
        architecture = Architecture.MMS_VITS,
        files = listOf(
            BundleFile("config.json", 1_656L),
            BundleFile("vocab.json", 497L),
            BundleFile("tokenizer_config.json", 650L),
            BundleFile("onnx/model_quantized.onnx", 38_362_987L),
        ),
        languages = listOf("es"),
        defaultLang = "es",
        sampleRate = 16_000,
        styles = MMS_DEFAULT_STYLE,
        license = "CC-BY-NC-4.0",
        licenseUrl = "https://huggingface.co/facebook/mms-tts-spa",
        tagline = L10n(
            "Ultra-lightweight 38 MB Meta Spanish VITS voice",
            "Voz Meta VITS en español ultracompacta de solo 38 MB",
        ),
        vitsModelFile = "onnx/model_quantized.onnx",
    )

    val MMS_TTS_ENG = Bundle(
        id = "mms-tts-eng-int8",
        displayName = "MMS-TTS English (INT8)",
        repo = "Xenova/mms-tts-eng",
        architecture = Architecture.MMS_VITS,
        files = listOf(
            BundleFile("config.json", 1_656L),
            BundleFile("vocab.json", 413L),
            BundleFile("tokenizer_config.json", 623L),
            BundleFile("onnx/model_quantized.onnx", 38_361_643L),
        ),
        languages = listOf("en"),
        defaultLang = "en",
        sampleRate = 16_000,
        styles = MMS_DEFAULT_STYLE,
        license = "CC-BY-NC-4.0",
        licenseUrl = "https://huggingface.co/facebook/mms-tts-eng",
        tagline = L10n(
            "Ultra-lightweight 38 MB Meta English VITS voice",
            "Voz Meta VITS en inglés ultracompacta de solo 38 MB",
        ),
        vitsModelFile = "onnx/model_quantized.onnx",
    )

    val ALL: List<Bundle> = listOf(
        SUPERTONIC_3,
        SUPERTONIC_2,
        MMS_TTS_SPA_HD,
        MMS_TTS_ENG_HD,
        MMS_TTS_SPA,
        MMS_TTS_ENG,
    )

    fun byId(id: String): Bundle? = ALL.firstOrNull { it.id == id }

    fun safePath(relative: String): String {
        require(!relative.startsWith("/") && relative.split('/').none { it == ".." || it.isEmpty() }) {
            "Unsafe voice bundle path: $relative"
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
