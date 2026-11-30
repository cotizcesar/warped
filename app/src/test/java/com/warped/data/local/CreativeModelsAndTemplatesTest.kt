package com.warped.data.local

import com.google.common.truth.Truth.assertThat
import com.warped.data.agentic.LocalToolLoop
import com.warped.data.agentic.ToolAvailability
import com.warped.data.agentic.ToolRegistry
import com.warped.data.agentic.ToolRiskLevel
import com.warped.data.local.audio.AudioMastering
import com.warped.data.local.audio.WavWriter
import com.warped.data.local.imagegen.ImageAspectRatio
import com.warped.data.local.imagegen.ImageBundles
import com.warped.data.local.imagegen.ImageGenerationEngine
import com.warped.data.local.imagegen.ImagePromptEnhancer
import com.warped.data.local.imagegen.ImageQuality
import com.warped.data.local.imagegen.ImageTemplates
import com.warped.data.local.imagegen.StableDiffusionNative
import com.warped.data.local.musicgen.MusicBundles
import com.warped.data.local.musicgen.MusicGenerationEngine
import com.warped.data.local.musicgen.MusicPromptEnhancer
import com.warped.data.local.musicgen.MusicQuality
import com.warped.data.local.musicgen.MusicTemplates
import com.warped.data.local.musicgen.T5UnigramTokenizer
import com.warped.data.local.voicegen.MmsVitsTokenizer
import com.warped.data.local.voicegen.SupertonicTextProcessor
import com.warped.data.local.voicegen.VoiceBundles
import com.warped.data.local.voicegen.VoiceGenerationEngine
import com.warped.data.local.voicegen.VoiceQuality
import com.warped.data.local.voicegen.VoiceTemplates
import com.warped.ui.chat.SlashCommandId
import com.warped.ui.chat.SlashCommands
import com.warped.ui.chat.creative.CreativeAudioWizard
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class CreativeModelsAndTemplatesTest {

    @Test
    fun `image bundles catalog spans LiteRT and Q8_0 GGML checkpoints with calibrated samplers`() {
        assertThat(ImageBundles.ALL).hasSize(6)
        assertThat(ImageBundles.ALL.map { it.id }.distinct()).hasSize(6)
        assertThat(ImageBundles.ALL.any { it.engine == ImageBundles.Engine.LITERT }).isTrue()
        assertThat(ImageBundles.ALL.count { it.engine == ImageBundles.Engine.GGML }).isEqualTo(5)

        for (b in ImageBundles.ALL) {
            assertThat(b.totalBytes).isGreaterThan(100_000_000L)
            assertThat(b.resolution).isEqualTo(512)
            assertThat(b.tagline.en).isNotEmpty()
            assertThat(b.tagline.es).isNotEmpty()
            if (b.engine == ImageBundles.Engine.GGML) {
                val file = requireNotNull(b.ggufFile)
                assertThat(file).endsWith(".gguf")
                assertThat(file.lowercase(Locale.US)).contains("q8")
                assertThat(b.sampleMethod).isNotEmpty()
                assertThat(b.sampleScheduler).isNotEmpty()
                assertThat(b.clipSkip).isIn(1..2)
                assertThat(b.supportsAspectRatio).isTrue()
                assertThat(ImageBundles.resolveUrl(b, file)).startsWith("https://huggingface.co/")
            }
        }
        assertThat(ImageBundles.DREAMSHAPER_LCM.sampleMethod).isEqualTo("lcm")
        assertThat(ImageBundles.DREAMSHAPER_LCM.sampleScheduler).isEqualTo("lcm")
        assertThat(ImageBundles.DREAMSHAPER_LCM.clipSkip).isEqualTo(2)
        assertThat(ImageBundles.ANYTHING_V5.sampleMethod).isEqualTo("dpm++2m")
        assertThat(ImageBundles.ANYTHING_V5.sampleScheduler).isEqualTo("karras")
        assertThat(ImageBundles.ANYTHING_V5.clipSkip).isEqualTo(2)
        assertThat(ImageBundles.EPIC_REALISM.styleFamily).isEqualTo(ImageBundles.StyleFamily.PHOTOREAL)
    }

    @Test
    fun `ggml bundle completeness check validates exact GGUF file size`(@TempDir dir: File) {
        val tiny = ImageBundles.SDXS_TINY
        assertThat(ImageBundles.isComplete(tiny, dir)).isFalse()

        val f = File(dir, requireNotNull(tiny.ggufFile))
        f.writeBytes(ByteArray(128))
        assertThat(ImageBundles.isComplete(tiny, dir)).isFalse()

        val synthetic = tiny.copy(totalBytes = 128L)
        assertThat(ImageBundles.isComplete(synthetic, dir)).isTrue()
    }

    @Test
    fun `ggml step scaling, aspect ratios, model-aware prompt enhancer, and RGB conversions are accurate`() {
        // SDXS-512 is 1-step distilled across all presets
        assertThat(ImageGenerationEngine.stepsForGgml(ImageBundles.SDXS_TINY, ImageQuality.FAST)).isEqualTo(1)
        assertThat(ImageGenerationEngine.stepsForGgml(ImageBundles.SDXS_TINY, ImageQuality.HIGH)).isEqualTo(1)
        assertThat(ImageGenerationEngine.stepsForGgml(ImageBundles.DREAMSHAPER_LCM, ImageQuality.BALANCED)).isEqualTo(6)
        assertThat(ImageGenerationEngine.stepsForGgml(ImageBundles.DREAMSHAPER_LCM, ImageQuality.HIGH)).isEqualTo(8)
        assertThat(ImageGenerationEngine.stepsForGgml(ImageBundles.ANYTHING_V5, ImageQuality.HIGH)).isEqualTo(24)
        assertThat(ImageGenerationEngine.stepsForGgml(ImageBundles.EPIC_REALISM, ImageQuality.HIGH)).isEqualTo(24)

        // Aspect ratios are multiples of 64 for SD 1.5 VAE compatibility
        for (ratio in ImageAspectRatio.entries) {
            assertThat(ratio.width % 64).isEqualTo(0)
            assertThat(ratio.height % 64).isEqualTo(0)
        }
        assertThat(ImageAspectRatio.fromKey("portrait")).isEqualTo(ImageAspectRatio.PORTRAIT)
        assertThat(ImageAspectRatio.fromKey("landscape")).isEqualTo(ImageAspectRatio.LANDSCAPE)
        assertThat(ImageAspectRatio.fromKey("unknown")).isEqualTo(ImageAspectRatio.SQUARE)

        val photoEnhanced = ImagePromptEnhancer.enhance(
            "a golden retriever on a beach",
            styleFamily = ImageBundles.StyleFamily.PHOTOREAL,
        )
        assertThat(photoEnhanced).contains("RAW photo")
        val animeEnhanced = ImagePromptEnhancer.enhance(
            "a magical library at night",
            styleFamily = ImageBundles.StyleFamily.ANIME,
        )
        assertThat(animeEnhanced).contains("masterpiece")

        val rgb = byteArrayOf(0xFF.toByte(), 0x00, 0x80.toByte(), 0x10, 0x20, 0x30)
        val argb = StableDiffusionNative.rgbBytesToArgb(rgb, 2, 1)
        assertThat(argb).hasLength(2)
        assertThat(argb[0]).isEqualTo(0xFFFF0080.toInt())
        assertThat(argb[1]).isEqualTo(0xFF102030.toInt())

        val chw = StableDiffusionNative.rgbBytesToChw(rgb, 2, 1)
        assertThat(chw).hasLength(6)
        assertThat(chw[0]).isWithin(0.01f).of(1.0f)
        assertThat(chw[2]).isWithin(0.01f).of(0.0f)
    }

    @Test
    fun `expanded image templates all assemble clean prompts without unreplaced slots`() {
        assertThat(ImageTemplates.ALL.size).isAtLeast(33)
        assertThat(ImageTemplates.ALL.map { it.id }.distinct()).hasSize(ImageTemplates.ALL.size)
        for (tpl in ImageTemplates.ALL) {
            assertThat(tpl.title.en).isNotEmpty()
            assertThat(tpl.title.es).isNotEmpty()
            val prompt = tpl.buildPrompt(emptyMap())
            assertThat(prompt).isNotEmpty()
            assertThat(prompt).doesNotContain("{")
            assertThat(prompt).doesNotContain("}")
        }
    }

    @Test
    fun `voice bundles catalog has 6 verified models including FP32 HD tiers and Studio 12x default`() {
        assertThat(VoiceBundles.ALL).hasSize(6)
        assertThat(VoiceBundles.ALL.map { it.id }.distinct()).hasSize(6)
        assertThat(VoiceBundles.ALL.first()).isEqualTo(VoiceBundles.SUPERTONIC_3)
        for (b in VoiceBundles.ALL) {
            assertThat(b.totalBytes).isGreaterThan(30_000_000L)
            assertThat(b.files).isNotEmpty()
            assertThat(b.styles).isNotEmpty()
            for (f in b.files) {
                assertThat(VoiceBundles.resolveUrl(b, f.path)).startsWith("https://huggingface.co/")
            }
        }
        assertThat(VoiceBundles.SUPERTONIC_2.styles).hasSize(10)
        assertThat(VoiceBundles.SUPERTONIC_3.styles).hasSize(10)
        assertThat(VoiceBundles.MMS_TTS_SPA_HD.vitsModelFile).isEqualTo("onnx/model.onnx")
        assertThat(VoiceBundles.MMS_TTS_ENG_HD.vitsModelFile).isEqualTo("onnx/model.onnx")
        assertThat(VoiceQuality.DEFAULT).isEqualTo(VoiceQuality.STUDIO)
        assertThat(VoiceQuality.STUDIO.supertonicSteps).isEqualTo(12)
        assertThat(VoiceQuality.fromKey("fast")).isEqualTo(VoiceQuality.FAST)
        assertThat(VoiceQuality.fromKey("balanced")).isEqualTo(VoiceQuality.BALANCED)
    }

    @Test
    fun `supertonic text processor normalizes emojis, symbols, units, language tags, and chunking`() {
        val processed = SupertonicTextProcessor.preprocessText("Hola mundo 🌍  — ¿todo bien?", "es")
        assertThat(processed).startsWith("<es>")
        assertThat(processed).endsWith("</es>")
        assertThat(processed).doesNotContain("🌍")
        assertThat(processed).contains("-")

        val spanishUnits = SupertonicTextProcessor.preprocessText("Hace 24°C con 80% de humedad y cuesta 15€", "es")
        assertThat(spanishUnits).contains("24 grados")
        assertThat(spanishUnits).contains("80 por ciento")
        assertThat(spanishUnits).contains("15 euros")

        val englishUnits = SupertonicTextProcessor.preprocessText("It is 72°F and 50% off at $20", "en")
        assertThat(englishUnits).contains("72 degrees Fahrenheit")
        assertThat(englishUnits).contains("50 percent")
        assertThat(englishUnits).contains("20 dollars")

        val autoPunct = SupertonicTextProcessor.preprocessText("Hello world", "en")
        assertThat(autoPunct).isEqualTo("<en>Hello world.</en>")

        val longText = "First sentence here. ".repeat(25)
        val chunks = SupertonicTextProcessor.chunkText(longText, maxLen = 120)
        assertThat(chunks.size).isGreaterThan(3)
        chunks.forEach { assertThat(it.length).isAtMost(120) }
    }

    @Test
    fun `audio mastering normalizes quiet speech cleanly, limits peaks, and fades music tails`() {
        val sr = 24_000
        // Simulate quiet Supertonic speech (amplitude 0.065 -> RMS ~0.046) with DC offset +0.05
        val quietSpeech = FloatArray(sr) { i ->
            0.05f + 0.065f * sin(2.0 * Math.PI * 220.0 * i / sr).toFloat()
        }
        val masteredVoice = AudioMastering.masterVoice(quietSpeech, sr)
        var mean = 0.0
        var sumSq = 0.0
        var peak = 0f
        for (v in masteredVoice) {
            mean += v
            sumSq += v * v
            val a = abs(v)
            if (a > peak) peak = a
        }
        mean /= masteredVoice.size
        val rms = sqrt(sumSq / masteredVoice.size)
        assertThat(abs(mean)).isLessThan(0.01)
        assertThat(rms).isGreaterThan(0.11)
        assertThat(peak).isAtMost(0.90f)

        // Simulate hot music signal with sudden end -> verify soft-knee limit & smooth fade-out tail
        val musicSr = 32_000
        val hotMusic = FloatArray(musicSr * 2) { i ->
            1.4f * sin(2.0 * Math.PI * 440.0 * i / musicSr).toFloat()
        }
        val masteredMusic = AudioMastering.masterMusic(hotMusic, musicSr)
        val musicPeak = masteredMusic.maxOf { abs(it) }
        assertThat(musicPeak).isAtMost(0.92f)
        val tailMax = masteredMusic.sliceArray(masteredMusic.size - 160 until masteredMusic.size).maxOf { abs(it) }
        assertThat(tailMax).isLessThan(0.05f)

        // Verify chunk joiner inserts smooth edges and pause
        val joined = AudioMastering.joinChunksWithFade(
            chunks = listOf(FloatArray(1000) { 0.5f }, FloatArray(1000) { 0.5f }),
            sampleRate = 10_000,
            silenceSamples = 1000,
        )
        assertThat(joined.size).isEqualTo(3000)
        assertThat(abs(joined[0])).isLessThan(0.05f)
        assertThat(abs(joined[999])).isLessThan(0.05f)
        assertThat(abs(joined[2000])).isLessThan(0.05f)
    }

    @Test
    fun `mms vits tokenizer encodes spanish characters with blanks interspersed`() {
        val vocabJson = """{" ": 27, "a": 1, "h": 19, "l": 35, "o": 41}"""
        val tok = MmsVitsTokenizer.fromVocabJson(vocabJson, addBlank = true)
        val ids = tok.encode("Hola!")
        assertThat(ids.toList()).containsExactly(0L, 19L, 0L, 41L, 0L, 35L, 0L, 1L, 0L, 27L, 0L).inOrder()
    }

    @Test
    fun `voice language auto-resolution detects spanish and english cleanly`() {
        assertThat(
            VoiceGenerationEngine.resolveLanguage("Hola, ¿cómo estás hoy?", null, VoiceBundles.SUPERTONIC_2)
        ).isEqualTo("es")
        assertThat(
            VoiceGenerationEngine.resolveLanguage("Welcome to the morning podcast today.", null, VoiceBundles.SUPERTONIC_2)
        ).isEqualTo("en")
        assertThat(
            VoiceGenerationEngine.resolveLanguage("Anything", null, VoiceBundles.MMS_TTS_SPA_HD)
        ).isEqualTo("es")
    }

    @Test
    fun `voice templates build clean EN and ES scripts`() {
        assertThat(VoiceTemplates.ALL).hasSize(10)
        assertThat(VoiceTemplates.ALL.map { it.id }.distinct()).hasSize(10)
        val validStyles = VoiceBundles.SUPERTONIC_STYLES.map { it.id }.toSet()
        for (tpl in VoiceTemplates.ALL) {
            assertThat(tpl.recommendedStyleId).isIn(validStyles)
            val en = tpl.buildScript(emptyMap(), Locale.ENGLISH)
            val es = tpl.buildScript(emptyMap(), Locale.forLanguageTag("es"))
            assertThat(en).doesNotContain("{")
            assertThat(es).doesNotContain("{")
            assertThat(en.length).isGreaterThan(20)
            assertThat(es.length).isGreaterThan(20)
        }
    }

    @Test
    fun `music bundles, T5 tokenizer, prompt enhancer, delay pattern, and top-k top-p nucleus sampling work accurately`() {
        assertThat(MusicBundles.ALL).hasSize(3)
        assertThat(MusicBundles.ALL.map { it.id }.distinct()).hasSize(3)
        assertThat(MusicBundles.MUSICGEN_MASTER.totalBytes).isEqualTo(985_953_781L)
        assertThat(MusicBundles.MUSICGEN_INT8.totalBytes).isEqualTo(657_291_957L)
        assertThat(MusicBundles.MUSICGEN_Q4.totalBytes).isEqualTo(474_628_504L)
        assertThat(MusicBundles.MUSICGEN_MASTER.encodecFile).isEqualTo("onnx/encodec_decode.onnx")
        assertThat(MusicBundles.MUSICGEN_INT8.encodecFile).isEqualTo("onnx/encodec_decode.onnx")
        assertThat(MusicQuality.DEFAULT).isEqualTo(MusicQuality.STUDIO)
        assertThat(MusicQuality.STUDIO.guidanceScale).isEqualTo(3.5f)
        assertThat(MusicQuality.STUDIO.topP).isEqualTo(0.90f)

        val enhancedMusic = MusicPromptEnhancer.enhance("smooth jazz piano")
        assertThat(enhancedMusic).contains("studio recording")
        assertThat(MusicPromptEnhancer.enhance("smooth jazz piano", isTemplatePrompt = true))
            .isEqualTo("smooth jazz piano")

        val tokJson = """
            {
              "model": {
                "type": "Unigram",
                "unk_id": 2,
                "vocab": [
                  ["<pad>", 0.0],
                  ["</s>", 0.0],
                  ["<unk>", 0.0],
                  ["▁", -2.0],
                  ["▁jazz", -4.0],
                  ["▁piano", -4.5],
                  ["s", -3.0]
                ]
              }
            }
        """.trimIndent()
        val tok = T5UnigramTokenizer.fromTokenizerJson(tokJson)
        assertThat(tok.encode("jazz piano").toList()).containsExactly(4L, 5L, 1L).inOrder()

        // Verify delay pattern stripping: 4 codebooks, 3 valid frames -> seqLen = 3 + 4 + 1 = 8
        val gen = Array(4) { LongArray(8) { MusicGenerationEngine.PAD_TOKEN_ID.toLong() } }
        for (k in 0 until 4) {
            for (f in 0 until 3) {
                gen[k][f + k + 1] = (k * 100 + f + 1).toLong()
            }
        }
        val (flat, validFrames) = MusicGenerationEngine.stripDelayPattern(gen, 4)
        assertThat(validFrames).isEqualTo(3)
        assertThat(flat.toList()).containsExactly(
            1L, 2L, 3L,
            101L, 102L, 103L,
            201L, 202L, 203L,
            301L, 302L, 303L,
        ).inOrder()

        // Verify top-k + top-p nucleus pruning concentrates sampling on dominant logits
        val logits = FloatArray(2048) { -10f }
        logits[777] = 15f
        logits[888] = 14.5f
        val rng = Random(42)
        val draws = (0 until 50).map {
            MusicGenerationEngine.sampleTopKTopP(logits, topK = 250, topP = 0.85f, temperature = 0.9f, rng = rng)
        }
        assertThat(draws.all { it == 777 || it == 888 }).isTrue()
    }

    @Test
    fun `music templates build clean prompts without unreplaced slots`() {
        assertThat(MusicTemplates.ALL).hasSize(10)
        assertThat(MusicTemplates.ALL.map { it.id }.distinct()).hasSize(10)
        for (tpl in MusicTemplates.ALL) {
            val prompt = tpl.buildPrompt(emptyMap())
            assertThat(prompt).isNotEmpty()
            assertThat(prompt).doesNotContain("{")
            assertThat(prompt).doesNotContain("}")
            assertThat(tpl.recommendedDurationSec).isIn(3..15)
        }
    }

    @Test
    fun `wav writer emits valid RIFF PCM-16 file with exact header and duration`(@TempDir dir: File) {
        val out = File(dir, "test.wav")
        val sampleRate = 16_000
        val samples = FloatArray(sampleRate) { i -> sin(2.0 * Math.PI * 440.0 * i / sampleRate).toFloat() * 0.5f }
        val durMs = WavWriter.writePcm16(out, samples, sampleRate, channels = 1, normalizePeak = true)

        assertThat(durMs).isEqualTo(1000L)
        assertThat(out.exists()).isTrue()
        assertThat(out.length()).isEqualTo(44L + samples.size * 2L)

        val bytes = out.readBytes()
        assertThat(String(bytes, 0, 4, Charsets.US_ASCII)).isEqualTo("RIFF")
        assertThat(String(bytes, 8, 4, Charsets.US_ASCII)).isEqualTo("WAVE")
        val sr = ByteBuffer.wrap(bytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertThat(sr).isEqualTo(sampleRate)
    }

    @Test
    fun `creative audio wizard, slash commands, and creative agentic tools are wired properly`() {
        var finishedVoice: String? = null
        var finishedMusic: String? = null
        val wizard = CreativeAudioWizard(
            onFinishVoice = { _, script, _ -> finishedVoice = script },
            onFinishMusic = { _, prompt, _ -> finishedMusic = prompt },
        )

        wizard.startVoice(VoiceTemplates.ALL.first())
        assertThat(wizard.state.value).isNotNull()
        wizard.setDraft("Warped FM")
        wizard.next()
        wizard.setDraft("local AI")
        wizard.next()
        assertThat(wizard.state.value).isNull()
        assertThat(finishedVoice).contains("Warped FM")

        wizard.startMusic(MusicTemplates.ALL.first())
        wizard.next()
        wizard.next()
        assertThat(finishedMusic).contains("lo-fi")

        assertThat(SlashCommands.match("/sp").map { it.id }).contains(SlashCommandId.SPEAK)
        assertThat(SlashCommands.match("/mu").map { it.id }).contains(SlashCommandId.MUSIC)

        val specs = ToolRegistry.activeSpecs(
            ToolAvailability(
                offlineToolsEnabled = false,
                voiceGenAvailable = true,
                musicGenAvailable = true,
            )
        )
        assertThat(specs.map { it.name }).containsExactly(
            LocalToolLoop.TOOL_GENERATE_VOICE,
            LocalToolLoop.TOOL_GENERATE_MUSIC,
        )
        specs.forEach { assertThat(it.riskLevel).isEqualTo(ToolRiskLevel.ACTION) }
    }
}
