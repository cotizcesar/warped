package com.warped.data.local.imagegen

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import java.nio.ByteBuffer

class WordImageRunnerTest {

    @Test
    fun `java gaussian stream matches the bundle reference noise`() {
        // Reference: java_noise(42, 5) from the SD-Turbo LiteRT bundle.
        val expected = floatArrayOf(1.1419053f, 0.91940796f, -0.94986665f, -1.1069903f, 0.28097764f)
        val r = java.util.Random(42)
        expected.forEach { assertThat(r.nextGaussian().toFloat()).isWithin(1e-6f).of(it) }
    }

    private fun manifest(): ImageBundleManifest = ImageBundleManifest.parse(
        """
        {"format":"word-image-litert-v1","width":2,"height":1,"compiled":false,
         "externals":[{"tensor":"tok","kind":"tokens","shape":[1,4],"dtype":"int64","tokenizer":"t.json"},
                      {"tensor":"n","kind":"normal","shape":[1,6],"dtype":"float32"}],
         "actions":[
           {"model":"a.tflite","signature":"serving_default","inputs":[{"name":"args_0","tensor":"tok"},{"name":"args_1","tensor":"n"}],
            "outputs":[{"name":"output_0","tensor":"mid","dtype":"float32","shape":[1,6]}],"phase":"encode","step":0},
           {"model":"b.tflite","signature":"serving_default","inputs":[{"name":"args_0","tensor":"mid"}],
            "outputs":[{"name":"output_0","tensor":"img","dtype":"float32","shape":[1,3,1,2]}],"phase":"decode","step":0}],
         "output":"img","extraField":1}
        """.trimIndent()
    )

    private class FakeGraph(val fn: (Map<String, ByteBuffer>, Map<String, ByteBuffer>) -> Unit) : GraphRunner {
        var closed = false
        override fun run(signature: String, inputs: Map<String, ByteBuffer>, outputs: Map<String, ByteBuffer>) = fn(inputs, outputs)
        override fun close() { closed = true }
    }

    @Test
    fun `runs actions in order, wires tensors and closes every graph`() {
        val loaded = mutableListOf<String>()
        val graphs = mutableListOf<FakeGraph>()
        val runner = WordImageRunner(
            manifest(),
            loader = { path ->
                loaded += path
                FakeGraph { ins, outs ->
                    if (path == "a.tflite") {
                        val tok = ins.getValue("args_0").asLongBuffer()
                        assertThat(tok.get(0)).isEqualTo(49406L)
                        val o = outs.getValue("output_0").asFloatBuffer(); repeat(6) { o.put(0.5f) }
                    } else {
                        val i = ins.getValue("args_0").asFloatBuffer()
                        val o = outs.getValue("output_0").asFloatBuffer(); repeat(6) { o.put(i.get(it)) }
                    }
                }.also { graphs += it }
            },
            tokenize = { _, _ -> intArrayOf(49406, 1, 49407, 0) },
            readConstant = { ByteArray(0) },
        )
        val progress = mutableListOf<ImageGenProgress>()
        val out = runner.generate("x", 1L) { progress += it }
        assertThat(loaded).containsExactly("a.tflite", "b.tflite").inOrder()
        assertThat(graphs.all { it.closed }).isTrue()
        assertThat(out.toList()).containsExactly(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f)
        assertThat(progress.map { it.index }).containsExactly(1, 2).inOrder()
        assertThat(WordImageRunner.toArgb(out, 2, 1)[0]).isEqualTo(0xFF808080.toInt())
    }

    @Test
    fun `non finite output is rejected`() {
        val runner = WordImageRunner(
            manifest(),
            loader = { FakeGraph { _, outs -> outs.getValue("output_0").asFloatBuffer().put(Float.NaN) } },
            tokenize = { _, _ -> IntArray(4) },
            readConstant = { ByteArray(0) },
        )
        assertThrows<IllegalStateException> { runner.generate("x", 1L) }
    }

    @Test
    fun `clip tokenizer matches the bundle reference fixtures`() {
        // Real CLIP vocab from the SD-Turbo bundle; skipped when not present locally.
        val path = System.getenv("WARPED_CLIP_BPE") ?: System.getProperty("warped.clipBpe")
        assumeTrue(path != null && File(path).exists())
        val spec = ClipTokenizerSpec.parse(File(path!!).readText())
        val tok = ClipBpeTokenizer(spec)
        spec.fixtures.forEach { f -> assertThat(tok.encode(f.prompt).toList()).isEqualTo(f.ids) }
        assertThat(tok.verifyFixtures()).isTrue()
    }

    @Test
    fun `clip tokenizer frames, pads and truncates with a tiny vocab`() {
        val spec = ClipTokenizerSpec(
            kind = "clip",
            vocab = mapOf("a</w>" to 5, "b" to 6, "c</w>" to 7, "bc</w>" to 8),
            merges = listOf("b c</w>"),
            length = 6, pad = 0, bos = 1, eos = 2,
        )
        val tok = ClipBpeTokenizer(spec)
        assertThat(tok.encode("A bc").toList()).containsExactly(1, 5, 8, 2, 0, 0).inOrder()
        assertThat(tok.encode("a a a a a a a").toList()).containsExactly(1, 5, 5, 5, 5, 2).inOrder()
    }
}
