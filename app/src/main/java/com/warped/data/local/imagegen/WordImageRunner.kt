package com.warped.data.local.imagegen

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One loaded graph: run a signature with named direct buffers. */
interface GraphRunner : AutoCloseable {
    fun run(signature: String, inputs: Map<String, ByteBuffer>, outputs: Map<String, ByteBuffer>)
    fun cancel() {}
}

fun interface GraphLoader { fun load(relativePath: String): GraphRunner }

/**
 * Image-to-image request: [latents] are the photo encoded into the SD latent
 * space ([1,4,64,64], already scaled like the UNet expects — TAESD output),
 * [strength] in (0,1]: how far from the photo the result may go.
 */
class Img2Img(val latents: FloatArray, val strength: Float)

/** Progress of a generation (one event per executed graph). */
data class ImageGenProgress(val index: Int, val total: Int, val phase: String, val step: Int)

/**
 * Generic executor for [ImageBundleManifest] plans. Pure JVM (graphs come
 * from a [GraphLoader]) so it is unit-testable with fake graphs. Exactly one
 * graph is loaded at a time and tensors are freed as soon as their last
 * consumer ran, keeping peak memory at "largest graph + live activations".
 */
class WordImageRunner(
    private val manifest: ImageBundleManifest,
    private val loader: GraphLoader,
    private val tokenize: (tokenizerPath: String, prompt: String) -> IntArray,
    private val readConstant: (path: String) -> ByteArray,
) {
    @Volatile private var cancelled = false
    @Volatile private var current: GraphRunner? = null

    fun cancel() {
        cancelled = true
        current?.cancel()
    }

    /** Returns the output tensor as float CHW [1,3,H,W] in [0,1]. */
    fun generate(
        prompt: String,
        seed: Long,
        img2img: Img2Img? = null,
        onProgress: (ImageGenProgress) -> Unit = {},
    ): FloatArray {
        require(manifest.format == ImageBundleManifest.FORMAT && !manifest.compiled) { "Unsupported bundle format" }
        val values = HashMap<String, ByteBuffer>()
        // One Java Gaussian stream across all 'normal' externals, in manifest order.
        val random = java.util.Random(seed)
        for (e in manifest.externals) {
            val count = e.shape.fold(1) { a, b -> a * b }
            values[e.tensor] = when (e.kind) {
                "normal" -> floatBuffer(count).apply { repeat(count) { putFloat(random.nextGaussian().toFloat()) }; rewind() }
                "constant" -> direct(readConstant(requireNotNull(e.path)))
                "tokens", "mask" -> {
                    val ids = tokenize(requireNotNull(e.tokenizer), prompt)
                    val values0 = if (e.kind == "tokens") ids else IntArray(ids.size) { if (it == 0 || ids[it] != 0) 1 else 0 }
                    when (e.dtype) {
                        "int64" -> ByteBuffer.allocateDirect(count * 8).order(ByteOrder.nativeOrder()).apply { values0.take(count).forEach { putLong(it.toLong()) }; rewind() }
                        "int32" -> ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).apply { values0.take(count).forEach { putInt(it) }; rewind() }
                        else -> error("Unsupported token dtype ${e.dtype}")
                    }
                }
                else -> error("Unknown external kind ${e.kind}")
            }
        }
        val plan = img2img?.let { prepareImg2Img(it, values) }
        val uses = HashMap<String, Int>()
        manifest.actions.forEach { a -> a.inputs.forEach { uses[it.tensor] = (uses[it.tensor] ?: 0) + 1 } }
        uses[manifest.output] = (uses[manifest.output] ?: 0) + 1

        val t0 = System.nanoTime()
        manifest.actions.forEachIndexed { index, action ->
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            val outBuffers = action.outputs.associate { o ->
                o.name to ByteBuffer.allocateDirect(o.shape.fold(1) { a, b -> a * b } * bytesOf(o.dtype)).order(ByteOrder.nativeOrder())
            }
            val inBuffers = action.inputs.associate { b ->
                b.name to requireNotNull(values[b.tensor]) { "Missing tensor ${b.tensor}" }.also { it.rewind() }
            }
            val computed = plan?.compute(action, inBuffers, outBuffers) ?: false
            if (!computed) {
                loader.load(action.model).use { graph ->
                    current = graph
                    graph.run(action.signature, inBuffers, outBuffers)
                    current = null
                }
            }
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            for (o in action.outputs) {
                val buf = outBuffers.getValue(o.name).also { it.rewind() }
                if (o.dtype == "float32") {
                    val fb = buf.asFloatBuffer()
                    for (i in 0 until fb.limit()) {
                        if (!fb.get(i).isFinite()) error("Non-finite output from ${action.model}")
                    }
                }
                values[o.tensor] = buf
            }
            for (b in action.inputs) {
                val left = (uses[b.tensor] ?: 1) - 1
                uses[b.tensor] = left
                if (left == 0) values.remove(b.tensor)
            }
            timber.log.Timber.d("ImageGen: action %d/%d %s done at %d ms", index + 1, manifest.actions.size, action.phase, (System.nanoTime() - t0) / 1_000_000)
            onProgress(ImageGenProgress(index + 1, manifest.actions.size, action.phase, action.step))
        }
        val out = requireNotNull(values[manifest.output]).also { it.rewind() }.asFloatBuffer()
        return FloatArray(out.limit()).also { out.get(it) }
    }

    /**
     * img2img on a 1-step Euler bundle (SD-Turbo): the scheduler graphs are
     * plain arithmetic baked for t=999 (probed: initial = ε·σmax,
     * scale = x/√(σ²+1), step = x − σ·ε̂), so for a partial timestep they are
     * computed here with σ(t), the timestep constant is replaced by t, and
     * the start latent is photo + σ(t)·ε. CLIP, UNet and VAE graphs run as is.
     */
    private inner class Img2ImgPlan(private val sigma: Double, private val xT: FloatArray) {
        fun compute(action: ImageBundleManifest.Action, ins: Map<String, ByteBuffer>, outs: Map<String, ByteBuffer>): Boolean {
            val name = action.model.substringAfterLast('/')
            val out = outs.values.singleOrNull() ?: return false
            val fb = out.asFloatBuffer()
            when {
                name.startsWith("initial") -> fb.put(xT)
                name.startsWith("scale") -> {
                    val k = (1.0 / kotlin.math.sqrt(sigma * sigma + 1.0)).toFloat()
                    val x = ins.getValue(action.inputs[0].name).asFloatBuffer()
                    for (i in xT.indices) fb.put(i, x.get(i) * k)
                }
                name.startsWith("step") -> {
                    // inputs: [ε̂ (UNet), x (current latent), extra noise (unused when stepping to σ=0)]
                    val eps = ins.getValue(action.inputs[0].name).asFloatBuffer()
                    val x = ins.getValue(action.inputs[1].name).asFloatBuffer()
                    val s = sigma.toFloat()
                    for (i in xT.indices) fb.put(i, x.get(i) - s * eps.get(i))
                }
                else -> return false
            }
            out.rewind()
            return true
        }
    }

    private fun prepareImg2Img(req: Img2Img, values: HashMap<String, ByteBuffer>): Img2ImgPlan {
        val names = manifest.actions.map { it.model.substringAfterLast('/') }
        require(names.any { it.startsWith("initial") } && names.any { it.startsWith("scale") } && names.any { it.startsWith("step") }) {
            "Bundle does not support img2img"
        }
        val noise = manifest.externals.first { it.kind == "normal" }
        val timestep = manifest.externals.first { it.kind == "constant" && it.dtype == "float32" && it.shape.fold(1) { a, b -> a * b } == 1 }
        val eps = values.getValue(noise.tensor).also { it.rewind() }.asFloatBuffer()
        require(req.latents.size == eps.limit()) { "Latent size ${req.latents.size} != ${eps.limit()}" }
        val t = img2imgTimestep(req.strength)
        val sigma = sigmaAt(t)
        val xT = FloatArray(req.latents.size) { i -> (req.latents[i] + sigma * eps.get(i)).toFloat() }
        values[timestep.tensor] = floatBuffer(1).apply { putFloat(t.toFloat()); rewind() }
        return Img2ImgPlan(sigma, xT)
    }

    private fun floatBuffer(count: Int) = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
    private fun direct(bytes: ByteArray) = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.rewind() }
    private fun bytesOf(dtype: String) = when (dtype) { "float32", "int32" -> 4; "int64" -> 8; "float16" -> 2; else -> error("Unsupported dtype $dtype") }

    companion object {
        /** Strength (0,1] → discrete training timestep (1..999). */
        fun img2imgTimestep(strength: Float): Int = (999f * strength).let { kotlin.math.round(it).toInt() }.coerceIn(1, 999)

        /** σ(t) for SD's scaled-linear schedule (β 0.00085→0.012, 1000 steps); σ(999) ≈ 14.6146. */
        fun sigmaAt(t: Int): Double {
            val b0 = kotlin.math.sqrt(0.00085); val b1 = kotlin.math.sqrt(0.012)
            var alphaBar = 1.0
            for (i in 0..t) {
                val beta = (b0 + (b1 - b0) * i / 999.0).let { it * it }
                alphaBar *= 1.0 - beta
            }
            return kotlin.math.sqrt((1.0 - alphaBar) / alphaBar)
        }

        /** CHW float [0,1] → ARGB_8888 pixels (same rounding as the reference runner). */
        fun toArgb(chw: FloatArray, width: Int, height: Int): IntArray {
            val plane = width * height
            require(chw.size >= plane * 3) { "Output too small" }
            return IntArray(plane) { i ->
                fun ch(c: Int) = (chw[c * plane + i] * 255f + 0.5f).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
            }
        }
    }
}
