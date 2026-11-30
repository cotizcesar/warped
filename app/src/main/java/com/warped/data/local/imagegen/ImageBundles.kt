package com.warped.data.local.imagegen

import java.io.File

/**
 * Verified, max-quality on-device image generation bundles offered by Warped
 * across BOTH native engines:
 * - [Engine.LITERT]: portable `word-image-litert-v1` graphs (SD-Turbo INT8)
 * - [Engine.GGML]: near-lossless **Q8_0** single-file GGUF checkpoints via
 *   `stable-diffusion.cpp` with per-model calibrated sampler, scheduler,
 *   `clip_skip`, CFG scale, and curated negative prompts.
 */
object ImageBundles {
    /** Photo templates' encoder (bundled in assets/imagegen; full text in TAESD_LICENSE.txt). */
    const val PHOTO_ENCODER_CREDIT = "Photo encoder: TAESD © 2023 Ollin Boer Bohan, MIT License"

    enum class Engine(val label: String) {
        LITERT("LiteRT"),
        GGML("GGML"),
    }

    enum class StyleFamily { GENERAL, PHOTOREAL, ANIME }

    data class Bundle(
        val id: String,
        val displayName: String,
        val repo: String,
        val totalBytes: Long,
        val license: String,
        val licenseUrl: String,
        val attribution: String,
        val resolution: Int,
        /** Nominal balanced step count (kept for display/backward compatibility). */
        val steps: Int,
        val fastSteps: Int = steps,
        val balancedSteps: Int = steps,
        val highSteps: Int = steps,
        val engine: Engine = Engine.LITERT,
        /** Exact filename inside [repo] for single-file GGUF checkpoints. */
        val ggufFile: String? = null,
        /** Recommended CFG scale for GGML models (ignored by CFG-free SD-Turbo). */
        val defaultCfg: Float = 1.0f,
        /** Sampler name passed to `stable-diffusion.cpp` (`dpm++2m`, `lcm`, `euler`, `euler_a`). */
        val sampleMethod: String = "euler_a",
        /** Sigma scheduler passed to `stable-diffusion.cpp` (`karras`, `ays`, `lcm`, `discrete`). */
        val sampleScheduler: String = "auto",
        /** CLIP skip layers (`2` for Anime & DreamShaper, `1` for photorealism, `0` = model default). */
        val clipSkip: Int = 0,
        /** Default negative prompt for CFG-guided GGML models. */
        val negativePrompt: String = "",
        val styleFamily: StyleFamily = StyleFamily.GENERAL,
        /** Apply calibrated luminance/USM polish (ideal for INT8 & 1-step distilled models). */
        val applyPostProcess: Boolean = false,
        val tagline: L10n = L10n("Fast on-device image generation", "Generación rápida de imágenes en el dispositivo"),
        val supportsImg2Img: Boolean = true,
        val supportsAspectRatio: Boolean = engine == Engine.GGML,
    )

    val SD_TURBO = Bundle(
        id = "sd-turbo-int8",
        displayName = "SD-Turbo (INT8)",
        repo = "warped-community/SD-Turbo-Mobile-INT8-litert",
        totalBytes = 1_319_648_533L,
        license = "Stability AI Community License",
        licenseUrl = "https://huggingface.co/stabilityai/sd-turbo/blob/main/LICENSE.md",
        attribution = "Powered by Stability AI",
        resolution = 512,
        steps = 4,
        fastSteps = 1,
        balancedSteps = 2,
        highSteps = 4,
        engine = Engine.LITERT,
        applyPostProcess = true,
        supportsAspectRatio = false,
        tagline = L10n(
            "Fast 1–4 step LiteRT bundle with photo restyle",
            "Bundle LiteRT rápido de 1–4 pasos con restyle de fotos",
        ),
    )

