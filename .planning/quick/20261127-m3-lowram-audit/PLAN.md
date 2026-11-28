# Quick: Material 3 completo + optimización 2 GB + auditoría lógica

**Created:** 2026-11-27
**Status:** implemented — pending device verification
**Mode:** quick (user goal: "actualiza a Material Design 3 toda la app, mejora performance para teléfonos de 2GB, busca problemas de lógica y performance")

## M3
- Full M3 ColorScheme (all roles, surface-container ladder) light + dark; extended success/warning.
- Full 15-role type scale; M3 shape scale.
- ThemeMode (System/Light/Dark, default Dark) + Material You dynamic color (light & dark), Settings > Display.
- Replace ~160 hardcoded colors in ui/ with tokens.

## Logic (from audit)
1. Download resume crashes (observeForever off main thread).
2. Turn coroutine never completes (shareIn on cold flow) → doc re-fused, stuck state.
3. LM Studio IOException swallowed → stuck spinner / truncated answer saved as complete.
4. Local chat context leaks across conversations.
5. Retitle via REPLACE cascades and deletes all messages.
6. runBlocking network on main (LmStudioHelper.cleanUp).
7. Download resume ignores 200/416 → corrupt file.
8. Unload/switch race in EngineManager.
9. Attached documents dropped when grounding off.
10. SSE `data:` without space; error then Done.

## 2 GB performance
- onTrimMemory unloads + wipes cache on UI_HIDDEN → only on critical/background.
- Memory guard: low-RAM aware, measured after old engine closes.
- SmartPreset tier from totalMem + isLowRamDevice.
- Images downscaled before base64/Room.
- Remove largeHeap; Coil memory cache cap; download buffer 128 KB, fewer checkpoints.
- Markdown parse memoization / contentType in chat list.
