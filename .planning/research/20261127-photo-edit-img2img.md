# Photo templates (upload / take a photo → restyle): feasibility

Owner ask (2026-11-27): ChatGPT-style "Trending" templates that take a photo
(e.g. "90s anime", "80s flashback", "caricature") and restyle it.

## Status: IMPLEMENTED (2026-11-28)

Probed the bundle (scheduler graphs are arithmetic: initial = ε·14.6146,
scale = x/√(σ²+1), step = x − σ·ε̂; timestep t17 = 999 is a UNet input), so
img2img needs no re-export: the runner computes those three for σ(t) and
feeds t, start latent = photo + σ(t)·ε. Photo → latent with the TAESD encoder
converted to LiteRT (4.9 MB asset, MIT, |Δ| vs torch 1e-5;
tools/imagegen/convert_taesd_encoder.py). Pixel 8: ~69 s per photo.

Key finding: without a subject in the prompt, strong restyles drift away from
the person; with it ("an old man with a white beard") identity cues survive.
So photo templates ask "What is in your photo?" after the photo is chosen.
Strengths: anime 0.85, watercolor/oil 0.9, sketch/3D 0.8, 80s 0.85.

## Original analysis (before implementation)

`warped-community/SD-Turbo-Mobile-INT8-litert` (mirror of frankdu's
conversion) contains only text→image graphs: CLIP text encoder, UNet,
scheduler `initial`/`scale`/`step0` and the **VAE decoder**. There is no VAE
**encoder**, and the scheduler graphs + `constants/t17.bin` are compiled for
the single full-noise timestep. img2img needs both:

1. Photo → latent: a VAE encoder (SD 2.1 latent space, 4×64×64, ×0.18215).
   Candidate: TAESD encoder (~1.2 M params, MIT) converted to LiteRT with
   ai-edge-torch; a few MB, < 1 s on CPU.
2. Partial noise: add noise at strength s (t ≈ 999·s) and run 1–2 SD-Turbo
   steps from there → the `initial/scale/step` graphs (or their math in
   Kotlin) must accept the timestep, and the timestep embedding constant
   must be computed per t instead of the baked `t17.bin`.

## Plan (est. 1–2 days incl. on-device validation)

- Export TAESD encoder → `.tflite` (int8 or fp16), add as `encode_image`
  action + external "image" input to the manifest format (v2).
- Re-export scheduler graphs with timestep input (or move the Euler step to
  Kotlin: it is a few elementwise ops on a 4×64×64 tensor).
- UI: template detail gets "Upload photo" / "Take photo" (Photo Picker +
  TakePicture contract, no storage permission), center-crop to 512.
- Safety: photos of real people → identity edits are a Play policy area;
  block sexualised edits (PromptSafety) and keep the in-app report action.
- Quality caveat: SD-Turbo img2img at 512 px keeps composition/colors, not
  identity; "anime version of my kid" will look like *a* kid, not *the* kid.
  Be explicit about this in the template copy.