    val SDXS_TINY = Bundle(
        id = "sdxs-512-tiny-q8",
        displayName = "SDXS-512 Tiny (Q8)",
        repo = "concedo/sdxs-512-tinySDdistilled-GGUF",
        totalBytes = 682_847_200L,
        license = "OpenRAIL++",
        licenseUrl = "https://huggingface.co/IDKiro/sdxs-512-0.9",
        attribution = "SDXS-512 Distilled (GGUF Q8_0)",
        resolution = 512,
        steps = 1,
        // SDXS-512-DS is strictly 1-step distilled (t=999); 1 step is sharper & 2x faster than 2.
        fastSteps = 1,
        balancedSteps = 1,
        highSteps = 1,
        engine = Engine.GGML,
        ggufFile = "sdxs-512-tinySDdistilled_Q8_0.gguf",
        defaultCfg = 1.0f,
        sampleMethod = "euler",
        sampleScheduler = "discrete",
        clipSkip = 1,
        applyPostProcess = true,
        tagline = L10n(
            "Ultra-compact 683 MB 1-step Q8 model for instant drafts",
            "Modelo Q8 ultracompacto de 683 MB en 1 paso para bocetos rápidos",
        ),
    )

    val DREAMSHAPER_LCM = Bundle(
        id = "dreamshaper8-lcm-q8",
        displayName = "DreamShaper 8 LCM (Q8)",
        repo = "haven-ai-companion/dreamshaper8-lcm-gguf",
        totalBytes = 1_802_206_336L,
        license = "CreativeML OpenRAIL-M",
        licenseUrl = "https://huggingface.co/Lykon/dreamshaper-8-lcm",
        attribution = "DreamShaper 8 LCM (GGUF Q8_0)",
        resolution = 512,
        steps = 8,
        fastSteps = 4,
        balancedSteps = 6,
        highSteps = 8,
        engine = Engine.GGML,
        ggufFile = "DreamShaper8_LCM_q8_0.gguf",
        defaultCfg = 1.8f,
        sampleMethod = "lcm",
        sampleScheduler = "lcm",
        clipSkip = 2,
        negativePrompt = "blurry, low quality, worst quality, deformed, mutated hands, bad anatomy, watermark, text, signature, oversaturated",
        styleFamily = StyleFamily.GENERAL,
        tagline = L10n(
            "Near-lossless Q8 artistic & cinematic 8-step LCM powerhouse",
            "Motor artístico y cinematográfico LCM Q8 de 8 pasos casi sin pérdida",
        ),
    )

    val ANYTHING_V5 = Bundle(
        id = "anything-v5-q8",
        displayName = "Anything V5 Anime (Q8)",
        repo = "genai-archive/anything-v5-gguf",
        totalBytes = 1_765_950_304L,
        license = "CreativeML OpenRAIL-M",
        licenseUrl = "https://huggingface.co/genai-archive/anything-v5-gguf",
        attribution = "Anything V5 (GGUF Q8_0)",
        resolution = 512,
        steps = 24,
        fastSteps = 12,
        balancedSteps = 18,
        highSteps = 24,
        engine = Engine.GGML,
        ggufFile = "anything-v5.q8_0.gguf",
        defaultCfg = 7.0f,
        sampleMethod = "dpm++2m",
        sampleScheduler = "karras",
        clipSkip = 2,
        negativePrompt = "lowres, bad anatomy, bad hands, error, missing fingers, extra digit, fewer digits, cropped, worst quality, low quality, normal quality, jpeg artifacts, signature, watermark, blurry",
        styleFamily = StyleFamily.ANIME,
        tagline = L10n(
            "Peak Q8 anime & illustration (DPM++ 2M Karras · CLIP skip 2)",
            "Máxima calidad anime Q8 (DPM++ 2M Karras · CLIP skip 2)",
        ),
    )

