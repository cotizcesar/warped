package com.warped.data.local.imagegen

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.math.abs

class ImageQualityAndPostProcessTest {

    @Test
    fun `trailingTimesteps matches Diffusers SD-Turbo trailing schedule`() {
        assertThat(WordImageRunner.trailingTimesteps(1).toList()).containsExactly(999).inOrder()
        assertThat(WordImageRunner.trailingTimesteps(2).toList()).containsExactly(999, 499).inOrder()
        assertThat(WordImageRunner.trailingTimesteps(4).toList()).containsExactly(999, 749, 499, 249).inOrder()
    }

    @Test
    fun `img2imgTimesteps descends monotonically from strength start`() {
        assertThat(WordImageRunner.img2imgTimesteps(0.8f, 1).toList()).containsExactly(799).inOrder()
        val steps4 = WordImageRunner.img2imgTimesteps(0.8f, 4).toList()
        assertThat(steps4).hasSize(4)
        assertThat(steps4[0]).isEqualTo(799)
        assertThat(steps4).isInStrictOrder(Comparator.reverseOrder<Int>())
        assertThat(steps4.last()).isAtLeast(1)
    }

    @Test
    fun `multi-step runner executes CLIP once, UNet N times, and VAE once`() {
        val manifest = ImageBundleManifest.parse(
            """
            {"format":"word-image-litert-v1","width":2,"height":1,"steps":1,"compiled":false,
             "externals":[
               {"tensor":"tok","kind":"tokens","shape":[1,4],"dtype":"int64","tokenizer":"t.json"},
               {"tensor":"noise","kind":"normal","shape":[1,4],"dtype":"float32"},
               {"tensor":"ts","kind":"constant","path":"t.bin","shape":[1],"dtype":"float32"},
               {"tensor":"noise2","kind":"normal","shape":[1,4],"dtype":"float32"}
             ],
             "actions":[
               {"model":"graphs/clip0.tflite","signature":"serving_default",
                "inputs":[{"name":"args_0","tensor":"tok"}],
                "outputs":[{"name":"output_0","tensor":"emb","dtype":"float32","shape":[1,4]}],"phase":"encode","step":0},
               {"model":"graphs/initial.tflite","signature":"serving_default",
                "inputs":[{"name":"args_0","tensor":"noise"}],
                "outputs":[{"name":"output_0","tensor":"x0","dtype":"float32","shape":[1,4]}],"phase":"encode","step":0},
               {"model":"graphs/scale0.tflite","signature":"serving_default",
                "inputs":[{"name":"args_0","tensor":"x0"}],
                "outputs":[{"name":"output_0","tensor":"xs","dtype":"float32","shape":[1,4]}],"phase":"denoise","step":1},
               {"model":"graphs/unet0.tflite","signature":"serving_default",
                "inputs":[{"name":"args_0","tensor":"ts"},{"name":"args_1","tensor":"xs"},{"name":"args_2","tensor":"emb"}],
                "outputs":[{"name":"output_0","tensor":"eps","dtype":"float32","shape":[1,4]}],"phase":"denoise","step":1},
               {"model":"graphs/step0.tflite","signature":"serving_default",
                "inputs":[{"name":"args_0","tensor":"eps"},{"name":"args_1","tensor":"x0"},{"name":"args_2","tensor":"noise2"}],
                "outputs":[{"name":"output_0","tensor":"lat","dtype":"float32","shape":[1,4]}],"phase":"denoise","step":1},
               {"model":"graphs/vae.tflite","signature":"serving_default",
                "inputs":[{"name":"args_0","tensor":"lat"}],
                "outputs":[{"name":"output_0","tensor":"img","dtype":"float32","shape":[1,3,1,2]}],"phase":"decode","step":0}
             ],
             "output":"img"}
            """.trimIndent()
        )
        val calls = mutableListOf<String>()
        val seenTimesteps = mutableListOf<Float>()
        val runner = WordImageRunner(
            manifest = manifest,
            loader = { path ->
                calls += path
                object : GraphRunner {
                    override fun run(signature: String, inputs: Map<String, ByteBuffer>, outputs: Map<String, ByteBuffer>) {
                        when {
                            path.contains("clip0") -> {
                                val o = outputs.getValue("output_0").asFloatBuffer()
                                repeat(4) { o.put(1f) }
                            }
                            path.contains("unet0") -> {
                                seenTimesteps += inputs.getValue("args_0").asFloatBuffer().get(0)
                                val o = outputs.getValue("output_0").asFloatBuffer()
                                repeat(4) { o.put(0.1f) }
                            }
                            path.contains("vae") -> {
                                val o = outputs.getValue("output_0").asFloatBuffer()
                                repeat(6) { o.put(0.5f) }
                            }
                        }
                    }
                    override fun close() = Unit
                }
            },
            tokenize = { _, _ -> intArrayOf(1, 2, 3, 0) },
            readConstant = { ByteArray(4) },
        )

        val progressEvents = mutableListOf<ImageGenProgress>()
        val out = runner.generate("cat", seed = 42L, steps = 4) { progressEvents += it }

        assertThat(calls).containsExactly(
            "graphs/clip0.tflite",
            "graphs/unet0.tflite",
            "graphs/unet0.tflite",
            "graphs/unet0.tflite",
            "graphs/unet0.tflite",
            "graphs/vae.tflite",
        ).inOrder()
        assertThat(seenTimesteps).containsExactly(999f, 749f, 499f, 249f).inOrder()
        assertThat(out).hasLength(6)
        assertThat(progressEvents.last().index).isEqualTo(progressEvents.last().total)
    }

