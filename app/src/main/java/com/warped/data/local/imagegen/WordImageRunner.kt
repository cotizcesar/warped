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

    /**
     * Returns the output tensor as float CHW [1,3,H,W] in [0,1].
     *
     * When [steps] > 1 and the bundle has the standard SD-Turbo topology
     * (`initial` + `scale` + `unet*` + `step` + `vae`), runs a multi-step
     * Euler Ancestral (`timestep_spacing="trailing"`) denoising schedule using
     * the exact same UNet graphs with identical peak RAM.
     */
    fun generate(
        prompt: String,
        seed: Long,
        img2img: Img2Img? = null,
        steps: Int = manifest.steps,
        onProgress: (ImageGenProgress) -> Unit = {},
    ): FloatArray {
        require(manifest.format == ImageBundleManifest.FORMAT && !manifest.compiled) { "Unsupported bundle format" }
        val effectiveSteps = steps.coerceIn(1, MAX_STEPS)
        val values = HashMap<String, ByteBuffer>()
        // One Java Gaussian stream across all 'normal' externals, in manifest order.
        val random = java.util.Random(seed)
        for (e in manifest.externals) {
            val count = safeElementCount(e.shape)
            val expectedBytes = safeByteSize(count, bytesOf(e.dtype))
            values[e.tensor] = when (e.kind) {
                "normal" -> floatBuffer(count).apply { repeat(count) { putFloat(random.nextGaussian().toFloat()) }; rewind() }
                "constant" -> {
                    val bytes = readConstant(requireNotNull(e.path))
                    require(bytes.size == expectedBytes) {
                        "Constant ${e.path} size ${bytes.size} != expected $expectedBytes"
                    }
                    direct(bytes)
                }
                "tokens", "mask" -> {
                    val ids = tokenize(requireNotNull(e.tokenizer), prompt)
                    val values0 = if (e.kind == "tokens") ids else IntArray(ids.size) { if (it == 0 || ids[it] != 0) 1 else 0 }
                    when (e.dtype) {
                        "int64" -> ByteBuffer.allocateDirect(expectedBytes).order(ByteOrder.nativeOrder()).apply { values0.take(count).forEach { putLong(it.toLong()) }; rewind() }
                        "int32" -> ByteBuffer.allocateDirect(expectedBytes).order(ByteOrder.nativeOrder()).apply { values0.take(count).forEach { putInt(it) }; rewind() }
                        else -> error("Unsupported token dtype ${e.dtype}")
                    }
                }
                else -> error("Unknown external kind ${e.kind}")
            }
        }
        val topology = if (effectiveSteps > 1) detectMultiStepTopology() else null
        if (topology != null) {
            return generateMultiStep(topology, values, random, img2img, effectiveSteps, onProgress)
        }
        val plan = img2img?.let { prepareImg2Img(it, values) }
        val uses = HashMap<String, Int>()
        manifest.actions.forEach { a -> a.inputs.forEach { uses[it.tensor] = (uses[it.tensor] ?: 0) + 1 } }
        uses[manifest.output] = (uses[manifest.output] ?: 0) + 1

        val t0 = System.nanoTime()
        manifest.actions.forEachIndexed { index, action ->
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            val outBuffers = action.outputs.associate { o ->
                val outBytes = safeByteSize(safeElementCount(o.shape), bytesOf(o.dtype))
                o.name to ByteBuffer.allocateDirect(outBytes).order(ByteOrder.nativeOrder())
            }
            val inBuffers = action.inputs.associate { b ->
                b.name to requireNotNull(values[b.tensor]) { "Missing tensor ${b.tensor}" }.also { it.rewind() }
            }
            val computed = plan?.compute(action, inBuffers, outBuffers) ?: false
            if (!computed) {
                runGraphAction(action, inBuffers, outBuffers)
            }
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            storeVerifiedOutputs(action, outBuffers, values)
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

    private data class MultiStepTopology(
        val preActions: List<ImageBundleManifest.Action>,
        val unetActions: List<ImageBundleManifest.Action>,
        val postActions: List<ImageBundleManifest.Action>,
        val noiseTensor: String,
        val timestepTensor: String,
        val scaledTensor: String,
        val epsTensor: String,
        val stepOutTensor: String,
    )

    private fun detectMultiStepTopology(): MultiStepTopology? {
        val actions = manifest.actions
        val initialIdx = actions.indexOfFirst { it.model.substringAfterLast('/').startsWith("initial") }
        val scaleIdx = actions.indexOfFirst { it.model.substringAfterLast('/').startsWith("scale") }
        val stepIdx = actions.indexOfFirst { it.model.substringAfterLast('/').startsWith("step") }
        if (initialIdx < 0 || scaleIdx != initialIdx + 1 || stepIdx <= scaleIdx + 1) return null

        val noiseExt = manifest.externals.firstOrNull { it.kind == "normal" } ?: return null
        val timestepExt = manifest.externals.firstOrNull {
            it.kind == "constant" && it.dtype == "float32" && it.shape.fold(1) { a, b -> a * b } == 1
        } ?: return null
        val scaledOut = actions[scaleIdx].outputs.singleOrNull()?.tensor ?: return null
        val epsIn = actions[stepIdx].inputs.firstOrNull()?.tensor ?: return null
        val stepOut = actions[stepIdx].outputs.singleOrNull()?.tensor ?: return null

        return MultiStepTopology(
            preActions = actions.subList(0, initialIdx),
            unetActions = actions.subList(scaleIdx + 1, stepIdx),
            postActions = actions.subList(stepIdx + 1, actions.size),
            noiseTensor = noiseExt.tensor,
            timestepTensor = timestepExt.tensor,
            scaledTensor = scaledOut,
            epsTensor = epsIn,
            stepOutTensor = stepOut,
        )
    }

    private fun generateMultiStep(
        topo: MultiStepTopology,
        values: HashMap<String, ByteBuffer>,
        random: java.util.Random,
        img2img: Img2Img?,
        steps: Int,
        onProgress: (ImageGenProgress) -> Unit,
    ): FloatArray {
        val schedule = if (img2img != null) {
            img2imgTimesteps(img2img.strength, steps)
        } else {
            trailingTimesteps(steps)
        }
        val totalProgress = topo.preActions.size + steps * topo.unetActions.size + topo.postActions.size
        var completed = 0
        val t0 = System.nanoTime()

        // Tensors needed across multiple UNet steps (e.g., CLIP embeddings + timestep).
        val unetProduced = topo.unetActions.flatMap { a -> a.outputs.map { it.tensor } }.toSet()
        val unetPersistentInputs = topo.unetActions
            .flatMap { a -> a.inputs.map { it.tensor } }
            .filter { it !in unetProduced && it != topo.scaledTensor && it != topo.timestepTensor }
            .toSet()
        val postNeeded = topo.postActions.flatMap { a -> a.inputs.map { it.tensor } }.toSet()

        // 1. Encode phase (CLIP text encoder — runs once).
        val preUses = HashMap<String, Int>()
        topo.preActions.forEach { a -> a.inputs.forEach { preUses[it.tensor] = (preUses[it.tensor] ?: 0) + 1 } }
        unetPersistentInputs.forEach { preUses[it] = (preUses[it] ?: 0) + 1 }
        postNeeded.forEach { preUses[it] = (preUses[it] ?: 0) + 1 }

        for (action in topo.preActions) {
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            val outBuffers = allocateOutputs(action)
            val inBuffers = bindInputs(action, values)
            runGraphAction(action, inBuffers, outBuffers)
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            storeVerifiedOutputs(action, outBuffers, values)
            for (b in action.inputs) {
                val left = (preUses[b.tensor] ?: 1) - 1
                preUses[b.tensor] = left
                if (left == 0) values.remove(b.tensor)
            }
            completed++
            timber.log.Timber.d("ImageGen: action %d/%d %s done at %d ms", completed, totalProgress, action.phase, (System.nanoTime() - t0) / 1_000_000)
            onProgress(ImageGenProgress(completed, totalProgress, action.phase, 0))
        }

        // 2. Initialize starting latent x_T.
        val initNoise = requireNotNull(values.remove(topo.noiseTensor)).also { it.rewind() }.asFloatBuffer()
        val latentSize = initNoise.limit()
        val sigma0 = sigmaAt(schedule[0])
        val latent = if (img2img != null) {
            require(img2img.latents.size == latentSize) { "Latent size ${img2img.latents.size} != $latentSize" }
            FloatArray(latentSize) { i -> (img2img.latents[i] + sigma0 * initNoise.get(i)).toFloat() }
        } else {
            FloatArray(latentSize) { i -> (sigma0 * initNoise.get(i)).toFloat() }
        }
        // Drop any extra unused normal externals from the 1-step manifest.
        manifest.externals.filter { it.kind == "normal" }.forEach { values.remove(it.tensor) }

        // 3. Multi-step Euler Ancestral denoising loop.
        for (stepIdx in 0 until steps) {
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            val t = schedule[stepIdx]
            val sigma = sigmaAt(t)
            val sigmaNext = if (stepIdx + 1 < steps) sigmaAt(schedule[stepIdx + 1]) else 0.0

            values[topo.timestepTensor] = floatBuffer(1).apply { putFloat(t.toFloat()); rewind() }
            val scaleFactor = (1.0 / kotlin.math.sqrt(sigma * sigma + 1.0)).toFloat()
            values[topo.scaledTensor] = floatBuffer(latentSize).apply {
                for (i in 0 until latentSize) putFloat(latent[i] * scaleFactor)
                rewind()
            }

            // Per-step refcount for UNet intermediates (never frees CLIP embeddings or timestep).
            val stepUses = HashMap<String, Int>()
            topo.unetActions.forEach { a -> a.inputs.forEach { stepUses[it.tensor] = (stepUses[it.tensor] ?: 0) + 1 } }
            stepUses[topo.epsTensor] = (stepUses[topo.epsTensor] ?: 0) + 1

            for (action in topo.unetActions) {
                if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
                val outBuffers = allocateOutputs(action)
                val inBuffers = bindInputs(action, values)
                runGraphAction(action, inBuffers, outBuffers)
                if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
                storeVerifiedOutputs(action, outBuffers, values)
                for (b in action.inputs) {
                    val left = (stepUses[b.tensor] ?: 1) - 1
                    stepUses[b.tensor] = left
                    if (left == 0 && b.tensor !in unetPersistentInputs && b.tensor != topo.timestepTensor) {
                        values.remove(b.tensor)
                    }
                }
                completed++
                timber.log.Timber.d(
                    "ImageGen: step %d/%d action %d/%d denoise done at %d ms",
                    stepIdx + 1, steps, completed, totalProgress, (System.nanoTime() - t0) / 1_000_000
                )
                onProgress(ImageGenProgress(completed, totalProgress, "denoise", stepIdx + 1))
            }

            val epsBuf = requireNotNull(values.remove(topo.epsTensor)).also { it.rewind() }.asFloatBuffer()
            if (sigmaNext <= 0.0) {
                val s = sigma.toFloat()
                for (i in 0 until latentSize) {
                    latent[i] = latent[i] - s * epsBuf.get(i)
                }
            } else {
                val sigmaSq = sigma * sigma
                val sigmaNextSq = sigmaNext * sigmaNext
                val sigmaUp = minOf(
                    sigmaNext,
                    kotlin.math.sqrt((sigmaNextSq * (sigmaSq - sigmaNextSq) / sigmaSq).coerceAtLeast(0.0))
                )
                val sigmaDown = kotlin.math.sqrt((sigmaNextSq - sigmaUp * sigmaUp).coerceAtLeast(0.0))
                val dt = (sigmaDown - sigma).toFloat()
                val sUp = sigmaUp.toFloat()
                for (i in 0 until latentSize) {
                    latent[i] = latent[i] + epsBuf.get(i) * dt + random.nextGaussian().toFloat() * sUp
                }
            }
        }

        // Release UNet persistent tensors before loading the VAE decoder.
        unetPersistentInputs.filter { it !in postNeeded }.forEach { values.remove(it) }
        values.remove(topo.timestepTensor)
        values[topo.stepOutTensor] = floatBuffer(latentSize).apply {
            for (i in 0 until latentSize) putFloat(latent[i])
            rewind()
        }

        // 4. Decode phase (VAE decoder — runs once).
        val postUses = HashMap<String, Int>()
        topo.postActions.forEach { a -> a.inputs.forEach { postUses[it.tensor] = (postUses[it.tensor] ?: 0) + 1 } }
        postUses[manifest.output] = (postUses[manifest.output] ?: 0) + 1

        for (action in topo.postActions) {
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            val outBuffers = allocateOutputs(action)
            val inBuffers = bindInputs(action, values)
            runGraphAction(action, inBuffers, outBuffers)
            if (cancelled) throw java.util.concurrent.CancellationException("Image generation cancelled")
            storeVerifiedOutputs(action, outBuffers, values)
            for (b in action.inputs) {
                val left = (postUses[b.tensor] ?: 1) - 1
                postUses[b.tensor] = left
                if (left == 0) values.remove(b.tensor)
            }
            completed++
            timber.log.Timber.d("ImageGen: action %d/%d %s done at %d ms", completed, totalProgress, action.phase, (System.nanoTime() - t0) / 1_000_000)
            onProgress(ImageGenProgress(completed, totalProgress, action.phase, steps))
        }

        val out = requireNotNull(values[manifest.output]).also { it.rewind() }.asFloatBuffer()
        return FloatArray(out.limit()).also { out.get(it) }
    }

    private fun allocateOutputs(action: ImageBundleManifest.Action): Map<String, ByteBuffer> =
        action.outputs.associate { o ->
            val outBytes = safeByteSize(safeElementCount(o.shape), bytesOf(o.dtype))
            o.name to ByteBuffer.allocateDirect(outBytes).order(ByteOrder.nativeOrder())
        }

    private fun bindInputs(action: ImageBundleManifest.Action, values: Map<String, ByteBuffer>): Map<String, ByteBuffer> =
        action.inputs.associate { b ->
            b.name to requireNotNull(values[b.tensor]) { "Missing tensor ${b.tensor}" }.also { it.rewind() }
        }

    private fun runGraphAction(
        action: ImageBundleManifest.Action,
        inBuffers: Map<String, ByteBuffer>,
        outBuffers: Map<String, ByteBuffer>,
    ) {
        loader.load(action.model).use { graph ->
            current = graph
            try {
                if (cancelled) {
                    graph.cancel()
                    throw java.util.concurrent.CancellationException("Image generation cancelled")
                }
                graph.run(action.signature, inBuffers, outBuffers)
            } finally {
                current = null
            }
        }
    }

    private fun storeVerifiedOutputs(
        action: ImageBundleManifest.Action,
        outBuffers: Map<String, ByteBuffer>,
        values: HashMap<String, ByteBuffer>,
    ) {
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

    private fun safeElementCount(shape: List<Int>): Int {
        var total = 1
        for (dim in shape) {
            require(dim > 0) { "Invalid tensor dimension: $dim" }
            total = Math.multiplyExact(total, dim)
        }
        return total
    }

    private fun safeByteSize(count: Int, bytesPerElem: Int): Int {
        val bytes = Math.multiplyExact(count, bytesPerElem)
        require(bytes in 1..MAX_BUFFER_BYTES) { "Tensor buffer size out of bounds: $bytes" }
        return bytes
    }

    private fun floatBuffer(count: Int) = ByteBuffer.allocateDirect(safeByteSize(count, 4)).order(ByteOrder.nativeOrder())
    private fun direct(bytes: ByteArray) = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.rewind() }
    private fun bytesOf(dtype: String) = when (dtype) { "float32", "int32" -> 4; "int64" -> 8; "float16" -> 2; else -> error("Unsupported dtype $dtype") }

    companion object {
        private const val MAX_BUFFER_BYTES = 256 * 1024 * 1024
        private const val MAX_STEPS = 8

        /**
         * Trailing timestep schedule matching Diffusers'
         * `EulerAncestralDiscreteScheduler(timestep_spacing="trailing")` used by
         * SD-Turbo: e.g. 1 → [999], 2 → [999, 499], 4 → [999, 749, 499, 249].
         */
        fun trailingTimesteps(steps: Int): IntArray {
            val n = steps.coerceIn(1, MAX_STEPS)
            val stepRatio = 1000.0 / n
            return IntArray(n) { k ->
                kotlin.math.round(999.0 - k * stepRatio).toInt().coerceIn(1, 999)
            }
        }

        /** Multi-step img2img schedule starting from `img2imgTimestep(strength)`. */
        fun img2imgTimesteps(strength: Float, steps: Int): IntArray {
            val n = steps.coerceIn(1, MAX_STEPS)
            val tStart = img2imgTimestep(strength)
            return IntArray(n) { k ->
                kotlin.math.round(tStart.toDouble() * (n - k) / n).toInt().coerceIn(1, 999)
            }
        }

        /** Strength (0,1] → discrete training timestep (1..999). */
        fun img2imgTimestep(strength: Float): Int {
            require(strength.isFinite()) { "Strength must be finite" }
            return (999f * strength).let { kotlin.math.round(it).toInt() }.coerceIn(1, 999)
        }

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
            require(width in 1..2048 && height in 1..2048) { "Invalid output dimensions ${width}x${height}" }
            val plane = Math.multiplyExact(width, height)
            require(chw.size >= Math.multiplyExact(plane, 3)) { "Output too small" }
            return IntArray(plane) { i ->
                fun ch(c: Int) = (chw[c * plane + i] * 255f + 0.5f).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
            }
        }
    }
}
