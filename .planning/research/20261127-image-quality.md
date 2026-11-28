# Improving on-device image quality (SD-Turbo LiteRT) — research report

Date: 2026-11-27 · Scope: research only, no app code changed.
Baseline: `warped-community/SD-Turbo-Mobile-INT8-litert` (mirror of `frankdu/SD-Turbo-Mobile-INT8-LiteRT`), 512², 1 step, LiteRT `Interpreter` + XNNPACK, 4 threads.
Pixel 8 (owner measurement): CLIP ~1 s · UNet ~10 s · VAE ~60 s · total 65–77 s · peak PSS ~1.9 GB.

Legend: **[V]** verified (link, or I inspected the file myself) · **[E]** estimate or inference · **[U]** unknown, needs a test.

---

## Findings from inspecting the bundle (new, all [V])

I parsed the three small sampler graphs with the `tflite` flatbuffer reader and read `manifest.json`, `quantization.json`, `fp16-recipe.json`, `conversion/quantize_phone.py` and `validation/*`:

1. **The sampler is plain elementwise maths, and the UNet already takes the timestep as an input.**
   - `initial` = noise × 14.614647 (σ_max).
   - `scale0` = x × 0.06826489, which is 1/√(σ²+1).
   - `step0` = Euler-ancestral step to σ=0, so it outputs `x − σ·ε` (the denoised latent). The second noise input `t56` is wired in but has no effect at 1 step.
   - `t17.bin` = `999.0`, fed to `unet-submod_0` as tensor input `t17`.
   - **So multi-step needs no re-export of the UNet.**
2. **frankdu's 4-step SDXL-Turbo bundle uses the same `word-image-litert-v1` format and the same σ schedule.**
   - Its manifest repeats the 41 UNet shards 4× (164 actions) with timestep constants 999/749/499/249, plus `scale0..3` and `step0..3` graphs.
   - Its `step0` constants (σ 14.6146 → σ_down 4.08 / σ_up 3.919, and so on) match what I computed from SD-Turbo's `scheduler_config.json`: scaled_linear 0.00085–0.012, trailing spacing.
   - Warped's `WordImageRunner` is already generic over such plans.
3. **Quantization (from `quantization.json` and `quantize_phone.py`).**
   - CLIP and UNet use `dynamic_wi8_afp32`: INT8 per-channel weights, float activations.
   - **The VAE is already FP16-weight / FP32-compute** (`fp16-recipe.json`: float_casting, 16-bit, compute FLOAT), 99.3 MB.
   - The sampler graphs are FP32.
   - FP32 source: 5.03 GB. INT8: 1.32 GB.
4. **INT8 damage is mostly composition drift, not a visible drop in quality.**
   - I viewed `validation/comparison.png` (FP32 vs INT8, same seed, apple / teapot / cat). Quantization changes layout: a different number of apples, an added saucer, an added collar. Sharpness, colour and artefacts look comparable.
   - Desktop timing: FP32 14.5 s vs INT8 10.4 s. RSS is about the same (2.5 vs 2.4 GB), because only one graph is loaded at a time.
   - No PSNR is published, despite the README's claim.