    val REALISTIC_VISION = Bundle(
        id = "realistic-vision-v6-q8",
        displayName = "Realistic Vision V6 (Q8)",
        repo = "second-state/Realistic_Vision_V6.0_B1-GGUF",
        totalBytes = 1_765_950_304L,
        license = "CreativeML OpenRAIL++",
        licenseUrl = "https://huggingface.co/second-state/Realistic_Vision_V6.0_B1-GGUF",
        attribution = "Realistic Vision V6 HyperVAE (GGUF Q8_0)",
        resolution = 512,
        steps = 24,
        fastSteps = 12,
        balancedSteps = 18,
        highSteps = 24,
        engine = Engine.GGML,
        ggufFile = "realisticVisionV60B1_v51HyperVAE-Q8_0.gguf",
        defaultCfg = 5.5f,
        sampleMethod = "dpm++2m",
        sampleScheduler = "karras",
        clipSkip = 1,
        negativePrompt = "deformed iris, deformed pupils, semi-realistic, cgi, 3d, render, sketch, cartoon, drawing, anime, mutated hands and fingers, deformed, distorted, disfigured, poorly drawn, bad anatomy, wrong anatomy, extra limb, missing limb, blurry, watermark, text, low quality",
        styleFamily = StyleFamily.PHOTOREAL,
        tagline = L10n(
            "Studio Q8 HyperVAE photorealism (DPM++ 2M Karras · 24 steps)",
            "Fotorrealismo Q8 HyperVAE de estudio (DPM++ 2M Karras · 24 pasos)",
        ),
    )

    val EPIC_REALISM = Bundle(
        id = "epicrealism-q8",
        displayName = "epiCRealism Photo (Q8)",
        repo = "ygohel18/epiCRealism-SD15-GGUF",
        totalBytes = 1_801_579_488L,
        license = "CreativeML OpenRAIL-M",
        licenseUrl = "https://huggingface.co/ygohel18/epiCRealism-SD15-GGUF",
        attribution = "epiCRealism (GGUF Q8_0)",
        resolution = 512,
        steps = 24,
        fastSteps = 12,
        balancedSteps = 18,
        highSteps = 24,
        engine = Engine.GGML,
        ggufFile = "epiCRealism-Q8_0.gguf",
        defaultCfg = 5.5f,
        sampleMethod = "dpm++2m",
        sampleScheduler = "karras",
        clipSkip = 1,
        negativePrompt = "cartoon, 3d, disfigured, bad art, deformed, poorly drawn, extra limbs, strange colours, blurry, boring, sketch, lackluster, repetitive, cropped, watermark, text, low quality",
        styleFamily = StyleFamily.PHOTOREAL,
        tagline = L10n(
            "Flagship Q8 film-grade portraits & natural photography",
            "Fotografía natural y retratos cinematográficos Q8 de referencia",
        ),
    )

    val ALL: List<Bundle> = listOf(
        SD_TURBO,
        SDXS_TINY,
        DREAMSHAPER_LCM,
        ANYTHING_V5,
        REALISTIC_VISION,
        EPIC_REALISM,
    )

    fun byId(id: String): Bundle? = ALL.firstOrNull { it.id == id }

    /** Rejects absolute paths and `..` segments from manifests. */
    fun safePath(relative: String): String {
        require(!relative.startsWith("/") && relative.split('/').none { it == ".." || it.isEmpty() }) {
            "Unsafe bundle path: $relative"
        }
        return relative
    }

    /** Back-compat overload for LiteRT SD-Turbo directories. */
    fun isComplete(dir: File): Boolean = isComplete(SD_TURBO, dir)

    /** Installed = all manifest files (LiteRT) or exact GGUF file (GGML) present with exact size. */
    fun isComplete(bundle: Bundle, dir: File): Boolean {
        return when (bundle.engine) {
            Engine.LITERT -> {
                val manifestFile = File(dir, "manifest.json")
                if (!manifestFile.exists()) return false
                val manifest = runCatching { ImageBundleManifest.parse(manifestFile.readText()) }.getOrNull()
                    ?: return false
                if (manifest.files.isEmpty()) return false
                manifest.files.all { (name, spec) ->
                    val f = File(dir, runCatching { safePath(name) }.getOrNull() ?: return false)
                    f.isFile && f.length() == spec.bytes
                }
            }
            Engine.GGML -> {
                val name = bundle.ggufFile ?: return false
                val f = File(dir, safePath(name))
                f.isFile && f.length() == bundle.totalBytes
            }
        }
    }

    fun ggufFileIn(bundle: Bundle, dir: File): File? =
        bundle.ggufFile?.let { File(dir, safePath(it)) }

    fun resolveUrl(bundle: Bundle, path: String) =
        "https://huggingface.co/${bundle.repo}/resolve/main/${safePath(path)}"
}
