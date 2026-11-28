# Warped improvement plan, synthesized from 4 lenses

I checked these claims in the code on `feature/m3-lowram-audit` and changed nothing. Five were confirmed:
- `ChatRepositoryImpl.kt:63` writes `systemPrompt = null`.
- `ProviderRouter.kt:145` throws `error(...)` for remote types other than LM Studio.
- `EngineManager.kt:380` treats `level >= TRIM_BACKGROUND` as critical, so the engine is unloaded.
- `LiteRTLmEngine.kt:160` sets `maxNumTokens` only on low-RAM devices and leaves it `null` everywhere else.
- `ChatViewModel.kt` is 4216 lines.

These searches found nothing: PowerManager/thermal, TextToSpeech, ACTION_SEND/PROCESS_TEXT, and FTS. The ABIs are only `arm64-v8a` and `x86_64`.

Two claims from the lenses turned out to be wrong:
- **Thinking toggle:** it already exists, persisted (`AdvancedPreferences.thinkingEnabled`) and shown in `ChatScreen.kt:1246`. The community item is cut down to what is still missing.
- **Download pause:** it already exists (`CatalogViewModel.pauseDownload`).

The competitor lens said a per-chat system prompt exists. It does not: the column is there, but it is always null and there is no UI for it.

**How priority is calculated:** Impact (1-5) × Confidence (number of lenses: 1 = 0.8, 2 = 1.0, 3+ = 1.2) ÷ Effort (S = 1, M = 2, L = 3, XL = 5) × Risk (Low 1.0, Med 0.85, High 0.7). Impact gives extra weight to 2 GB phones and to the "LM Studio for mobile" positioning.

## North star: chats that never die

The single most important improvement is a reliable generation lifecycle: **#1 context management + #2 background survival + #5 crash and fit protection**, delivered as one theme.