    @Test
    fun `ImagePostProcessor preserves flat images and increases edge contrast cleanly`() {
        val w = 8
        val h = 8
        val plane = w * h
        // Flat image stays unchanged and bounded
        val flat = FloatArray(3 * plane) { 0.5f }
        val flatOut = ImagePostProcessor.enhance(flat, w, h)
        for (v in flatOut) {
            assertThat(v).isIn(com.google.common.collect.Range.closed(0f, 1f))
            assertThat(abs(v - 0.5f)).isLessThan(0.05f)
        }

        // High-contrast vertical edge gets sharpened without NaN/out-of-bounds
        val edge = FloatArray(3 * plane)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = if (x < w / 2) 0.25f else 0.75f
                val idx = y * w + x
                edge[idx] = v
                edge[plane + idx] = v
                edge[2 * plane + idx] = v
            }
        }
        val sharpened = ImagePostProcessor.enhance(edge, w, h)
        for (v in sharpened) {
            assertThat(v.isFinite()).isTrue()
            assertThat(v).isIn(com.google.common.collect.Range.closed(0f, 1f))
        }
        val leftEdgeIdx = (h / 2) * w + (w / 2 - 1)
        val rightEdgeIdx = (h / 2) * w + (w / 2)
        val origDiff = edge[rightEdgeIdx] - edge[leftEdgeIdx]
        val sharpDiff = sharpened[rightEdgeIdx] - sharpened[leftEdgeIdx]
        assertThat(sharpDiff).isGreaterThan(origDiff)
    }

    @Test
    fun `ImagePromptEnhancer enriches short free prompts and leaves templates and styled prompts untouched`() {
        val shortFree = ImagePromptEnhancer.enhance("a red fox in snow")
        assertThat(shortFree).startsWith("a red fox in snow,")
        assertThat(shortFree).contains("sharp focus")

        val styled = ImagePromptEnhancer.enhance("watercolor painting of a red fox")
        assertThat(styled).isEqualTo("watercolor painting of a red fox")

        val templatePrompt = ImagePromptEnhancer.enhance("a red fox", isTemplate = true)
        assertThat(templatePrompt).isEqualTo("a red fox")

        val img2imgPrompt = ImagePromptEnhancer.enhance("a red fox", isImg2Img = true)
        assertThat(img2imgPrompt).isEqualTo("a red fox")
    }

    @Test
    fun `ImageQuality defaults to HIGH 4 steps and parses keys safely`() {
        assertThat(ImageQuality.DEFAULT).isEqualTo(ImageQuality.HIGH)
        assertThat(ImageQuality.HIGH.steps).isEqualTo(4)
        assertThat(ImageQuality.fromKey("fast")).isEqualTo(ImageQuality.FAST)
        assertThat(ImageQuality.fromKey("balanced")).isEqualTo(ImageQuality.BALANCED)
        assertThat(ImageQuality.fromKey("unknown")).isEqualTo(ImageQuality.DEFAULT)
    }
}
