package com.warped.data.local.imagegen

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Img2ImgRunnerTest {
    /** SD-Turbo-shaped plan: initial → scale → unet(t, x, text) → step → vae. */
    private fun manifest(): ImageBundleManifest = ImageBundleManifest.parse(
        """
        {"format":"word-image-litert-v1","width":1,"height":1,"compiled":false,
         "externals":[{"tensor":"tok","kind":"tokens","shape":[1,2],"dtype":"int64","tokenizer":"t.json"},
                      {"tensor":"noise","kind":"normal","shape":[1,4],"dtype":"float32"},
                      {"tensor":"t","kind":"constant","path":"t.bin","shape":[1],"dtype":"float32"},
                      {"tensor":"noise2","kind":"normal","shape":[1,4],"dtype":"float32"}],
         "actions":[
           {"model":"graphs/initial-submod_0.tflite","signature":"s","inputs":[{"name":"args_0","tensor":"noise"}],
            "outputs":[{"name":"output_0","tensor":"x","dtype":"float32","shape":[1,4]}],"phase":"encode","step":0},
           {"model":"graphs/scale0-submod_0.tflite","signature":"s","inputs":[{"name":"args_0","tensor":"x"}],
            "outputs":[{"name":"output_0","tensor":"xs","dtype":"float32","shape":[1,4]}],"phase":"denoise","step":1},
           {"model":"graphs/unet-submod_0.tflite","signature":"s","inputs":[{"name":"args_0","tensor":"t"},{"name":"args_1","tensor":"xs"},{"name":"args_2","tensor":"tok"}],
            "outputs":[{"name":"output_0","tensor":"eps","dtype":"float32","shape":[1,4]}],"phase":"denoise","step":1},
           {"model":"graphs/step0-submod_0.tflite","signature":"s","inputs":[{"name":"args_0","tensor":"eps"},{"name":"args_1","tensor":"x"},{"name":"args_2","tensor":"noise2"}],
            "outputs":[{"name":"output_0","tensor":"x0","dtype":"float32","shape":[1,4]}],"phase":"denoise","step":1},
           {"model":"graphs/vae-submod_0.tflite","signature":"s","inputs":[{"name":"args_0","tensor":"x0"}],
            "outputs":[{"name":"output_0","tensor":"img","dtype":"float32","shape":[1,4]}],"phase":"decode","step":0}],
         "output":"img"}
        """.trimIndent()
    )

    private class Graph(val fn: (Map<String, ByteBuffer>, Map<String, ByteBuffer>) -> Unit) : GraphRunner {
        override fun run(signature: String, inputs: Map<String, ByteBuffer>, outputs: Map<String, ByteBuffer>) = fn(inputs, outputs)
        override fun close() {}
    }

    @Test
    fun `sigma schedule matches SD-Turbo's probed sigma max`() {
        assertThat(WordImageRunner.sigmaAt(999)).isWithin(1e-3).of(14.6146)
        assertThat(WordImageRunner.sigmaAt(1)).isLessThan(0.05)
        assertThat(WordImageRunner.img2imgTimestep(0.8f)).isEqualTo(799)
        assertThat(WordImageRunner.img2imgTimestep(0f)).isEqualTo(1)
    }

    @Test
    fun `img2img skips scheduler graphs, feeds t and photo+noise, steps with sigma(t)`() {
        val loaded = mutableListOf<String>()
        var seenT = -1f
        var seenXs = FloatArray(0)
        val unetEps = 0.25f
        val runner = WordImageRunner(
            manifest(),
            loader = { path ->
                loaded += path.substringAfterLast('/')
                Graph { ins, outs ->
                    val o = outs.values.single().asFloatBuffer()
                    when {
                        path.contains("unet") -> {
                            seenT = ins.getValue("args_0").asFloatBuffer().get(0)
                            val xs = ins.getValue("args_1").asFloatBuffer()
                            seenXs = FloatArray(4) { xs.get(it) }
                            repeat(4) { o.put(unetEps) }
                        }
                        path.contains("vae") -> { val i = ins.getValue("args_0").asFloatBuffer(); repeat(4) { o.put(i.get(it)) } }
                        else -> error("scheduler graph must not run: $path")
                    }
                }
            },
            tokenize = { _, _ -> intArrayOf(49406, 49407) },
            readConstant = { ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putFloat(999f).array() },
        )
        val photo = floatArrayOf(1f, -1f, 0.5f, 0f)
        val out = runner.generate("x", 42L, Img2Img(photo, 0.8f))

        assertThat(loaded).containsExactly("unet-submod_0.tflite", "vae-submod_0.tflite").inOrder()
        assertThat(seenT).isEqualTo(799f)
        val sigma = WordImageRunner.sigmaAt(799)
        val r = java.util.Random(42)
        val eps = FloatArray(4) { r.nextGaussian().toFloat() }
        val xT = FloatArray(4) { (photo[it] + sigma * eps[it]).toFloat() }
        val k = (1.0 / kotlin.math.sqrt(sigma * sigma + 1)).toFloat()
        for (i in 0 until 4) {
            assertThat(seenXs[i]).isWithin(1e-4f).of(xT[i] * k)
            assertThat(out[i]).isWithin(1e-4f).of(xT[i] - sigma.toFloat() * unetEps)
        }
    }

    @Test
    fun `bundles without scheduler graphs reject img2img`() {
        val plain = ImageBundleManifest.parse(
            """
            {"format":"word-image-litert-v1","width":1,"height":1,"compiled":false,
             "externals":[{"tensor":"n","kind":"normal","shape":[1,4],"dtype":"float32"}],
             "actions":[{"model":"vae.tflite","signature":"s","inputs":[{"name":"args_0","tensor":"n"}],
              "outputs":[{"name":"output_0","tensor":"img","dtype":"float32","shape":[1,4]}],"phase":"decode","step":0}],
             "output":"img"}
            """.trimIndent()
        )
        val runner = WordImageRunner(plain, loader = { Graph { _, _ -> } }, tokenize = { _, _ -> IntArray(0) }, readConstant = { ByteArray(0) })
        assertThrows<IllegalArgumentException> { runner.generate("x", 1L, Img2Img(FloatArray(4), 0.8f)) }
    }
}
