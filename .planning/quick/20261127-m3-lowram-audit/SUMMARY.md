---
status: implemented
date: 2026-11-27
---

# Summary: Material 3 + 2 GB optimisation + logic audit

## Material 3
- Full light/dark ColorScheme (every role incl. surfaceContainer ladder); extended success/warning tokens (`WarpedTheme.extendedColors`).
- Full 15-role type scale; M3 shape scale (extraLarge 28dp).
- New Settings > Display: theme mode System/Light/Dark (SegmentedButton, default Dark) + Material You dynamic color (API 31+, now correct for light too).
- ~160 hardcoded colors in 23 UI files → tokens; inline Snackbars → SnackbarHost; settings slider persists on finish only.

## Logic fixes
- Download Resume/Retry crash (observeForever off main) + observer leak (new LiveData per call).
- Resume ignoring Range (200) wrote corrupt files; 416 on complete file; size check before registering a model.
- Retitle used REPLACE → cascade-deleted all messages; now column UPDATE + @Upsert.
- Chat turn never completed (per-turn shareIn): attachment re-sent, stuck spinner; added no-terminal-token reset.
- LM Studio: network errors swallowed / truncated stream saved as Done / error event followed by Done.
- SSE `data:` / `event:` without space now parsed (LM Studio, OpenAI, Anthropic, Compat).
- Attached document dropped when web grounding off.
- runBlocking network call on main in LmStudioHelper.cleanUp (ANR).
- Local context leaked across chats / deleted messages (historyKey in arm snapshot); switching chat stops in-flight generation.
- Engine unload/switch race; recovery now really reloads; no retry after deltas were emitted (duplicated text); closed sessions pruned.

## 2 GB performance
- onTrimMemory: no unload on UI_HIDDEN (every Home press reloaded the model); unload at RUNNING_CRITICAL/BACKGROUND, cache wipe only at COMPLETE.
- LowRamDevice: CPU backend preferred, KV cap maxNumTokens=4096, 256 MiB reserve; memory guard counts the model being replaced.
- Smart preset tiers by total RAM; ≤3 GB → ctx 1024 / 512 tokens / 2 threads.
- Images downscaled to ≤1024 px JPEG before base64/Room.
- Coil memory cache fixed 8/24 MB; download 64 KB reads, 256 KB buffered writes, checkpoint every 16 MB.
- Markdown: no language detection while streaming, memoized inline parses; chat list contentType; memory snapshot remembered in dialogs.
- Catalog recommends models that fit the device (LowRamCatalog).

## Device verification (Pixel 8, API 37, 2026-11-27)
- Download pause → resume (HTTP 206, no crash), cancel deletes partial file; size check passed (304005120 B).
- Light / dark / dynamic color switch live; system-bar icons follow app theme.
- Found + fixed on device: memory guard refused a 289 MB model with 737 MB free (flat 512 MiB reserve) → reserve scales with model size.
- Found + fixed: cancelled download lingered as a ghost "Paused" card on Models/selector screens.
- Found (pre-existing, reproduced on main): Gemma 3 270M on the GPU delegate emits only `<unusedNN>` (both 0.17.1 and 0.20.0); CPU answers correctly and inits in 0.3 s vs 15 s → models < 400 MB run on CPU.
- LiteRT-LM 0.17.1 → 0.20.0 (latest on Google Maven, 2026-11-23); GPU init 15 s → 3.6 s. Pulls kotlin-stdlib/reflect 2.4.0 at runtime.

- Gemma 4 E2B (2.41 GB, GPU) on device: correct answers, context kept across turns and across process restart; Home → return no longer unloads/reloads the engine.
- Found + fixed: drawer stayed open over chat after New Chat (close raced the model sheet) — now close then navigate.
- Found + fixed: empty "New Chat" rows piled up after process death — reuse persisted empty unbound row (DAO query + test).
- NEW context-window management (ContextWindow + LiteRTLmProvider.applyContextWindow): sliding window with hysteresis (rebuild at 75% of input budget down to 40%), system prompt kept, low-RAM cap honoured. Unit-tested.
- Unit tests run on a Java 25 launcher (LiteRT-LM 0.20.0 class files are major 69).

## 2 GB verification (emulator, 2 GB RAM, API 30 x86_64, 3-button nav)
- Low-RAM path active: CPU backend, Gemma 3 1B init 1.0 s, answer at 17.5 tok/s (TTFT 6.1 s); app PSS 834 MB, Graphics 0, ~780 MB still available; LMK killed Gmail, never Warped.
- Catalog on 2 GB recommends 17 small models smallest-first.
- Found + fixed: wizard Next/Done hidden under the 3-button nav bar (bottomBar lacked navigationBarsPadding) — blocked onboarding on most 2 GB phones.
- NEW local speed stats under each local reply (TurnStats: tokens · tok/s · ms first), both plain and agentic paths.
- Observed (emulator Gboard only): composing word re-inserted after send clears the field.

