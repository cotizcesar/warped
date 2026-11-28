# Generación de imágenes local en Warped: informe de decisión

Fecha: 2026-11-27. Fuentes: cuatro informes de investigación (mediapipe-litert, native-engines, models, codebase) y una revisión crítica. Cuando el crítico refutó algo, sigo al crítico y lo marco como **[Corregido por el crítico]**.

---

## 1. Resumen ejecutivo

- **Google no tiene hoy un SDK de generación de imágenes para Android.**
  - MediaPipe Image Generator está congelado en `0.10.26.1` (2025-07-15). Su código Java se borró en el commit `d0a3a459ce` (2026-11-02), y Google dijo que no corregirá los fallos de GPU en dispositivos nuevos.
  - LiteRT-LM `0.20.0` no tiene API de imagen en Kotlin (issue #1783). "Omni" solo existe como binario C++ experimental.
- **Sí hay modelos de texto a imagen que funcionan sobre el LiteRT que Warped ya incluye** (`com.google.ai.edge.litert:litert` 2.4.0, que entra como dependencia `compile` de `litertlm-android` 0.20.0).
  - Ese camino no añade código nativo, ni MB al APK, ni trabajo de alineación a 16 KB, ni cambios en `audit-dependencies.sh`.
  - **[Corregido por el crítico]** El informe codebase decía que no existían assets LiteRT utilizables. Es falso: SD-Turbo-Mobile-INT8-LiteRT y Bonsai-Image-ternary-4B tienen ejecuciones medidas en dispositivo.
- **Los teléfonos de 2–4 GB quedan igual.** La función se oculta, no se carga ninguna `.so` nueva y no se descarga nada.
- **Hay dos bloqueos de cumplimiento anteriores a esta función:**
  1. Google Play exige que las apps de contenido generado por IA tengan un botón para reportar dentro de la app. Warped no tiene ninguno, así que el chat actual ya incumple la norma.
  2. El `shortService` permite unos 3 minutos. Bonsai en un teléfono de 8 GB tarda de 7 a 8 minutos y no cabe.
- **El rendimiento en el Pixel 8 está sin verificar.** Hay que hacer un spike de 3–4 días en dispositivo antes de comprometer el MVP, y ese spike decide go o no-go.

### Recomendación final

| Rol | Elección |
|---|---|
| **Motor** | LiteRT `CompiledModel` (`litert` 2.4.0, ya presente) con un bucle de inferencia en Kotlin: tokenizer, scheduler y carga y liberación de grafos. Se declara `litert` como dependencia directa a la misma versión que trae litertlm. |
| **Modelo principal (calidad, clase 12 GB)** | **Bonsai-Image-ternary-4B** a 512 px, 4 pasos, Apache-2.0. En la clase 8 GB solo se ofrece como "experimental, lento, 256 px, en primer plano". |
| **Modelo ligero (por defecto en clase 6–8 GB, incluido el Pixel 8)** | **SD-Turbo-Mobile-INT8-LiteRT**: 512 px, 1 paso, 1,33 GB, unos 1,75 GiB de pico. Licencia Stability Community. |
| **Alternativa 1 (si la licencia de Stability no es aceptable)** | Conversión propia de SD 1.5 con LCM-LoRA fusionada (OpenRAIL-M, 4 pasos) a LiteRT, usando el ejemplo `stable_diffusion` de litert-torch. |
| **Alternativa 2 (si los grafos LiteRT fallan en Snapdragon o Mali)** | stable-diffusion.cpp solo en CPU (MIT), con SD-Turbo o SDXS en GGUF, dentro de un módulo de funcionalidad dinámica bajo demanda. |
| **img2img** | Se aplaza. La única opción es FLUX.2-klein a 256 px, con 5–6 minutos por imagen, y eso no se puede publicar. |

---

## 2. Comparativa de motores

| Motor | Licencia | Mantenimiento (2026-11) | Aceleración | Velocidad medida a 512×512 (fuente) | RAM pico | Tamaño binario | Esfuerzo | Riesgos |
|---|---|---|---|---|---|---|---|---|
| **LiteRT `CompiledModel` (elegido)** | Apache-2.0 | Activo. 2.4.0 en la app; 2.4.1 salió el 2026-11-26 | CPU (XNNPACK). La GPU necesita FP32 (fp16 da NaN en adaLN). La NPU está bloqueada (`ai-delivery` 0.1.1-alpha01 está excluido) | SD-Turbo INT8: **26,92 s**, CPU del Pixel 10 Pro Fold, 1 paso ([frankdu](https://huggingface.co/frankdu/SD-Turbo-Mobile-INT8-LiteRT)). Bonsai: **66,2 s**, CPU del S26, 4 pasos ([card](https://huggingface.co/litert-community/Bonsai-Image-ternary-4B)) | SD-Turbo 1,75 GiB RSS. Bonsai 4,1 GB (S26) | **0 MB** (ya incluido) | Medio. Hay que escribir el bucle en Kotlin | La compilación de SD-Turbo en GPU falla (LiteRT 2.3). Solo se ha probado en Tensor G5. Acoplamiento de versión con litertlm |
| **stable-diffusion.cpp** | MIT | Muy activo (`master-1147-3b0426f`, 2026-11-27, ~8,1k estrellas) | CPU. Vulkan y OpenCL no sirven en móvil (SIGSEGV en Adreno 750 y Mali-G68) | SDXS a 1 paso: **6,1 s** en CPU del S24. OpenCL 8,2 s en caliente y 25 s en frío. SD-Turbo en OpenCL abortó ([leehack#2](https://github.com/leehack/stable-diffusion-native/issues/2); el crítico no lo verificó de nuevo) | Sin publicar. El crítico estima ~3,3 GB para SD-Turbo q8 | ~3–15 MB/ABI (estimado) | Medio-alto: primer `externalNativeBuild` del repo, JNI, NDK r28+ en CI | API inestable (fijar un submódulo). Penaliza el APK de 2 GB salvo que vaya en un módulo dinámico |
| **MNN Diffusion** | Apache-2.0 | Muy activo (3.6.2, 2026-10-29) | OpenCL, CPU | ~1 s/paso en la GPU del 8 Gen 3, unos 15–20 s para 20 pasos (fuente secundaria, sin verificar). Pixel 8 ~40 s (un blog, sin verificar) | La documentación pide ≥2 GB libres (OpenCL fp16). Pixel 8: 2,1 GB (sin verificar) | ~8 MB | Medio-alto: compilar desde el código fuente porque el prebuilt no trae diffusion | Posible choque de `libc++_shared.so`. No aporta nada frente a LiteRT. **Se rechaza** |
| **Qualcomm QNN / AI Hub** | Propietaria (Qualcomm AI Hub Model License) | Activo (`qnn-runtime` 2.52.0, 2026-11-18) | NPU Hexagon v68+ | Proyección de solo tiempo de modelo: ~3,2 s en 8 Gen 3 y ~2,5 s en 8 Elite. En app, unos 5–8 s ([perf.yaml](https://github.com/qualcomm/ai-hub-models/blob/main/src/qai_hub_models/models/stable_diffusion_v1_5/perf.yaml)) | No significativa (mmap). Paquete de ~1,0 GB | AAR de 82 MB, ~25–30 MB por versión de Hexagon | Medio | Solo Snapdragon. Las librerías Skel QDSP6 a 0x1000 no pasan `check_elf_alignment.sh`. Necesita revisión legal. **Fuera del MVP** |
| **MediaPipe Image Generator** | Apache-2.0 | **Muerto** (0.10.26.1, código borrado) | GPU OpenCL | "~15 s en gama alta" (blog de Google, 2023). El codelab exige 8 GB | Sin publicar | ~45 MB sin comprimir (arm64) | Bajo | Congelado. Imágenes negras en Exynos (#5589). Falla en Fold 7 (#6212, no se arreglará). Duplica TFLite. Trae `datatransport` (telemetría de Firebase). **Se rechaza** |
| **LiteRT-LM Omni** | Apache-2.0 | Experimental | — | Sin API Kotlin en 0.20.0 | — | — | — | Inutilizable desde Kotlin. **Se rechaza** |
| **ONNX Runtime Mobile** | MIT | Activo (1.32.0) | CPU (NNAPI está deprecado) | No hay benchmark creíble | — | 35 MB | Alto (pipeline completo propio) | **Se rechaza** |
| **ncnn SD** | BSD-3 | Abandonado (2023-07) | Vulkan | 1,6 s/paso a 256 px en SD865. No hay cifra a 512 | "needs 7G ram" | ~10,8 MB | Medio | **Se rechaza** |
| **Local Dream / SDAI** | CC BY-NC 4.0 / AGPL-3.0 | Alfa / activo | QNN + MNN | NPU SD1.5 512 ~8 s (usuario de Play) | — | Grande | — | **Las licencias impiden reutilizar el código** |

---

## 3. Modelos recomendados

| Modelo | Formato | Tamaño | Licencia | Pasos | RAM | Dónde está en HF | Decisión |
|---|---|---|---|---|---|---|---|
| **SD-Turbo-Mobile-INT8-LiteRT** | `.tflite` INT8 | **1.328.666.626 bytes** (1,33 GB) | Stability AI Community: registro obligatorio para uso comercial, aviso "Powered by Stability AI", AUP; los derechos terminan por encima de 1 M US$ de ingresos ([LICENSE](https://huggingface.co/stabilityai/sd-turbo/blob/main/LICENSE.md)) | 1 | 1,75 GiB RSS pico (CPU, Tensor G5) | https://huggingface.co/frankdu/SD-Turbo-Mobile-INT8-LiteRT | **Ligero / por defecto.** El editor apunta a la clase 12–16 GB, tiene 992 descargas y una sola prueba de humo. Hay que validarlo en 6 GB |
| **Bonsai-Image-ternary-4B** (arquitectura FLUX.2-klein) | `.tflite`: DiT int4 2,11 GiB + codificador de texto int4 1,68 GiB + VAE 0,19 GiB | 4,26 GB a 256 px; **+2,47 GB** para el par de 512 px | Apache-2.0, sin acceso restringido | 4 (2 también funciona) | Conjunto de trabajo mínimo 3,97 GiB. Pico 4,1 GB (S26) y ~2,9 GiB (iPhone 17 Pro). **[Corregido por el crítico]**: la card no dice "4,6–5,0 GiB" | https://huggingface.co/litert-community/Bonsai-Image-ternary-4B (upstream: https://huggingface.co/prism-ml/bonsai-image-ternary-4B-unpacked) | **Principal en la clase 12 GB.** La card dice: "8 GB floor, 12 GB+ practical". Pixel 8a: 7–8 min |
| FLUX.2-klein-4B-LiteRT | Fragmentos `.tflite` int8 (repo de 16 GB; el set t2i ocupa ~7,6 GB) | 16 GB repo | Apache-2.0 | 4 | Pico de un grafo ~912 MB + tabla de embeddings de 778 MB | https://huggingface.co/litert-community/FLUX.2-klein-4B-LiteRT | **Fase futura**, solo para img2img/edición (Pixel 8a 328–369 s a 256 px) |
| SD 1.5 + LCM-LoRA (conversión propia) | `.tflite` (lo generamos nosotros con litert-torch) | ~1–2 GB | CreativeML OpenRAIL-M (las restricciones deben pasar a los ToS) + LCM-LoRA openrail++ | 4 | Sin medir | Base: https://huggingface.co/stable-diffusion-v1-5/stable-diffusion-v1-5 · LoRA: https://huggingface.co/latent-consistency/lcm-lora-sdv1-5 | **Alternativa 1** |
| SD-Turbo GGUF (para sd.cpp) | GGUF | `sd_turbo-f16-q8_0.gguf` 2.023.745.376 bytes | Stability Community | 1–4 | ~3,3 GB (estimación) | https://huggingface.co/Green-Sky/SD-Turbo-GGUF | **Alternativa 2** |
| SD 1.5 GGUF (para sd.cpp) | GGUF | Q4_0 1.566.768.416 / Q8_0 1.763.578.176 bytes | OpenRAIL-M | 20+ (4–8 con LCM) | — | https://huggingface.co/second-state/stable-diffusion-v1-5-GGUF | Alternativa 2 (secundaria) |
| Falconsai NSFW (clasificador) | Hay que convertir a `.tflite` (ViT-base) | ~350 MB fp32 (estimado; menos si se cuantiza) | Apache-2.0 | — | — | https://huggingface.co/Falconsai/nsfw_image_detection | **Obligatorio** como filtro de salida |

**Se excluyen:**
- Z-Image-Turbo: 9,8 GB, y el VAE y `qwen_enc` fallan en GPU/NPU.
- iris-3b-Turbo: 11,3–13,7 GB.
- Hyper-SD: lleva texto de FLUX-dev no comercial.
- FLUX.2-klein-9B / FLUX.3: no comerciales.
- FLUX.1-schnell: demasiado grande.
- MediaPipe `.bin`.

### Qué subir a `warped-community`

1. **`warped-community/SD-Turbo-Mobile-INT8-LiteRT`**
   - Debe incluir copia de `LICENSE.md` de Stability, el aviso "Powered by Stability AI" en la card y el SHA-256 de cada archivo.
   - Antes de subirlo: registrarse con Stability y validar el modelo en nuestros dispositivos. Mirrorear cuenta como distribución.
2. **`warped-community/Bonsai-Image-ternary-4B-LiteRT`**
   - Los sets de 256 px y 512 px van separados, para que la clase 8 GB no descargue el de 512.
   - Antes de subirlo: revisar la licencia upstream de prism-ml y los términos del codificador Qwen3-4B.
3. **`warped-community/nsfw-image-detection-litert`**: nuestra conversión del clasificador de Falconsai.
4. **No resucitar** `FLUX-klein-4B-litert-lm` ni `Z-Image-Turbo-litert-lm`. Hoy devuelven 401 y su metadata estaba mal: `taskTypes: ["chat"]`, un solo `.tflite` y el `ramNote` "From ~2 GB RAM", que era falso.

Todas las entradas llevan `comingSoon: true` hasta que el spike en dispositivo dé go.

---

## 4. Requisitos de dispositivo y política para teléfonos de 2–4 GB

**[Corregido por el crítico]** `MemoryInfo.totalMem` informa ~5,3–5,6 GiB en teléfonos "6 GB", ~7,2–7,6 GiB en "8 GB" y ~11 GiB en "12 GB". Una comprobación literal `>= 6 GiB` deja fuera justo a los teléfonos que pretende admitir. Los umbrales de abajo usan los valores reportados.

| `totalMem` reportado | Clase | Política |
|---|---|---|
| < 5,2 GiB, o `isLowRamDevice`, o `LowRamDevice.isLowRam` | 2–4 GB | **Función oculta.** Sin entrada en el drawer. La tarjeta del catálogo muestra "Requiere 6 GB de RAM" y está deshabilitada. No se carga código nuevo ni se descarga nada. Coste para estos usuarios: **0 MB de APK y 0 MB de RAM** |
| 5,2 – 7,0 GiB | 6 GB | Solo SD-Turbo a 512 px. Puede seguir en segundo plano dentro del `shortService` (~3 min) |
| 7,0 – 11,0 GiB | 8 GB (**Pixel 8**) | SD-Turbo por defecto. Bonsai solo como "experimental, lento, 256 px", en primer plano con la pantalla encendida, y **solo si el spike lo aprueba** (con 7–8 min en el Pixel 8a, la previsión es que no) |
| ≥ 11,0 GiB | 12 GB+ | SD-Turbo y Bonsai a 512 px (~66 s en clase S26), solo en primer plano |

**Condiciones en tiempo de ejecución, además de la clase:**
- ABI `arm64-v8a`. x86_64 solo se usa para desarrollo en emulador.
- `availMem`, medido después de descargar el LLM, debe ser ≥ `peakRamBytes` del catálogo más un margen.
- Antes de descargar: espacio libre ≥ tamaño del bundle más un margen. Los bundles pesan entre 1,3 y 6,7 GB.
- Estado térmico. `PowerManager.getThermalHeadroom` (API 30) y `addThermalStatusListener` (API 29) van protegidos con `SDK_INT`, porque `minSdk` es 28. En `THERMAL_STATUS_SEVERE` se aborta o se pausa.

---

## 5. Diseño de integración en el código

Del informe codebase se mantiene la arquitectura: memory arbiter, pantalla dedicada, archivos en disco y nada de base64 en Room. **Se sustituye sd.cpp por LiteRT**, de modo que no hay `app/src/main/cpp`, ni CMake, ni NDK en CI.

### 5.1 Archivos

| Estado | Archivo / cambio |
|---|---|
| Nuevo | `data/local/imagegen/ImageGenerationEngine.kt`: interfaz con `load(bundleDir, opts)`, `generate(req): Flow<ImageGenEvent>`, `cancel()`, `unload()`, `isLoaded` |
| Nuevo | `data/local/imagegen/litert/LiteRtImageEngine.kt`: `Environment` compartido, grafos cargados y cerrados uno a uno, un hilo dedicado (nunca Main). `callbackFlow` emite `Step(i, n, ms)` |
| Nuevo | `data/local/imagegen/litert/{SdTurboPipeline, BonsaiPipeline, ClipTokenizer, Schedulers}.kt`: bucle en Kotlin (tokenizer, scheduler; para Bonsai también RoPE y máscaras pre-expandidas). Referencia de código: `john-rocky/hf-to-litertlm` (`bonsai_image_work/device`). **[Corregido por el crítico]**: es un repo de terceros con licencia sin verificar, no el repo del modelo ni Google samples. Hay que leerlo y reescribirlo, no copiarlo, hasta verificar la licencia |
| Nuevo | `data/local/imagegen/{ImageGenCapability, GeneratedImageStore, PromptSafety, NsfwClassifier, ContentProvenance}.kt` |
| Nuevo | `data/local/inference/NativeMemoryArbiter.kt`: @Singleton con `Mutex`, un solo motor pesado a la vez |
| Nuevo | `domain/model/ImageGeneration.kt`, `domain/repository/ImageGenerationRepository.kt`, `di/ImageGenModule.kt` |
| Nuevo | `data/local/db/entity/GeneratedImageEntity.kt`, `dao/GeneratedImageDao.kt` |
| Nuevo | `ui/imagine/{ImagineScreen, ImagineViewModel, components/GalleryGrid, ImageViewerSheet}.kt` |
| Nuevo | `ui/report/ReportContentSheet.kt` + `data/report/ContentReportQueue.kt`, compartidos por chat e imágenes |
| Editar | `EngineManager.kt`: `suspend fun unloadAndAwait()` (hoy `unloadCurrent()` vuelve antes del cierre nativo, `pendingAsyncClose`) y `isGenerating()` |
| Editar | `WarpedApplication.kt`: reenviar `onTrimMemory` al motor de imagen |
| Editar | `ModelAllowlistRepository.kt`, `model_allowlist.json`: esquema de la sección 5.2 |
| Editar | `ModelDownloadWorker.kt:77`: **bug**, `modelFormat = "LITERTLM"` está hardcodeado. Debe leerse del catálogo (`LITERT_IMAGE`). La columna `model_format` ya existe, así que no hace falta migración para esto |
| Editar | `ModelDownloadManager.kt`: progreso sumado por bundle. **Los bundles multiarchivo pasan a ser MVP**, porque los modelos LiteRT son varios grafos, al contrario que el GGUF de un solo archivo del plan sd.cpp |
| Editar | `CatalogViewModel.kt`, `HuggingFaceScreen.kt`: insignia "Imagen", control de RAM, licencia antes de descargar, enrutado a Imagine |
| Editar | Selector de modelos del chat, lista de modelos y `findLocalModelForEntry`: excluir `LITERT_IMAGE` |
| Editar | `Screen.kt` (`Screen.Imagine`), `NavGraph.kt` |
| Editar | `AppDatabase.kt`, `Migrations.kt`: versión 18 → 19 (`generated_images`) |
| Editar | `ChatViewModel.kt`: `arbiter.acquireLlm()` antes de `switchToLiteRT` |
| Editar | `MessageBubble.kt`: acción "Reportar" en los mensajes del asistente (blocker de Play, independiente de esta función) |
| Editar | `gradle/libs.versions.toml` + `app/build.gradle.kts`: `litert` directo = **2.4.0**, igual que litertlm 0.20.0. Un test o tarea de Gradle falla si la versión resuelta difiere. **No subir a 2.4.1** mientras litertlm siga en 2.4.0 |
| Editar | `AndroidManifest.xml`, `values{,-es}/strings.xml`, `proguard-rules.pro` (keep para las clases de LiteRT que se usen por reflexión, si hay alguna) |

### 5.2 Esquema del catálogo

```json
"taskTypes": ["image-generation"],
"capabilities": { "text": false },
"imageGen": { "backend": "litert", "family": "sd-turbo", "defaultSteps": 1, "maxSteps": 1,
  "width": 512, "height": 512, "supportsImg2Img": false, "foregroundOnly": false,
  "minTotalRamBytes": 5583457484, "peakRamBytes": 1879048192 },
"files": [ { "path": "<grafo>.tflite", "sizeInBytes": 0, "role": "text-encoder|unet|vae-decoder", "sha256": "…" } ],
"license": "stabilityai-community", "licenseUrl": "https://huggingface.co/stabilityai/sd-turbo/blob/main/LICENSE.md",
"attribution": "Powered by Stability AI", "comingSoon": true
```

- `minTotalRamBytes` de 5.583.457.484 equivale a 5,2 GiB, y `peakRamBytes` de 1.879.048.192 a 1,75 GiB.
- Kotlin: `@Serializable ImageGenSpec` y `ModelFile`, y `isImageGeneration`.
- Compatibilidad hacia atrás: si falta `files`, se usa `modelFile`. `ignoreUnknownKeys` ya protege a las builds antiguas. `effectiveCapabilities` no debe marcar estos modelos como aptos para chat.
- Bonsai: `family: "bonsai-4b"`, `foregroundOnly: true` y bundles separados para 256 px y 512 px.

### 5.3 UI

- Pantalla **Imagine**, con entrada en el drawer solo si `ImageGenCapability == Supported`. Contiene:
  - prompt y prompt negativo;
  - hoja "avanzado" con semilla, tamaño y pasos;
  - barra "Paso 1/1" con tiempo estimado y botón Cancelar;
  - visor y pestaña de galería (Coil 3, ya es dependencia);
  - etiqueta visible "Generada con IA" y botón **Reportar** en cada imagen.
- Fase 2: `/imagine` en el chat. Hay que extender `MessageImageStack` para aceptar `file://` y content URIs, y mostrar imágenes en mensajes del asistente (hoy `MessageBubble.kt:263` solo las muestra en los del usuario). Nunca se guarda base64 en Room: `ImageDownscaler` ya documenta el desbordamiento de la ventana de cursor de 2 MB.

### 5.4 Memoria y convivencia con el LLM

- `arbiter.acquireImage()` sigue este orden:
  1. `engineManager.scheduleUnload()`;
  2. espera a que termine el turno de chat en curso;
  3. `unloadAndAwait()`;
  4. vuelve a comprobar `MemoryChecker` / `availMem`;
  5. carga el pipeline.
- `acquireLlm()` libera primero el pipeline de imagen.
- Con ≥ 11 GiB pueden convivir ambos si `availMem` ≥ pico + margen.
- El pipeline se libera tras 60 s inactivo, o al salir de Imagine en dispositivos por debajo de 7 GiB.
- Un trim crítico cancela y descarga, salvo que el usuario esté viendo una generación.
- Los grafos se cargan, ejecutan y cierran secuencialmente, para que el pico sea el del grafo mayor y no la suma de todos.

### 5.5 Servicio en primer plano

- **SD-Turbo:** reutiliza `GenerationKeepAlive` + `GenerationService` (`shortService`, ~3 min, sin declaración en Play). En `onTimeout` se cancela y se informa "detenida en segundo plano".
- **Bonsai:** solo en primer plano, con `FLAG_KEEP_SCREEN_ON`. Si la app pasa a segundo plano, se cancela.
- No se usa WorkManager ni `dataSync` para cómputo.
- `specialUse` exige declaración en Play Console y puede ser rechazado; `mediaProcessing` solo existe en API 35+. Ninguno de los dos entra en el MVP.

### 5.6 Guardado en galería

- El PNG se escribe primero en `filesDir/generated/` y la fila se añade a `generated_images` (id, prompt, negative, seed, steps, width, height, modelId, filePath, mediaStoreUri, createdAt).
- "Guardar":
  - API 29+: MediaStore `Pictures/Warped` con `IS_PENDING`.
  - API 28: `WRITE_EXTERNAL_STORAGE` con `maxSdkVersion=28`.
- Metadatos de procedencia: XMP/IPTC `DigitalSourceType=trainedAlgorithmicMedia`, más el texto del modelo y la licencia.
- Compartir con el FileProvider existente.

### 5.7 Fases y estimación (un desarrollador)

| Fase | Contenido | Días |
|---|---|---|
| **F0, bloqueante e independiente** | Botón "Reportar" en el chat actual + `ContentReportQueue` (correo prellenado o POST al recuperar red) | 2–3 |
| **F1, spike go/no-go** | SD-Turbo LiteRT en el Pixel 8, un Snapdragon 7-class de 6 GB y un Mali. Bonsai a 256 px en el Pixel 8 (sección 7) | 3–4 |
| F2 | Esquema del catálogo, descargas multiarchivo, fix de `ModelDownloadWorker:77`, `ImageGenCapability`, `NativeMemoryArbiter`, cambios en `EngineManager`, dependencia directa `litert` | 5–7 |
| F3 | Pipeline SD-Turbo en Kotlin, `LiteRtImageEngine`, Imagine, galería, Room 18 → 19, MediaStore, compartir | 7–9 |
| F4 | `PromptSafety` (EN+ES), clasificador NSFW en LiteRT (siempre activo, imagen difuminada), licencias antes de descargar, ToS con las restricciones, procedencia y etiqueta, botón Reportar en imágenes | 4–5 |
| F5 | Tests JVM y androidTest, QA en dispositivo, regresión en 2 GB | 3–4 |
| **MVP (F0–F5)** | | **24–32** |
| F6 | Nivel Bonsai (12 GB a 512 px; 8 GB experimental si el spike lo aprueba) | 3–5 |
| F7 | `/imagine` en el chat con imágenes desde archivo | +3 |
| F8 (condicional) | img2img con FLUX.2-klein (`kce_*` + `kv_vae_enc`), solo si mejoran los tiempos | +4–6 |
| Alternativa 2 (si hay no-go en F1) | sd.cpp CPU en un módulo dinámico (NDK r28+, `-Wl,-z,max-page-size=16384`, JNI, CI) | +6–9 |

La estimación del informe codebase era de 21–28 días con sd.cpp. Este plan quita los 4–6 días de build nativo y añade el bucle en Kotlin, los bundles multiarchivo y el botón de reporte del chat.

---

## 6. Riesgos y mitigaciones

| Riesgo | Mitigación |
|---|---|
| **Política de Play sobre contenido generado por IA** ([13985936](https://support.google.com/googleplay/android-developer/answer/13985936)). Texto exacto: "must contain in-app user reporting or flagging features that allow users to report or flag offensive content to developers without needing to exit the app". **El chat ya incumple.** **[Corregido por el crítico]**: guardar logs en el dispositivo no cumple | F0 antes que todo lo demás. Botón Reportar en mensajes e imágenes. Cola local que se envía al developer por POST cuando hay red, o correo prellenado con el contenido y el modelo |
| Contenido sexual o violento. Están prohibidas las apps "primarily intended to be sexually gratifying". SD genera NSFW con facilidad y offline no hay moderación en servidor | Blocklist de prompts EN+ES y clasificador NSFW de salida, **activos por defecto y sin forma de desactivarlos**. Las imágenes marcadas se difuminan. Actualizar el cuestionario IARC |
| Deepfakes, imágenes sexuales no consentidas y menores (img2img sobre fotos reales) | img2img fuera del MVP. Si se añade, prohibición explícita en los ToS y el filtro de salida aplicado también al resultado |
| Licencia de Stability (SD-Turbo) | Registro, "Powered by Stability AI", AUP en la app, LICENSE en el mirror. Revisar el umbral de 1 M US$; si no es aceptable, Alternativa 1 (SD1.5 + LCM, OpenRAIL-M) |
| OpenRAIL-M (Alternativa 1) | **[Corregido por el crítico]**: mostrarla en una tarjeta no basta. Las restricciones de uso deben entrar en los ToS como términos exigibles |
| Licencias de Bonsai, Qwen3-4B y `hf-to-litertlm` sin verificar | Revisarlas antes de F6. No copiar código de `hf-to-litertlm` hasta tener claridad |
| EU AI Act art. 50(2), **sin verificar** (marcado legible por máquina desde el 2026-08-02; no está claro si Warped cuenta como "proveedor") | Mitigación barata: metadatos IPTC/XMP `trainedAlgorithmicMedia` y etiqueta visible. Consultar a un asesor legal |
| Límite del `shortService` (~3 min) | SD-Turbo cabe. Bonsai solo en primer plano. Nada de `specialUse` en el MVP |
| SD-Turbo LiteRT solo probado en Tensor G5 CPU. La GPU no compila. El editor apunta a 12–16 GB | Spike F1 en tres SoC. Si falla, Alternativa 2 |
| Thermal throttling en ejecuciones largas | Listener térmico (API 29+), abortar en `SEVERE`, medir 5 ejecuciones seguidas |
| El sistema mata otras apps (la card de iris registra 116–169 procesos matados) y empeoran las Android vitals | Comprobar `availMem` tras descargar el LLM y carga secuencial de grafos. Medirlo en F1 con `logcat` de lmkd |
| Umbrales de RAM mal calibrados | Usar 5,2 / 7,0 / 11,0 GiB más `availMem`, no 6 / 8 / 12 |
| Acoplamiento de versión LiteRT / litertlm (litert 2.4.1 ya existe) | Dependencia directa fijada a la misma versión, test de igualdad y revisión del pipeline en cada subida de litertlm |
| Almacenamiento (1,3–6,7 GB) | Comprobar espacio libre antes de descargar y mostrar el tamaño en la tarjeta |
| Calidad a 256 px (Bonsai en 8 GB) | Etiquetarla como experimental, o no ofrecerla en 8 GB si el spike no lo justifica |
| Regresión en teléfonos de 2 GB | Sin `.so` nuevas, con código que se carga en diferido. Benchmark de arranque en frío y memoria en 2 GB dentro de F5 |

---

## 7. Plan de verificación en dispositivo (Pixel 8, Tensor G3, 8 GB)

El Pixel 8 no tiene ningún camino de NPU para terceros, así que solo cuenta la CPU (y la GPU Mali-G715 si LiteRT logra compilar). No hay ninguna medición publicada de ningún motor en este teléfono.

### Mediciones

1. `MemoryInfo.totalMem` real, para confirmar que cae en el rango de 7,0–11,0 GiB.
2. SD-Turbo INT8, 512 px, 1 paso, en CPU:
   - tiempo en frío (carga + inferencia) y en caliente;
   - pico de RSS/PSS (`dumpsys meminfo`, `Debug.getPss`);
   - `availMem` antes y después.
3. Intento de GPU (FP32) con LiteRT 2.4.0: anotar si compila o falla.
4. Recarga del modelo de chat tras generar: tiempo y éxito, y un turno de chat correcto.
5. 5 generaciones seguidas: estado térmico, degradación del tiempo, kills de lmkd (`logcat`) y procesos en segundo plano matados.
6. Corrección de la salida en 20 semillas: sin imágenes negras ni NaN.
7. Latencia de cancelación y liberación de memoria después de cancelar.
8. Latencia del clasificador NSFW y de `PromptSafety`.
9. Bonsai a 256 px, 4 pasos, en CPU: tiempo y pico. La referencia del Pixel 8a es de 7–8 min.
10. Prueba en segundo plano con SD-Turbo bajo `shortService`.
11. Regresión: tamaño del APK sin cambios (+0 MB nativo). En un dispositivo o emulador de 2 GB, ninguna `.so` nueva cargada y memoria de arranque sin cambios.

El mismo protocolo, en versión reducida (puntos 2, 4 y 6), se repite en un Snapdragon 7-class de 6 GB y en un teléfono Mali.

### Criterios go/no-go

| Decisión | Criterio |
|---|---|
| **GO para SD-Turbo (nivel por defecto)** | En el Pixel 8: **< 60 s** por imagen a 512 px en caliente, pico ≤ 2,5 GiB, el chat recarga bien en los 5 ciclos, 0 crashes en 20 ejecuciones, cancelación < 2 s y sin `THERMAL_STATUS_SEVERE` en 5 seguidas. Lo mismo en el Snapdragon 7-class de 6 GB y en el Mali |
| **NO-GO para SD-Turbo LiteRT** | > 60 s, crashes, salidas corruptas o un fallo en cualquiera de los tres SoC. Se pasa a la **Alternativa 2** (sd.cpp CPU en módulo dinámico) y se repite el spike |
| **GO para Bonsai experimental en la clase 8 GB** | ≤ 180 s a 256 px en el Pixel 8 y sin kills de la app en primer plano. **La previsión es no-go** (el Pixel 8a tarda 7–8 min). En ese caso Bonsai queda solo para ≥ 11 GiB |
| **GO de publicación (cualquier nivel)** | Botón de reporte operativo en chat e imágenes, filtros activos por defecto, licencias y ToS actualizados, metadatos de procedencia y etiqueta, IARC actualizado y regresión de 2 GB limpia |