Why this one:
- Today a long chat on a 2 GB phone overflows the context and stays broken. Retrying does not help, because the same oversized history is sent again.
- Switching apps mid-answer unloads the engine. This is Warped's own trim policy at `EngineManager.kt:380`, not the OS.
- The partial answer is only saved at `Done`, so a kill mid-answer loses it entirely.
- All 4 lenses raise this. Crashes and context-full errors are the biggest complaint group in every competitor's issue tracker.
- No feature (TTS, RAG, server) matters if the base conversation fails. The 2 GB-phone goal fails here first.
- It is also the base the server (#16) and RAG (#17) need: a token budgeter, a foreground service, and incremental persistence.

The north star is how users will judge the app. **Remote providers (#3)** is the cheapest bug to fix with the largest impact for remote users. Both belong in the first sprint.

## Ranked table

| # | Item | Lenses | Impact | Effort | Risk | Priority | Group |
|---|------|--------|--------|--------|------|----------|-------|
| 1 | Context management: real budgeter, `contextSize` passed to the engine, overflow recovery | Inv, Qual, Comm, Comp | 5 | M | Med | 3.0 | Core (north star) |
| 2 | Background survival: no unload mid-generation, short foreground service, incremental draft saving | Qual, Inv, Comm | 5 | M | Med | 3.0 | Core (north star) |
| 3 | Wire up the OpenAI, Anthropic, Ollama and Custom providers (today they throw on send) | Inv | 5 | M | Low | 2.0 | Core, nearly a quick win |
| 4 | Make Prompt Lab, Benchmark, Models (with import) and Endpoints reachable | Inv, Comp | 4 | S | Low | 4.0 | Quick win |
| 5 | Protection on load: fit gate before download or load, safe mode after a native crash | Comm, Qual | 5 | M | Med | 2.6 | Core (north star) |
| 6 | System prompt per chat and global, plus a quick parameter sheet in chat | Inv, Comm, Comp | 4 | S | Low | 4.8 | Quick win |
| 7 | Regenerate, edit and resend, variants | Comp, Inv, Comm | 5 | M | Low | 3.0 | Core |
| 8 | Live HUD for local inference: tok/s, TTFT, context meter, real `token_count` | Qual, Inv, Comp, Comm | 4 | S/M | Low | 3.2 | Quick win |
| 9 | Read aloud with system TTS, then hands-free mode | Comp, Comm | 4 | S | Low | 4.0 | Quick win |
| 10 | Chat search (FTS4), rename, pin, empty state | Comp, Inv, Qual | 4 | S/M | Low | 3.2 | Quick win |
| 11 | Export (MD/JSON) and encrypted backup and restore, without API keys | Comp, Inv, Comm, Qual | 4 | M | Med | 2.0 | Core |
| 12 | Share target, PROCESS_TEXT, Quick Settings tile | Comp, Inv, Comm | 4 | S (send and process) / M (tile) | Low | 3.6 | Quick win (send and process) |
| 13 | Typed, localized errors with a recovery action (about 40 hardcoded English strings) | Qual | 3 | S | Low | 2.4 | Quick win |
| 14 | Thermal and battery awareness (ThermalMonitor, throttle) | Qual, Comp, Comm | 3 | M | Low | 1.8 | Core |
| 15 | Performance on low-end phones: incremental Markdown off the main thread, real baseline profile, raw SQLCipher key with Keystore off the startup path | Qual | 4 | M (×3) | Med | 1.7 | Core |
| 16 | On-phone OpenAI-compatible server (LAN, token, foreground service) | Comp, Comm | 4 | L | Med | 1.6 | Core differentiator |
| 17 | On-device RAG (EmbeddingGemma, vectors in SQLCipher) plus context overflow | Comp, Comm, Inv | 4 | L | Med | 1.6 | Core differentiator |
| 18 | Reliable GPU/NPU: auto-fallback to CPU, saved per device, accelerator shown | Comm | 4 | M/L | Med | 1.4 | Core |
| 19 | Opt-in local diagnostics (ring buffer, ApplicationExitInfo, report via ACTION_SEND) | Qual | 3 | M | Low | 1.2 | Core (enabler) |
| 20 | Personas or assistants (Card v2 import and export) | Comp | 3 | M | Low | 1.2 | Core |
| 21 | Fine reasoning control: thinking budget, per-model mapping, copy thinking text | Comm | 3 | S | Low | 2.4 | Quick win |
| 22 | Storage manager: disk use per model, load in place without copying | Comp, Comm, Inv | 3 | M | Med | 1.3 | Core |
| 23 | Accessibility: 48 dp touch targets, `heightIn`, announcements, TalkBack | Qual, Comm | 3 | M | Low | 1.8 | Core |
| 24 | Catalog search and filters (capability, fits my RAM) plus HF token | Inv, Comm | 3 | S | Low | 3.0 | Quick win (depends on line (a)) |
| 25 | Offline STT (Whisper or Gemma audio) instead of SpeechRecognizer | Comp, Comm, Inv | 3 | M/L | Med | 1.2 | Core |
| 26 | MCP client (Streamable HTTP) plus offline tools | Comp, Comm | 3 | L | Med | 0.9 | Moonshot-lite |
| 27 | Remote-only mode for 32-bit / Android Go devices | Qual | 3 | L | High | 0.6 | Moonshot |
| 28 | Adaptive layouts for tablets and foldables | Qual | 2 | M | Low | 0.8 | Core (low) |
| 29 | CI with androidTest on a managed device, provider contract tests | Qual | 3 (indirect) | L | Low | 0.8 | Enabler |
| 30 | Split ChatViewModel into collaborators (TurnOrchestrator and others) | Qual | 3 (indirect) | L | Med | 0.7 | Enabler, alongside #1 and #2 |
| 31 | Signed APKs on GitHub Releases (Obtainium), F-Droid later, written privacy statement | Comm | 2 | S/M | Low | 1.3 | Quick win (APKs) |
| 32 | Multi-model compare, cheap version first ("retry with another model") | Comp | 2 | S on top of #7 | Low | 1.6 | Quick win after #7 |

### Quick wins (1 week or less)
- **#6 System prompt.** The column already exists and only the null write needs fixing. It is the top LM Studio expectation. Add the field to presets too.
- **#4 Reachable screens.** These are drawer entries only. Model import is already built but unreachable, and the README markets Prompt Lab and Benchmark.
- **#9 System TTS.** It works offline and costs no RAM on 2 GB phones. It closes the voice loop, since dictation already exists. Neural voices can come later.
- **#12 ACTION_SEND and PROCESS_TEXT.** A manifest change plus input pre-fill. It is the most natural way to reach the assistant on Android.
- **#8 HUD.** The LM Studio stats format already exists. Add a timer in `LiteRTLmProvider` and emit `Done(stats)`. Speed is the metric that defines the "LM Studio" positioning.
- **#10 Search.** FTS4 works with SQLCipher. Rename only needs UI, because `updateTitle` exists.
- **#13 Errors.** The ES localization is undermined today. This is a prerequisite for the recovery CTAs in #1.
- **#21 Reasoning control.** The toggle exists. What is missing is a token budget and per-model mapping. On slow phones, turning thinking off is what makes them usable.
- **#24 Catalog filters.** Cheap to add, but the value grows with line (a).
- **#31 APKs.** Mostly CI work, and it matches the privacy-minded audience.

### Core differentiators (M-L)
- **#1, #2, #5 (north star).** Reasons are above. The fix for #1 includes passing `params.contextSize` to `EngineConfig.maxNumTokens`.
- **#3 Remote providers.** The UI offers 5 provider types and only 1 works, which reads as a broken promise. The `chat()` code already exists, so this is an adapter to the helper surface.
- **#7 Regenerate and edit.** Backed by 3 lenses. Small models need a second try more than large ones do.
- **#11 Export and backup.** SQLCipher plus `allowBackup=false` means users lose everything when they change phones.
- **#15 Performance.** Re-parsing the whole reply every 50 ms is O(n²) and does the most damage on 2 GB phones, which are already below 10 tok/s. Medium risk because it touches startup and cryptography; needs a migration with `PRAGMA rekey`.
- **#16 Local server.** This is the defining feature of the "LM Studio for mobile" identity. It is the top-voted request in both PocketPal and Gallery, and OlliteRT shows it works on LiteRT-LM. It needs the foreground service from #2 first.
- **#17 RAG.** It makes 1-4B models useful on long documents. EmbeddingGemma is already in the catalog as "coming soon". Partly depends on (a) for the embedder.
- **#18 GPU fallback.** Gallery's issue tracker, which uses the same engine, lists the failures Warped will hit. Evidence is from peer apps, so the risk is medium.
- **#14 Thermal, #19 diagnostics, #20 personas, #22 storage, #23 accessibility, #25 STT.** Solid but second tier. #19 gives real data on low-memory kills to tune the RAM policies. #22 depends on (a) and (b).
- **Enablers #29 and #30.** These have no direct user value. Plan them as part of #1 and #2, because each fix lands in the 4216-line ChatViewModel.

### Moonshots (XL or high risk)
- **#26 MCP client.** It is now the bar set by Gallery, but most mobile users do not run MCP servers. Do it after #16.
- **#27 32-bit / Android Go.** Strategically important for the 2 GB goal, but local inference in 32-bit depends on line (b) (llama.cpp armeabi-v7a). A remote-only mode is lower value but buildable now.
- **Catalog coming-soon items (Whisper, Kokoro, OCR, image generation).** Each depends on (a) and (b) and on the engine. Image generation is not prioritized.

## Rejected or merged items

| Item | Reason |
|------|--------|
| Basic thinking toggle (community #5) | Already exists, persisted, with a button in the chat. Only the budget and mapping survive (#21). |
| Download pause (community #12) | Already exists (`pauseDownload`). Only storage and clear errors survive (#22). |
| SAF model import as a gap | Already built (`ModelImportManager`). The real problem is that it is unreachable, which is covered by #4. |
| Image-search grid (DuckDuckGo `includeImages`) | Low impact and depends on unofficial scraping. Remove it from the README instead of building it. |
| Structured output, Tasker plugin (comp #15) | Weak evidence (no community demand). Revisit as part of #16. |
| Multi-model compare side by side (full version) | Single-lens evidence, and two models cannot run in parallel on 2 GB RAM. Only "retry with another model" survives (#32). |
| Widget / ACTION_ASSIST | Weak evidence on Android (mostly from iOS). Only send, process-text and the tile survive. |
| Neural TTS (Kokoro, Piper) as part of #9 | Conflicts with 2 GB phones (a second model in RAM). Deferred as an option for high-end devices. |
| ACRA with an external endpoint | Conflicts with privacy and offline. Replaced by a local report shared manually (#19). |
| Mesh sync / cloud sync (Off Grid Pro) | Conflicts with the no-cloud-sync constraint. |
| Community translation via Weblate/Crowdin | Low impact. Do it after #13 is fixed, otherwise the strings are not even in `strings.xml`. |
| Text size settings, true-black theme | Low evidence. Merged into #23. |
| Doc drift (MILESTONES Agent Skills, README 2.4.0 vs v3.1) | Maintenance, not product work. Fix it in passing. |
| Lorebooks, group chat | A niche on top of #20 with high effort. Not prioritized. |
| Quant/RAM picker, KV-cache quantization, OpenCL/Hexagon, GGUF import | Covered by the other research line, (a) and (b). Not duplicated here. They are listed only as dependencies of #17, #22, #25 and #27. |