5. **VAE vs UNet compute.**
   - On Tensor G5: decode+save 19.2 s, denoise 6.1 s ([validation/android-cpu.json](https://huggingface.co/frankdu/SD-Turbo-Mobile-INT8-LiteRT/blob/main/validation/android-cpu.json)).
   - The VAE decoder at 512² costs about 1.2 TMAC vs about 0.4 TMAC for the SD2.1 UNet at 64² **[E]**, so the VAE is inherently the most expensive stage.
   - On Pixel 8 the VAE/UNet ratio (6×) is worse than on G5 (3×). That hints at thread placement: `availableProcessors()=9` is clamped to 4, and those 4 threads may land on A510 little cores **[U]**.

---

## TL;DR — top 5, ranked by quality gain ÷ effort

| # | Recommendation | Gain | Effort | Added MB | Added RAM | Time (Pixel-8 class) | License |
|---|---|---|---|---|---|---|---|
| 1 | Prompt pipeline: translate non-English to English, remove negations, LLM prompt expansion | High for ES users | 1–2 d | 0 | 0 (sequential with the LLM) | +2–8 s LLM **[E]** | n/a (app's own LLM) |
| 2 | TAESD decoder as LiteRT: live previews, best-of-4 seeds, optional "Fast" final | High (perceived) | 3–5 d | +2.5 MB (fp16) | Peak likely **lower** **[E]** | ~2–4 s per decode vs 60 s **[E]** | MIT |
| 3 | SDXL-Turbo INT8 as an optional "HQ" model, 1-step manifest | High | 3–5 d | +3.5 GB download | Same peak (1.75 GiB on G5) **[V]** | ~90 s full VAE / ~35 s TAESDXL **[E]** | Stability Community (same as today) |
| 4 | "Enhance" button: Real-ESRGAN general x4v3 LiteRT | Medium (sharpness) | 1–2 d | +3.5 MB | ~200 MB **[E]** | ~9–14 s CPU for 512→2048 **[V/E]** | BSD-3-Clause |
| 5 | Multi-step "Detail" mode (2–4 steps) via manifest only | Low–medium, **[U]** | 1 d + A/B test | ~0 | 0 | +10 s per extra step | Same |

### 1. Fix the prompt pipeline (translate, de-negate, expand)

**Why.**
- SD-Turbo's text encoder is OpenCLIP ViT-H/14, "trained with the 2 Billion sample English subset of LAION-5B… not purposely trained or evaluated on other languages" **[V]** ([model card](https://huggingface.co/laion/CLIP-ViT-H-14-laion2B-s32B-b79K)).
- Warped ships EN and ES. Free-text template answers are "passed through as-is" (`ImageTemplates.kt`), and the Imagine and chat prompts go straight to CLIP (`ChatViewModel.generateImageInChat`, `ImagineViewModel`).
- A Spanish prompt therefore gets English-subword fragments, which is probably the single biggest quality loss for Spanish-speaking users **[E]**.
- CLIP also has "affirmation bias": models favour the positive concept and largely ignore negation **[V]** ([NegBench, CVPR 2025](https://arxiv.org/abs/2501.09425)).
- The `poster` and `logo` recipes end in **"no text"**. That injects the concept *text*, which pushes toward fake glyphs **[E, consistent with NegBench]**.
- Negative prompts do not exist for SD-Turbo: "does not make use of `guidance_scale` or `negative_prompt`" **[V]** ([sd-turbo card](https://huggingface.co/stabilityai/sd-turbo)).

**Steps.**
1. `ImageTemplates.kt`: remove `", no text"` from the `poster` and `logo` recipes. Add positive substitutes such as `"clean shapes, solid background, minimal"`. Keep the UI copy "add titles later".
2. Add `ImagePromptPreparer` (domain layer).
   - Run a cheap language check: ASCII ratio, a Spanish stopword list, `¿¡ñáéíóú`.
   - If the text is not English **and** a local chat model is installed, run one short completion on `EngineManager` **before** `engineManager.unloadNow()`. The image engine already unloads the LLM, so the two never coexist.
   - System prompt: *"Rewrite as a short English image description for Stable Diffusion: subject first, then medium/style, setting, lighting. Max 40 words. No negations. Output only the description."*
   - Reuse the existing `translate` template machinery in `domain/prompt/PromptTemplateConfigs.kt`.
   - For template answers, translate only the user-typed slot values, then call `buildPrompt`.
3. Optional "Improve my prompt" toggle, off by default: the same call expands one- to three-word prompts into subject + style + lighting.
4. Token budget. `ClipBpeTokenizer` silently truncates to 77 tokens (75 usable). Count tokens after preparing the prompt, drop trailing style words first, and keep the subject in the first ~20 tokens **[E: CLIP weights early tokens more heavily, community consensus]**.
5. Show the final English prompt under the image (the "stats" line already exists) so users learn what works.
6. No LLM installed: fall back to the raw prompt plus a hint "English prompts work best".

**Cost.**
- 0 MB.
- Time: a 1–4 B model, ~60 output tokens, ~2–8 s if it is already loaded; +5–15 s cold load **[E]**.
- License: n/a.
- Optional dedicated translator: `litert-community/TranslateGemma-4B-IT` (Gemma terms) exists, but 4B is overkill here **[V listing]**.

### 2. TAESD: previews, best-of-N, fast mode

**Why.**
- At one step, quality varies mostly *per seed* (composition, anatomy). Letting the user pick the best of 4 is the cheapest way to raise perceived quality.
- The current cost structure punishes this: every candidate pays the 60 s VAE.
- TAESD is a ~1.2 M-parameter decoder (vs 49.5 M for the SD VAE decoder), uses only Conv/ReLU/Resize/Tanh, supports SD1/SD2 latents, and is MIT-licensed **[V]** ([madebyollin/taesd](https://github.com/madebyollin/taesd), [HF](https://huggingface.co/madebyollin/taesd)).
- The author's caveat: TAESD "tends to fudge fine details", and the full VAE is recommended for final quality **[V]**.
- **No TFLite/LiteRT export exists**: I searched HF (`search=taesd`, `filter=tflite`) and found only ONNX/OpenVINO/MLX builds **[V]**. You convert it yourself, which is trivial because the op set is tiny.

**Steps.**
1. One-off desktop script (scratch tooling, not in the APK):
   - `diffusers.AutoencoderTiny.from_pretrained("madebyollin/taesd").decoder`.
   - Export the raw `decoder` module, which outputs [0,1], not `AutoencoderTiny.decode`, which rescales to [-1,1].
   - Fixed input `[1,4,64,64]`, then `litert_torch.convert(...)` and an FP16 float-casting recipe (same tool as frankdu's VAE).
   - Validate on desktop against `diffusers` with `run_portable.py`-style code.
   - Input is the UNet-space latent `t57`. AutoencoderTiny uses `scaling_factor=1.0`, so no 1/0.18215 is needed. **[U] Confirm the full VAE graph applies 1/0.18215 internally** (dump `vae-submod_0`'s first ops).
   - Publish `taesd_decoder.tflite` to the warped-community mirror (MIT, keep the LICENSE).
2. Manifest: add optional `"preview": {"model": "graphs/taesd_decoder.tflite", "input": "t57"}` and a `manifest-fast.json` variant whose last action is TAESD instead of `vae-submod_0`. The runner needs no change for the fast variant.
3. `WordImageRunner`: add `generateLatent(prompt, seeds: List<Long>)`.
   - Run CLIP once.
   - Run the UNet **shard-major**: load each of the 14 shards once and run it for all N candidates, keeping N activation sets (roughly 30–50 MB each **[E]**). That avoids 4× graph loads and XNNPACK weight repacking.
   - Then run TAESD per candidate and emit the bitmaps as progress.
   - Then `decodeFull(latent)` with the existing VAE for the chosen one.
4. UI (chat and Imagine): a 2×2 grid of TAESD previews, then tap → "Finishing…" (full VAE). Add a "Keep fast version" action. Also stream a TAESD preview right after the UNet, so the 60 s VAE wait shows a real image.
5. A free fallback for previews is a 4×3 linear "latent→RGB" projection (64×64, blurry), as ComfyUI does. Fit the coefficients yourself with least squares on a few decoded latents to avoid any GPL concern.

**Cost.**
- +2.5 MB (fp16) or 4.9 MB (fp32).
- TAESD at 512² is about 70 GMAC vs about 1.2 TMAC for the full VAE (I computed it from the layer list), about 17× less, so **~2–4 s on Pixel 8 CPU [E]**.
- Best-of-4 time to previews ≈ 1 + 4×10 + 4×3 ≈ **~55 s**, then +60 s for the chosen full decode **[E]**.
- "Fast" single image ≈ **~15 s** total, vs ~70 s today **[E]**.
- RAM: the TAESD graph is tiny, so a TAESD-only run should peak well below today's 1.9 GB, which is set by the VAE **[E]**.
- License: MIT.

### 3. SDXL-Turbo as an "HQ" model (1-step manifest, same runtime)

**Why.**
- Stability's own SD-Turbo card: "The quality and prompt alignment is lower than that of SDXL-Turbo" **[V]**. SDXL-Turbo's native resolution is also 512² **[V]** ([card](https://huggingface.co/stabilityai/sdxl-turbo)).
- `frankdu/SDXL-Turbo-Mobile-INT8-LiteRT` uses the same format: 3.53 GB, largest graph 99.3 MB, **peak RSS 1.75 GiB**, 86.9 s at 4 steps on Pixel 10 Pro Fold CPU (encode 3.1 s, denoise 62.8 s, decode 20.3 s) **[V]** ([repo](https://huggingface.co/frankdu/SDXL-Turbo-Mobile-INT8-LiteRT), validation/android-cpu.json).
- License: the same Stability AI Community License (I checked the LICENSE.md headers; both are dated 2024-07-05) **[V]**, so there is no new legal burden.

**Steps.**
1. Mirror the repo to warped-community.
2. Write a **1-step** manifest: actions `clip0*`, `clip1*`, `context`, `initial`, `scale0`, one pass of `unet-submod_0..40` with `t40=999`, then a **final step to σ=0**, then `vae`.
   - SD-Turbo's `step0-submod_0.tflite` is exactly that graph: same σ_max 14.614647, shape [1,4,64,64], output `x − σε`. I verified this.
   - Drop `scale1..3`/`step1..3` and their constants from `files`.
3. `ImageBundles`: turn `SD_TURBO` into a list, add `SDXL_TURBO`, keep per-bundle `bundleDir`, and show size/time in the download UI. Gate it to ≥8 GB devices, or let the user opt in on 6 GB.
4. Check the `tokenizer1` (bigG) spec's fixtures pass in `ClipBpeTokenizer`, and that `t38` time-ids `(512,512,0,0,512,512)` are kept.
5. Desktop A/B (`run_portable.py`) of SD-Turbo 1-step vs SDXL-Turbo 1-step vs 4-step, on the 16 template prompts, before shipping.
6. If #2 is done, use **taesdxl** (MIT) for SDXL previews. The SDXL latent space differs from SD2's.

**Cost.**
- +3.5 GB download/disk.
- Peak 1.75 GiB measured on G5 **[V]**, unmeasured on Pixel 8 **[U]**.
- Pixel 8 time, 1 step: ~3–5 s encode + ~25 s UNet (G5 15.7 s/step × ~1.6 Pixel 8 factor) + ~60 s VAE ≈ **~90 s**, or **~35 s** with TAESDXL **[E]**.
- 4 steps ≈ ~165 s. That is too close to the `shortService` limit, so don't ship 4 steps on Pixel 8.

### 4. "Enhance" (4× super-resolution) with Real-ESRGAN general x4v3

**Why.** A 512² image shown full-screen on a 1080p+ phone is upscaled by the OS (blurry). Real-ESRGAN adds plausible detail and sharp edges.

**Ready-made asset.** [`litert-community/real-esrgan-x4v3-litert`](https://huggingface.co/litert-community/real-esrgan-x4v3-litert) **[V]**:
- realesr-general-x4v3 (SRVGGNetCompact, ~1.2 M params), **3.5 MB FP16, BSD-3-Clause**.
- Input 128×128 NHWC [0,1]; output 512×512 **NCHW**.
- **Pixel 8a CPU (XNNPACK, 4 threads) 532 ms per tile**; GPU delegate v2 40 ms per tile.

**Steps.**
1. Add the model as a tiny optional download, or bundle it (3.5 MB).
2. `ImageUpscaler`: tile 512² into 128² tiles with an 8–16 px overlap (6×6 = 36 tiles with overlap, or 16 without), feather-blend the seams, and assemble 2048².
3. For chat, downscale to 1024² (Lanczos) and store a **file URI, not a base64 data URL**. Today `generatedImageDataUrl` puts a JPEG in a Room message, and 2048² would bloat it to ~1 MB.
4. Make it an explicit button ("Enhance ×4"), not automatic. It can over-smooth faces and textures into a "plastic" look **[E, known Real-ESRGAN trait]**.
5. Optional: the anime model `realesr-animevideov3` (BSD-3, from the same xinntao repo) for the anime/sticker/logo templates. **[U] It is not converted yet.**

**Cost.**
- +3.5 MB.
- Time: 16 tiles × 0.53 s ≈ **~9 s**, ~14 s with overlap, on Tensor G3 CPU **[V per-tile, E total]**. Under 1 s if the LiteRT GPU accelerator works **[U]**.
- RAM: ~200 MB, mostly the 2048² output buffers **[E]**.

### 5. Multi-step "Detail" mode (A/B first)

**Why it is cheap.** The UNet takes the timestep as input, and the format already expresses multi-step plans (SDXL-Turbo bundle) **[V]**. SD-Turbo shares SDXL-Turbo's σ schedule, so the trailing timesteps are:

| Steps | Timesteps | σ |
|---|---|---|
| 2 | 999, 499 | 14.615, 1.613 |
| 4 | 999, 749, 499, 249 | 14.615, 4.082, 1.613, 0.693 |

I computed these values **[V]**.

**Why it is uncertain.** In the ADD paper's SD2.1-based ablation (ADD-M), the metrics barely move with more steps **[V]** ([arXiv 2311.17042](https://arxiv.org/html/2311.17042)):

| Steps | FID | CLIP score |
|---|---|---|
| 1 | 20.6 | 0.319 |
| 2 | 20.8 | 0.321 |
| 4 | 20.3 | 0.317 |

- Human-preference gains from more steps are shown only for ADD-XL.
- Expect finer texture and a slightly different look, not a different league.

**Steps.**
1. Author `manifest-4step.json`: the SD-Turbo actions with the UNet block repeated 4×, constants `t17`/`749`/`499`/`249`, 4 noise externals, and `scale1..3`/`step0..3`.
   - The SDXL-Turbo bundle's sampler graphs have numerically identical constants and shapes, so they can be reused.
   - Cleaner: emit your own five 1–2 KB graphs with a 20-line TF script, or add a built-in "euler_ancestral" action kind in Kotlin.
   - For 2 steps, emit new step graphs (σ 14.615 → 1.613 → 0).
2. A/B on desktop with `run_portable.py` (it already reads any manifest) over the 16 templates × 4 seeds. Ship only if it is visibly better.
3. With shard-major execution (#2) the cost is roughly +10 s per step.

---

## Details per question

### Q1. Quality levers inside SD-Turbo

- **Steps (1–4).**
  - The card says "1 to 4 steps", and "a single step is enough" **[V]**.
  - The bundle does not limit this: no UNet re-export is needed (see the findings and #5). Effort is low.
  - The gain is uncertain for the SD2.1-based model (ADD-M numbers above).
  - Note: the frankdu export uses an *ancestral* step, while SD-Turbo's diffusers config is plain `EulerDiscreteScheduler`. At 1 step they are identical; at 2–4 steps ancestral injects fresh noise. That is fine for ADD models (SDXL-Turbo uses ancestral), but test both **[E]**.
- **Guidance.** Confirmed off: "does not make use of `guidance_scale` or `negative_prompt`" **[V]**. Turning CFG on (two UNet passes per step) is out of distribution for ADD models and doubles UNet time. Not recommended **[E]**.
- **Prompt engineering for SD-Turbo / OpenCLIP ViT-H.**
  - English only **[V]**. 75 usable tokens (hard truncation in `ClipBpeTokenizer`) **[V]**.
  - No negation or negative prompts **[V]**. Put the subject first. Use concrete medium and lighting words ("watercolor", "studio light", "isometric 3d render"); the current recipes already do this well.
  - SD 2.x-family models respond more weakly to artist names and to "masterpiece/trending on artstation" tags than SD1.5, because of OpenCLIP and LAION filtering **[E, widely reported]**.
  - The sd-turbo card's own example uses plain descriptors plus "Pixar, Disney, 8k" **[V]**.
  - Keep prompts to one subject and avoid text and multiple people. The card says it "cannot render legible text" and that "faces and people… may not be generated properly" **[V]**.
- **Resolution 768.**
  - The graphs have fixed shapes (latent 64×64). 768 would mean re-exporting the UNet and VAE.
  - VAE cost would grow ~2.25× (≈135 s on Pixel 8) **[E]**.
  - SD-Turbo is trained and evaluated at 512² ("standardized resolution of 512x512" in ADD **[V]**). Non-native sizes tend to duplicate subjects **[E]**.
  - **Use 512 + Real-ESRGAN instead.**
- **Seed batching.** This is the strongest lever. UNet 10 s vs VAE 60 s makes "many cheap latents, decode one" very attractive (#2). The batch dimension is fixed at 1 in the graphs, so batch by looping, shard-major.

### Q2. INT8 quantization damage

- **What was done [V].**
  - CLIP and UNet: `dynamic_wi8_afp32` (weights INT8 per-channel, activations FP32, dynamic-range quantization).
  - VAE: FP16 weights, FP32 compute.
  - Sampler: FP32.
  - Tools: ai-edge-quantizer 0.10.0 with a chunking fix, litert-cli-nightly 0.3.0.dev20261024.
- **Visible effect [V, my visual check of comparison.png].**
  - Composition changes for the same seed.
  - Detail and artefact level look on par with FP32 at 512².
  - The VAE is already FP16, so **"FP16 VAE" is already done**.
- **Options.**
  - **FP16-weight UNet** with the same float_casting recipe as the VAE: +~0.85 GB download (UNet 0.87 → ~1.73 GB).
    - Per-shard RAM stays bounded (largest shard ~133 MB fp16; XNNPACK may unpack to fp32 at load, ~266 MB) **[E]**.
    - ~1.4× slower UNet (desktop FP32 vs INT8: 14.5 vs 10.4 s total) **[V desktop]**.
    - Expected gain: closer to FP32 composition; barely visible per-image quality gain **[E]**.
  - **FP32 UNet/CLIP** from `frankdu/SD-Turbo-LiteRT`: +3.7 GB for the same marginal gain. Not worth it.
  - **Mixed precision** (keep the first and last UNet shards and the attention projections in FP16): plausible, but needs a quality metric and a test harness first **[U]**.
- **Verdict:** low priority. Revisit only if A/B tests on the templates show INT8-specific artefacts.

### Q3. VAE → TAESD

- TAESD is MIT, ~1.22 M params per encoder/decoder, about 17× cheaper at 512² **[V params, E MACs]**, and softer in fine detail **[V author]**.
- Recommended split:
  - TAESD for live previews and the seed grid.
  - The full VAE for the final image by default.
  - An optional "Fast" mode with TAESD final (~15 s total) for drafts.
- There is no existing TFLite/LiteRT TAESD **[V, HF search]**. Converting it is a ~50-line script.
- A side benefit: TAESD also unlocks fast previews for img2img later (the encoder is already proposed in `20261127-photo-edit-img2img.md`).
- **Also worth one experiment (speed, not quality):** VAE threads. Try 4 vs 5–6 threads and pinning to big/mid cores on Pixel 8. G5's VAE/UNet ratio suggests Pixel 8's 60 s is partly thread placement **[U]**.

### Q4. Better models that could fit

| Model | Size / steps / res | Quality claim | LiteRT build? | License | Fit verdict |
|---|---|---|---|---|---|
| **SDXL-Turbo INT8 (frankdu)** | 3.53 GB, 1–4 steps, 512² | > SD-Turbo (Stability) **[V]** | **Yes, same format** **[V]** | Stability Community **[V]** | **Best near-term upgrade** (#3) |
| SD-Turbo multi-step | same bundle | small (ADD-M) **[V]** | yes (manifest) | same | #5 |
| **Nitro-E 512px-dist (AMD)** | 304 M DiT + Llama-3.2-1B encoder + DC-AE f32, 4 steps | GenEval 0.67 dist / 0.66 base **[V]** ([paper](https://arxiv.org/html/2510.27135v1)) | No | MIT (weights) **[V]** + Llama 3.2 Community License (encoder; "Built with Llama", 700 M MAU cap) **[E]**; DC-AE license **[U]** | Promising medium-term: small DiT, cheap f32 decoder. Needs our own litert-torch conversion. Llama 1B INT8 ~1.3 GB, sharded **[E]** |
| **SANA-Sprint 0.6B** | 0.6 B DiT + Gemma-2-2B encoder + DC-AE, 1–4 steps, 1024² | GenEval 0.72, 1 step **[V]** ([MIT Han Lab](https://hanlab.mit.edu/projects/sana-sprint)) | No | Apache-2.0 (diffusers repo) **[V]** + Gemma terms (encoder) | Strong quality. 2.6 B encoder + 1024² decode probably pushes past ~2 GB and 2 min on Pixel 8 **[E]**. Later |
| Bonsai-Image-ternary-4B / FLUX.2-klein (litert-community) | 4.3 GB+, 4 steps, 256–512 | high | yes | Apache-2.0 | Peak ~4 GB, 7–8 min on Pixel 8a (prior report). Too big |
| Z-Image-Turbo LiteRT | 6 B DiT + Qwen3-4B (3.5 GB), 8 steps + CFG, 256² | high, int8 PSNR 40 dB **[V]** ([card](https://huggingface.co/litert-community/Z-Image-Turbo-LiteRT)) | yes (GPU/NPU oriented) | Apache-2.0 | Too big and slow on CPU |
| iris-3b-Turbo LiteRT | 3 B pixel-space + Qwen3-VL-4B, 4 steps, 768² | — | yes | Apache-2.0 | Unvalidated on phones, too big |
| SDXS-512 (IDKiro) | ~0.3 B UNet, 1 step, TAESD-style VAE | trades quality for speed **[V]** | no | OpenRAIL++ | Faster, not better. No |
| SD1.5 + LCM-LoRA / Hyper-SD15 | ~1 GB, 4 steps | ≤ SD-Turbo 1-step per Stability's human eval **[V]** ([sd-turbo card](https://huggingface.co/stabilityai/sd-turbo)) | no | OpenRAIL-M / ++; Hyper-SD repo has mixed terms | No |
| BK-SDM / small-sd | pruned SD1.x | below SD1.5 | no | OpenRAIL-M | No |
| SnapGen / SnapGen++ (Snap) | 0.38–0.4 B, 1024² on iPhone ~1.4–1.8 s | GenEval 0.66 **[V]** | — | **No public weights found** **[V search]** | Not available |
| MobileDiffusion (Google) | — | — | — | no weights | Not available |
| MediaPipe Image Generator | SD1.5 | — | — | Apache-2.0 | Deprecated, code deleted (prior report) |
| Qualcomm AI Hub SD 1.5/2.1 | QNN context binaries | — | QNN only, not LiteRT CPU | Qualcomm AI Hub license | Snapdragon-only. No |
| Flux schnell / SD3.5 Medium | 12 B / 2.5 B + T5 | high | no | Apache / Stability | Too big |

### Q5. Post-processing

- **Real-ESRGAN general x4v3:** see #4. LiteRT-ready, BSD-3, 3.5 MB, 0.53 s per 128² tile on Pixel 8a CPU **[V]**.
- **4x-UltraSharp:** CC BY-NC-SA, **not commercial** **[E, OpenModelDB listing]**.
- **SPAN and other OpenModelDB models:** licenses vary per checkpoint and there are no TFLite builds. Not worth the vetting effort while x4v3 exists.
- **Face restoration:**
  - CodeFormer is **S-Lab License 1.0, non-commercial** without permission **[V]** ([LICENSE](https://github.com/sczhou/CodeFormer/blob/master/LICENSE)).
  - GFPGAN code is Apache-2.0, but it needs face detection + alignment + paste-back (RetinaFace/facexlib) and ~350 MB of models **[E]**.
  - SD-Turbo faces are usually small, and identity is synthetic anyway. **Skip.**
- **Mild unsharp mask** (Kotlin, ~20 ms) after the VAE: near-free, small crispness gain. Keep the radius small to avoid halos **[E]**.

### Q6. Other practical items

- **Spanish input → translation/expansion via the local LLM:** #1.
- **Aspect ratios.** The graphs are fixed at 512². Offer 4:3, 3:4 and 16:9 as **crops** of the 512² image, adding "centered composition, wide/tall framing" to the prompt, plus the ×4 upscale (#4). For example, 16:9 → 512×288 crop → 2048×1152. True non-square output needs re-exported static-shape graphs per ratio. Not worth it.
- **Seeds UX.** Show the seed (already done), add a "Vary" button (same prompt, new seed) and a "Same seed, edit prompt" option. With TAESD previews this is fast.
- **Storage.** Keep full-resolution PNGs in `imagegen/out`. Chat messages should reference files, not base64 JPEG data URLs, especially once upscaled.
- **Safety filter.** If upscaling or best-of-N ships, run the NSFW check from the prior report on the **chosen** image only.

---

## Not worth it (now)

- **CFG / negative prompts on SD-Turbo:** unsupported by design **[V]**; doubles UNet time.
- **768² or non-square native generation:** needs a re-export, VAE ~2.25× slower, and it is off-distribution.
- **FP32 UNet/CLIP:** +3.7 GB for marginal visible change **[V comparison]**. FP16 UNet only if A/B tests show INT8 artefacts.
- **SDXL-Turbo at 4 steps on Pixel 8:** ~165 s **[E]**, exceeds `shortService` comfort.
- **Bonsai/FLUX.2-klein, Z-Image-Turbo, iris-3b, Flux schnell, SD3.5 Medium:** RAM or time far above budget on 6–8 GB phones.
- **SD1.5 + LCM/Hyper-SD, BK-SDM, small-sd, SDXS:** not better than SD-Turbo 1-step.
- **Qualcomm AI Hub QNN models, MediaPipe Image Generator:** vendor-locked or dead.
- **CodeFormer** (non-commercial) and **GFPGAN** (heavy pipeline, low payoff).
- **4x-UltraSharp** (NC license) and **OpenAI Consistency Decoder** (much larger and slower than the VAE).

## Open questions to test (cheap)

1. Does `vae-submod_0` include the 1/0.18215 latent scale? This decides the TAESD input scaling.
2. Pixel 8 VAE with 4 vs 6 threads and thread affinity.
3. Desktop A/B grid: SD-Turbo 1 vs 2 vs 4 steps, and SDXL-Turbo 1 step, on the 16 template prompts × 4 seeds.
4. TAESD vs full-VAE side by side on the same latents (judge whether "Fast" mode is acceptable as a final).
5. Peak PSS on Pixel 8 for SDXL-Turbo 1-step.

## Sources

- SD-Turbo card: https://huggingface.co/stabilityai/sd-turbo · scheduler config: https://huggingface.co/stabilityai/sd-turbo/blob/main/scheduler/scheduler_config.json
- SDXL-Turbo card: https://huggingface.co/stabilityai/sdxl-turbo
- ADD paper: https://arxiv.org/html/2311.17042
- frankdu SD-Turbo INT8: https://huggingface.co/frankdu/SD-Turbo-Mobile-INT8-LiteRT (quantization.json, fp16-recipe.json, validation/)
- frankdu SDXL-Turbo INT8: https://huggingface.co/frankdu/SDXL-Turbo-Mobile-INT8-LiteRT · FP32: https://huggingface.co/frankdu/SD-Turbo-LiteRT
- TAESD: https://github.com/madebyollin/taesd · https://huggingface.co/madebyollin/taesd
- Real-ESRGAN LiteRT: https://huggingface.co/litert-community/real-esrgan-x4v3-litert
- OpenCLIP ViT-H: https://huggingface.co/laion/CLIP-ViT-H-14-laion2B-s32B-b79K
- NegBench: https://arxiv.org/abs/2501.09425
- Nitro-E: https://huggingface.co/amd/Nitro-E · https://arxiv.org/html/2510.27135v1
- SANA-Sprint: https://hanlab.mit.edu/projects/sana-sprint · https://huggingface.co/Efficient-Large-Model/Sana_Sprint_0.6B_1024px_diffusers
- Z-Image-Turbo LiteRT: https://huggingface.co/litert-community/Z-Image-Turbo-LiteRT · iris-3b: https://huggingface.co/frankdu/iris-3b-Turbo-LiteRT
- SDXS: https://huggingface.co/IDKiro/sdxs-512-dreamshaper
- SnapGen: https://snap-research.github.io/snapgen · SnapGen++: https://arxiv.org/html/2601.08303
- CodeFormer license: https://github.com/sczhou/CodeFormer/blob/master/LICENSE
- Prior Warped notes: `.planning/research/20261127-local-image-generation.md`, `20261127-photo-edit-img2img.md`