## Roadmap items delivered
- OpenAI / Anthropic / Ollama / Custom endpoints now chat (RemoteProviderHelper adapter in ProviderRouter.resolveHelper) — previously a hard error on every send although the form offers them. Verified end-to-end on device against LM Studio's OpenAI-compatible API over adb reverse.
- Memory-pressure unload deferred while a local answer is generating (EngineManager.begin/endGeneration); TRIM_COMPLETE still unloads. Tested.
- Prompt Lab and Benchmark reachable from Settings (were registered but had no entry point), with M3 back navigation. Verified on device.
- Catalog additions (Qwen3.5 0.8B, Qwen3 0.6B Fast, Ternary Bonsai 8B — all Apache-2.0, verified on HF) NOT applied: catalog policy (locked tests) requires warped-community mirrors, which only the owner can upload.

- Share-in: ACTION_SEND text/plain + PROCESS_TEXT ("Ask Warped") → chat draft (SharedTextInbox; applied by the visible chat, consumed after 1.5 s so transient cold-start destinations don't swallow it). Verified via the real system share sheet on a cold start.
- Read-aloud: speaker button under assistant replies (SpeechReader, lazy system TTS, markdown stripped, chunked). Verified audio on device.
- Conversation search in the drawer over titles AND message content (escaped LIKE). Verified on device.
- Per-chat system prompt (existing column, previously always null): dialog from the chat top bar, folded into LiteRT-LM systemInstruction with explicit priority, part of historyKey. Verified on device ("... Tokio BANANA").
- Found + fixed (own regression): a DB-reused fresh row was not claimed on first send → chat reopened unbound. Regression test added.
- Local speed stats now estimate tokens from characters ("~N tokens"); GPU streams multi-token chunks.

- Owner decisions applied: no eager model mount on open for ≤3 GB devices (model loads on first send; test); background generation via `shortService` foreground service (GenerationService/GenerationKeepAlive), verified: answer completes with app backgrounded, service stops after.
- Remote integrations verified on device against LM Studio: OpenAI (/v1/chat/completions), Anthropic (/v1/messages, over LAN), LM Studio native (LAN). Network failure shows a clean error (no stuck spinner).
- Catalog: removed 18 unusable entries (17 coming-soon pipelines + Qwen3 14B) from the app AND deleted their warped-community repos (owner-approved); Gemma 4 kept. Mirrored 10 new models + refreshed outdated qwen3.5-2b-vl into warped-community (sha256-verified). Catalog 64 → 56.
- Found + fixed: Qwen3.5 (thinks by default) returned empty answers — thinking OFF now sends an explicit `ThinkingConfig(false)`; safety net surfaces thought-only replies. Verified: 34 tok/s answer; Gemma 4 unaffected.

## Not done (deliberate)
- Startup preload of the last conversation's model: documented user decision ("opening a chat ALWAYS loads its local model").
- largeHeap kept (documented in AGENTS.md stack).
- SQLCipher raw key: changing passphrase format would break existing DBs without a migration.
- Agentic-loop retry dedup; history truncation for very long chats.

## Verification
- compileDebugKotlin, testDebugUnitTest (1019 tests, 0 failures), lintDebug (no new warnings), assembleDebug.

## Goal 2 (2026-11-27/28): the 20 improvements + local image generation

All 20 delivered on `feature/m3-lowram-audit` (PR #11 → beta):
1 regenerate/edit · 2 streaming draft persistence · 3 context meter · 4 quick params ·
5 personas · 6 .litertlm import · 7 storage manager · 8 HF search · 9 on-phone
OpenAI-compatible server (Settings › Local API) · 10 offline RAG library ·
11 hands-free voice · 12 local image generation · 13 widget/QS tile/shortcuts ·
14 export/backup · 15 thermal · 16 SQLCipher raw key · 17 localized errors ·
18 a11y · 19 tablets/foldables · 20 ChatImageGeneration split out of
ChatViewModel, real Baseline Profile (`:baselineprofile`, 27,943 rules; TTID
689 → 652 ms on Pixel 8), instrumented tests in CI (emulator job; 4 rotted
tests fixed). IME composing-word re-insert after send fixed (logic +
unit test; needs a manual Gboard check). Cloud presets: OpenAI, Anthropic,
Gemini, DeepSeek, Kimi, NVIDIA, OpenCode.

### Local image generation
- SD-Turbo INT8 on LiteRT CPU, bundle mirrored to
  `warped-community/SD-Turbo-Mobile-INT8-litert` (1.32 GB, SHA-256 verified,
  Range resume). Shown only on ≥ 6 GB-class devices.
- Pixel 8: 512×512 in 64–89 s (VAE decode ≈ 60 s of it), peak PSS 1.9 GB,
  chat model unloaded first; survives backing out of the chat.
- In chat: "Create an image" → Trending | Templates (16 text-only templates,
  thumbnails generated on-device) → "1 of N" guided questions → image with
  time-based progress, Stop, Regenerate (new seed), report, save/share.
- Not possible yet: photo templates (img2img) — bundle has no VAE encoder;
  plan in research/20261127-photo-edit-img2img.md.
- Quality levers ranked in research/20261127-image-quality.md
  (prompt translation via local LLM, TAESD previews, SDXL-Turbo HQ, ESRGAN ×4).

### Incident
- 2026-11-28: running baseline-profile/benchmark Gradle tasks on the owner's
  Pixel uninstalled Warped and wiped its data (allowBackup=false). Image bundle
  re-downloaded; chat models, chats, endpoints/API keys must be re-added by the
  owner. Device tasks now emulator-only.
