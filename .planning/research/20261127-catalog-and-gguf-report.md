# Informe de decisión: catálogo de modelos y soporte GGUF en Warped

*Fecha: 2026-11-27. Ningún archivo del repo fue modificado durante el análisis.*

---

## 1. Ampliación del catálogo de modelos (Hugging Face)

**Resumen ejecutivo**
- **Ninguna entrada está rota.** Las 64 entradas de la allowlist apuntan a repos y archivos que existen, y todos los `sizeInBytes` coinciden con el árbol de HF.
- **Hay una corrección urgente: volver a copiar `qwen3.5-2b-vl` desde upstream.** El 2026-10-11 se re-cuantizó el modelo para quitar un bucle de repetición en CPU. Otros 21 mirrors de warped-community también se han quedado atrás respecto a upstream.
- **Se pueden añadir 10 modelos sin gating, listos para pegar.** Seis de ellos sirven para teléfonos de 2 GB. Más abajo está el JSON exacto.
- **Límite de fondo:** LiteRT-LM solo trae `.so` para `arm64-v8a` y `x86_64`. Por eso los teléfonos Android Go con sistema solo de 32 bits **no pueden ejecutar ningún modelo `.litertlm`**, sea cual sea su tamaño. El catálogo de ≤2 GB solo ayuda a los teléfonos de 2 GB con userspace de 64 bits.
- **Riesgo de concentración en licencias:** 6 de los 10 elegidos son de Liquid AI, con licencias no estándar (`lfm1.0` y `lfm-open-license-v1.0`). Hay que revisarlas antes de publicar.

### 1.1 Top 10 para añadir

El criterio fue: primero teléfonos de 2 GB, después calidad por MB. Todos son de litert-community y ninguno tiene gating. Si los copias a warped-community, cambia `repo` y comprueba que el tamaño copiado coincide. Las capacidades están puestas de forma conservadora: solo lo que dice la tarjeta del modelo.

<details>
<summary>JSON listo para pegar en <code>model_allowlist.json</code></summary>

```json
[
{"name":"qwen3.5-0.8b-mixed48","displayName":"Qwen3.5 0.8B (compact)","repo":"litert-community/Qwen3.5-0.8B","modelFile":"Qwen3.5-0.8B_mixed48_h1024.litertlm","sizeInBytes":486539264,"capabilities":{"text":true,"vision":false,"audio":false,"supportsThinking":false,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~2 GB RAM","blurb":"Half-size Qwen3.5 for low-RAM phones. Needs LiteRT-LM 0.20+.","recommended":false},
{"name":"lfm2.5-vl-450m-int4","displayName":"LFM2.5 VL 450M (int4)","repo":"litert-community/LFM2.5-VL-450M","modelFile":"LFM2.5-VL-450M_int4_fixB.litertlm","sizeInBytes":406896640,"capabilities":{"text":true,"vision":true,"audio":false,"supportsThinking":false,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~2 GB RAM","blurb":"Smallest image chat.","recommended":false},
{"name":"lfm2.5-350m","displayName":"LFM2.5 350M","repo":"litert-community/LFM2.5-350M","modelFile":"LFM2.5-350M_int4_v0200.litertlm","sizeInBytes":248922112,"capabilities":{"text":true,"vision":false,"audio":false,"supportsThinking":false,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~1 GB RAM","blurb":"Tiny fast chat.","recommended":false},
{"name":"lfm2-700m","displayName":"LFM2 700M","repo":"litert-community/LFM2-700M","modelFile":"LFM2-700M_int4_v0200.litertlm","sizeInBytes":481968128,"capabilities":{"text":true,"vision":false,"audio":false,"supportsThinking":false,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~2 GB RAM","blurb":"Light general chat.","recommended":false},
{"name":"lfm2.5-1.2b-thinking-int4","displayName":"LFM2.5 1.2B Thinking (int4)","repo":"litert-community/LFM2.5-1.2B-Thinking","modelFile":"LFM2.5-1.2B-Thinking_int4.litertlm","sizeInBytes":736083968,"capabilities":{"text":true,"vision":false,"audio":false,"supportsThinking":true,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~2 GB RAM","blurb":"Reasoning on low-RAM phones.","recommended":false},
{"name":"lfm2.5-1.2b-instruct-int4","displayName":"LFM2.5 1.2B Instruct (int4)","repo":"litert-community/LFM2.5-1.2B-Instruct","modelFile":"LFM2.5-1.2B-Instruct_int4.litertlm","sizeInBytes":736015744,"capabilities":{"text":true,"vision":false,"audio":false,"supportsThinking":false,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~2 GB RAM","blurb":"Best ~1B chat for 2 GB phones.","recommended":false},
{"name":"qwen3-0.6b-int4-nothink","displayName":"Qwen3 0.6B Fast (int4)","repo":"litert-community/Qwen3-0.6B-int4","modelFile":"qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm","sizeInBytes":347251840,"capabilities":{"text":true,"vision":false,"audio":false,"supportsThinking":false,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~1 GB RAM","blurb":"Direct answers, no reasoning.","recommended":false},
{"name":"lfm3-1.7b","displayName":"LFM3 1.7B","repo":"litert-community/LFM3-1.7B-LiteRT","modelFile":"LFM3-1.7B_mixed_int4_ekv2048.litertlm","sizeInBytes":1441620928,"capabilities":{"text":true,"vision":false,"audio":false,"supportsThinking":true,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~3 GB RAM","blurb":"Newest Liquid model, multilingual.","recommended":false},
{"name":"lfm2.5-vl-1.6b","displayName":"LFM2.5 VL 1.6B","repo":"litert-community/LFM2.5-VL-1.6B","modelFile":"LFM2.5-VL-1.6B_int4_fixB.litertlm","sizeInBytes":1298235392,"capabilities":{"text":true,"vision":true,"audio":false,"supportsThinking":false,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"From ~3 GB RAM","blurb":"Mid-size image chat.","recommended":false},
{"name":"ternary-bonsai-8b","displayName":"Ternary Bonsai 8B","repo":"litert-community/Ternary-Bonsai-8B","modelFile":"bonsai-8b-int2pc-4k-fp16.litertlm","sizeInBytes":2559504325,"capabilities":{"text":true,"vision":false,"audio":false,"supportsThinking":false,"supportsFunctionCalling":false,"speculativeDecoding":false,"extendedContext":false,"mtpSupport":false},"llmPromptTemplates":{},"taskTypes":["chat"],"ramNote":"6 GB or more recommended","blurb":"8B-class quality in 2.5 GB. First GPU load is slow.","recommended":false}
]
```
</details>

**Notas sobre los elegidos**
- **Flags apagados a propósito.** `supportsFunctionCalling` y `supportsThinking` se activan solo después de verificarlos en un dispositivo. Los casos dudosos son:
  - LFM2.5-1.2B-Instruct: la tarjeta dice que admite tool calling en 0.18.
  - LFM3: las tool calls vuelven como texto XML, no como ToolCalls nativas.
  - Bonsai-8B: usa la plantilla ChatML de Qwen3 "con el bloque de razonamiento intacto".
- **Alternativa al n.º 10.** Si te preocupa la primera carga en GPU de Bonsai (unos 4 minutos) o que solo tenga 549 descargas, usa `litert-community/Qwen3.5-2B` / `Qwen3.5-2B_int8.litertlm`. Pesa 2119843840 B y es solo texto.
- **Un Engine por conversación.** Las tarjetas de LFM2.5, Qwen3.5 y MiniCPM-V avisan de que el estado recurrente híbrido se filtra entre conversaciones. Hace falta un Engine por cada conversación.
- **Versión del motor.** Qwen3.5-0.8B `mixed48` necesita LiteRT-LM 0.20.0 y falla en 0.19.2. Los archivos `_v0200` están compilados para 0.20.0.

### 1.2 Entradas existentes: mirrors desactualizados, duplicados y procedencia

**Mirrors que hay que volver a copiar desde upstream y actualizar `sizeInBytes`:**

| Entrada | Bytes en warped | Bytes en upstream | Diferencia | Nota |
|---|---|---|---|---|
| **qwen3.5-2b-vl** | 3148905040 | 3152429056 | +3.524.016 | **Prioridad 1.** La re-cuantización del 2026-10-11 deja en float las proyecciones gate de GatedDeltaNet. Corrige un bucle de repetición en CPU: con "17 × 23" el modelo repetía `340 + 17 = …` hasta agotar el límite de tokens. |
| qwen3.5-0.8b | 963184864 | 964657152 | +1.472.288 | El archivo recomendado (⭐) para 0.20.0 es ahora `mixed48_h1024` (486,5 MB). |
| **qwen3-4b** | 2659057664 | 2272935936 | −386.121.728 | El LFS oid es distinto (f0794bc7… frente a 4877b236…). El tamaño coincide con el de Instruct-2507, pero el oid no. **Hay que averiguar qué archivo es.** |
| smolvlm2-500m | 360822960 | 363085824 | +2.262.864 | |
| ministral-3-3b | 2340982768 | 2342895616 | +1.912.848 | |
| ministral-3-3b-reasoning | 2340982768 | 2342895616 (`model.litertlm`) | +1.912.848 | |
| smolllm3-3b | 2002257840 | 2004664320 | +2.406.480 | |
| olmo-2-1b | 931241056 | 933543936 | +2.302.880 | |
| internvl3_5-1b | 817517936 | 819838976 | +2.321.040 | |
| ovis2.5-2b | 2148712880 | 2151020544 | +2.307.664 | |
| qwen2.5-coder-1.5b | 1117385648 | 1118076928 | +691.280 | |
| qwen2-vl-2b | 1783424544 | 1783808000 | +383.456 | |
| smolvlm2-2.2b | 1511123888 | 1511391232 | +267.344 | |
| paddleocr-vl | 1390305472 | 1390542848 | +237.376 | |
| phi-4-mini-reasoning | 2783974384 | 2784198656 | +224.272 | |
| qwen3.5-4b | 2754365536 | 2754166784 | −198.752 | Para 0.20.0 también existe `_mixed_int4_gpu_composite_v0200` (2698231808). |
| llava-ov-0.5b | 828590400 | 828669952 | +79.552 | |
| lfm2.5-1.2b-thinking | 1244594224 | 1244659712 | +65.488 | |
| lfm2.5-vl-450m | 563549568 | 563609600 | +60.032 | El archivo int8 cambió el 2026-10-30. |
| lfm2.5-230m | 266053344 | 266108928 | +55.584 | Para 0.20.0 en GPU, la tarjeta recomienda `_int8_v0200` (268369920). |
| qwen3-4b-thinking | 2274193168 | 2274213888 | +20.720 | |
| qwen2.5-1.5b | 1597931520 | 1597922856 | −8.664 | |

Seis mirrors crecieron unos 2,3 MB: olmo, internvl, ovis, smolllm3, smolvlm2-500m y ministral. Parece un mismo re-empaquetado; un ejemplo sería la corrección de plantilla de chat para el formato de content-parts de 0.18. No está confirmado repo por repo, así que conviene revisar el changelog de cada tarjeta.

**Duplicados y procedencia**
- **Duplicado:** `gemma-3n-E2B-it-int4` y `gemma-3n-E2B-official` son el mismo archivo byte a byte (oid `2ed7bc3a0026c93d…`). Los dos tienen `"recommended": true`. Hay que quitar uno.
- **Origen desconocido:** `qwen3-0.6b` usa `qwen3_0_6b_mixed_int4.litertlm` (497,5 MB), y ningún repo de litert-community tiene ese archivo. Upstream ofrece dos opciones:
  - `Qwen3-0.6B.litertlm` (613,7 MB, necesita 0.18 o posterior).
  - `Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm` (343,5 MB).
- **Metadatos desfasados:** el bloque `meta` sigue diciendo `engineVersion: 0.17.1` y `verifiedOn: 2026-10-03`, pero `libs.versions.toml` ya está en 0.20.0. Hay que volver a verificar en 0.20.0 todos los flags marcados como verificados en dispositivo.

**Entradas comingSoon que ya tienen `.litertlm` en upstream**

Siguen bloqueadas porque la app aún no tiene el pipeline de ASR, TTS o embeddings, no porque falte el archivo.

| Entrada | Archivo upstream | Bytes | Licencia |
|---|---|---|---|
| parakeet-tdt-0.6b | litert-community/parakeet-tdt-0.6b-v3 / `parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm` | 614588752 | cc-by-4.0 |
| moonshine-tiny | litert-community/moonshine-tiny / `moonshine_tiny_5s_i8.litertlm` | 29676624 | mit |
| whisper-tiny | litert-community/whisper-tiny / `whisper_tiny_30s_i8.litertlm` (variante stateful: 41919648) | 41804416 | apache-2.0 |
| kokoro-82m | litert-community/Kokoro-82M / `kokoro_int8_fp16.litertlm` | 294783298 | apache-2.0 |
| embeddinggemma-300m | Para 300M solo hay builds para la NPU Tensor-G4. La opción genérica es litert-community/embeddinggemma-2-text-270m-litert-lm / `embeddinggemma-2-text-270m.litertlm` | 164626432 | apache-2.0 |
| flux-klein-4b | litert-community/FLUX.2-klein-4B-LiteRT / `flux2-klein-4b.litertlm` | 4653628848 | apache-2.0 |

- `functiongemma-270m`, `qwen3-asr-0.6b` y `paddleocr-vl` ya tienen `.litertlm` en sus mirrors. Solo les falta el pipeline.
  - `functiongemma-270m` tiene además una fuente upstream sin gating: `litert-community/functiongemma-mobile-actions_q8_ekv1024.litertlm` / `mobile-actions_q8_ekv1024.litertlm` (284,4 MB).
- **Siguen sin `.litertlm` en ningún sitio:** gemma3-4b-it, gemma3-12b-it, tinyllama-1.1b, qwen2.5-0.5b, matcha-tts, qwen3-emb-0.6b, qwen3-rerank-0.6b y z-image-turbo. Para las entradas de chat conviene quitarlas en favor de gemma-4-E2B, Qwen3-0.6B y Qwen3.5-0.8B.

### 1.3 Candidatos por nivel de RAM (sin contar el top 10)

Quedaron fuera:
- Builds atadas a una NPU o SoC concretos (Qualcomm, MediaTek, Tensor, Intel PTL).
- Builds `-Web`.
- Repos de TTS, ASR, embeddings y text-to-image.
- Todo lo que pasa de 10 GB.

Salvo que se indique otra cosa, todo es de litert-community y sin gating.

**Teléfonos de ≤2 GB (archivo de hasta unos 700 MB, más un grupo límite de 736–793 MB)**

| Repo | Archivo | MB | Licencia | Modalidad | Nota |
|---|---|---|---|---|---|
| LFM2.5-230M | LFM2.5-230M_int4_v0200.litertlm | 177,8 | lfm1.0 | texto | Un 33% más pequeño que el int8 actual. La tarjeta recomienda el int8 por calidad. |
| LFM2.5-350M | LFM2.5-350M_int8_v0200.litertlm | 406,4 | lfm1.0 | texto | Versión de más precisión del 350M int4 del top 10. |
| MNN-Pocket-0.3B | MNN-Pocket-0.3B_int8.litertlm | 320,0 | apache-2.0 | texto | Familia nueva. No se leyó su tarjeta. |
| granite-docling-258M | granite-docling-258M.litertlm | 338,0 | apache-2.0 | texto + visión | Conversión de documentos. Nicho, no es de chat. |
| Qwen3-0.6B | Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm | 343,5 | apache-2.0 | texto | 154 MB menos que el `qwen3-0.6b` actual. |
| granite-4.0-h-350m | granite-4.0-h-350m_int8.litertlm | 436,1 | apache-2.0 | texto | Híbrido Mamba2. TTFT en CPU de unos 21 s en un S26, y el motor GPU no arrancó en 0.16. Prioridad baja. |
| sarashina2.2-0.5b-instruct-v0.1 | …_int4.litertlm | 534,6 | mit | texto | Orientado a japonés. |
| Ternary-Bonsai-1.7B | experimental/bonsai-1.7b-int2all-32k-sdpa-fp16.litertlm | 564,1 | apache-2.0 | texto | Experimental. El fp16 se desborda en GPU. |
| Falcon-H1-0.5B-Instruct | …_int8.litertlm | 650,4 | other | texto | Familia híbrida nueva. |
| MediaPipe-TextProofreader-200M / -TextSummarizer-200M | proofread_quant_200m / summarization_quant_200m_2modes | 117,6 cada uno | gemma | texto | Modelos de una sola tarea, no de chat. |
| *Límite:* LFM2.5-1.2B-JP | …_int4.litertlm | 736,1 | other | texto | Japonés. |
| *Límite:* InternVL3-1B | InternVL3-1B.litertlm | 738,9 | apache-2.0 | texto + visión | Es la generación anterior a InternVL3.5-1B, que ya está. Omitir. |
| *Límite:* Ternary-Bonsai-1.7B | bonsai-1.7b-int2pc-4k-fp32.litertlm | 765,8 | apache-2.0 | texto | El archivo que recomienda la tarjeta. Funciona en GPU y CPU. |
| *Límite:* Qwen3.5-0.8B | Qwen3.5-0.8B_dynamic_wi8_afp32.litertlm | 790,7 | apache-2.0 | texto | int8 completo. Necesita 0.20.0. |
| *Límite:* MiniCPM5-1B | minicpm_wi4b32_wi8_afp32.litertlm | 792,6 | apache-2.0 | texto | Familia nueva, 0 descargas. |

**No añadir** `1Bit-Bonsai-1.7B-PoC` (550,7 MB). La tarjeta dice que "no hay kernel INT1 en el acelerador GPU de LiteRT" y lo presenta como prueba de concepto.

**Teléfonos de 3–4 GB (archivo de 0,8 a 2,0 GB)**

| Repo | Archivo | MB | Licencia | Modalidad | Nota |
|---|---|---|---|---|---|
| sarashina2.2-1b-instruct-v0.1 | …_int4.litertlm | 904,7 | mit | texto | Japonés. |
| PaddleOCR-VL-1.6 | PaddleOCR-VL-1.6_decoder_int8.litertlm | 1040,4 | apache-2.0 | texto + visión | 350 MB menos que el archivo OCR actual en comingSoon. |
| MiniCPM-V-4.7-1B | MiniCPM-V-4.7-1B_int8.litertlm / …-VL_int8vis.litertlm | 1221,6 / 1698,2 | apache-2.0 | texto / texto + visión | Publicado el 2026-10-12. Para GPU Mali se recomienda int8vis. |
| Spark-X2.5-1.7B | …_int4.litertlm | 1264,3 | apache-2.0 | texto | Familia nueva. |
| Qwen3.5-0.8B | Qwen3.5-0.8B-VL_int8.litertlm | 1303,7 | apache-2.0 | texto + visión | Visión de Qwen3.5 en 0,8B. La tarjeta lo indica para 0.19.x. |
| Xiaomi-OCR-0 | …_int8.litertlm | 1314,8 | apache-2.0 | texto + visión | OCR. |
| Zamba2-1.2B-instruct | …_int8.litertlm | 1430,5 | apache-2.0 | texto | Familia híbrida nueva. |
| LFM3-Audio-2B-LiteRT | lfm3-audio-2b_int4_b128_c2048_h30.litertlm | 1531,2 | other | cualquier modalidad | Audio. |
| LFM2-2.6B | LFM2-2.6B_int4_v0200.litertlm | 1531,6 | lfm1.0 | texto | Build para 0.20.0. |
| MiniCPM5-2B | MiniCPM5-2B_int4.litertlm | 1553,7 | apache-2.0 | texto | 0 descargas. |
| VibeThinker-1.5B | VibeThinker-1.5B.litertlm | 1567,6 | mit | texto | Razonamiento. Pico de 735–765 MB en GPU frente a 2245–2265 MB en CPU. |
| TinySwallow-1.5B-Instruct | …litertlm | 1567,6 | apache-2.0 | texto | Japonés. |
| InternVL3_5-2B | model.litertlm | 1615,5 | apache-2.0 | texto + visión | Hermano mayor de InternVL3.5-1B. |
| LFM2.5-2.6B | …_int4.litertlm | 1668,3 | other | texto | El LFM2.5 más grande. |
| granite-4.0-h-1b | …_int8.litertlm | 1683,2 | apache-2.0 | texto | Híbrido Mamba2. |
| Falcon-H1-1.5B-Instruct / -Deep | …_int8 | 1725,6 / 1833,4 | other | texto | Familia nueva. |
| SmolLM2-1.7B-Instruct | …_dynamic_wi8_afp32 | 1730,9 | apache-2.0 | texto | Cubre el hueco entre SmolLM2 360M y SmolLM3 3B. |
| Hy-MT2-1.8B | …_int8 | 1827,1 | apache-2.0 | texto | Traducción. |
| G9v3-3B | …_int4 | 1834,6 | apache-2.0 | texto | Familia nueva. |

**Teléfonos de 6 GB (archivo de 2,0 a 3,5 GB)**

| Repo | Archivo | MB | Licencia | Nota |
|---|---|---|---|---|
| VibeThinker-3B | model.litertlm | 2059,3 | mit | Razonamiento. |
| LFM3-VL-2B-LiteRT | LFM3-VL-2B_int4.litertlm | 2071,7 | other | Visión LFM más reciente. |
| Qwen3.5-2B | Qwen3.5-2B_int8.litertlm | 2119,8 | apache-2.0 | Gemelo de solo texto de la entrada VL, 1 GB más pequeño. |
| Ternary-Bonsai-8B (experimental) | `experimental/` SDPA | ~2160 | apache-2.0 | Variante del n.º 10 del top 10. |
| North-Micro-Vision-Instruct | …_int4 | 2191,0 | apache-2.0 | Visión, familia nueva. |
| granite-4.1-3b / granite-4.2-3b / granite-4.0-micro | …_int4 | 2191,5 / 2190,8 / 2198,6 | apache-2.0 | 4.1 llama a herramientas. 4.2 razona, pero el int4 le cuesta 11 puntos; el int8 (3761,7 MB) iguala al original. |
| MiniCPM-V-4.7-1B | …-VL_int8.litertlm | 2210,9 | apache-2.0 | Codificador de visión en fp16. |
| gemma-4-E2B-it-litert-lm | gemma-4-E2B-it-gpu.litertlm | 2340,9 | apache-2.0 | La tarjeta dice que está optimizado para **Web**. No sustituir en Android sin probar. |
| LFM2.5-VL-3B | …_int4_fixB | 2352,2 | other | Visión. |
| NVIDIA-Nemotron-Labs-Dory1.0-4B | …_int4 | 2403,9 | other | Familia nueva. |
| Nanbeige4.1-3B / 4.2-3B | model.litertlm | 2411,4 / 2579,3 | apache-2.0 | Familia nueva. |
| Jan-nano / Polaris-4B-Preview / Qwen3-4B-Thinking-2507 | model.litertlm | 2477,2 cada uno | apache-2.0 | Fine-tunes agénticos y de razonamiento. |
| Spark-X2.6-4B | …_int4 | 2483,1 | apache-2.0 | |
| Qwen3.5-4B-3D-Coder | …_mixed_int4_ekv16384 | 2710,6 | apache-2.0 | Contexto de 16k. |
| Agents-A1-4B | …_mixed_int4 | 2754,5 | apache-2.0 | Agentes. |
| Zamba2-2.7B / Mage-VL / WeVisOne-VL-2B int8 / InternVL3_5-4B | | 2803,2 / 2812,1 / 2914,0 / 2995,2 | apache-2.0 | Texto y visión. |
| LFM3-Omni-2B-LiteRT | …_int8 | 3226,8 | other | Cualquier modalidad. |
| gemma-4-E4B-it-litert-lm | gemma-4-E4B-it-gpu.litertlm | 3310,9 | apache-2.0 | Misma salvedad de Web que E2B. |
| Falcon-H1-3B-Instruct | …_int8 | 3385,5 | other | |

**Teléfonos de 8 GB o más (archivo de más de 3,5 GB)**

| Modelo | MB | Licencia |
|---|---|---|
| Nemotron-3-Nano-4B int8 | 4126,7 | other |
| MiniCPM-V-4 int8 | 4214,0 | apache-2.0 |
| Olmo-3-7B-Think int4 | 4309,5 | apache-2.0 (razonamiento) |
| NVIDIA-Nemotron-3.5-Bolt-E4B int4 | 4404,8 | other |
| DeepSeek-R1-Distill-Qwen-7B q4 | 4533,7 | mit |
| Falcon-H1R-7B int4 | 4689,2 | other |
| codegemma-7b-it int4 | 4724,4 | gemma |
| Ministral-3-8B-Instruct-2512 int4 | 5039,2 | apache-2.0 |
| granite-4.1-8b int4 | 5152,1 | apache-2.0 |
| NVIDIA-Nemotron-Nano-9B-v2 int4 | 5592,6 | other |
| Qwen3.5-9B mixed_int4 | 6060,4 | apache-2.0 |
| Ornith-1.5-9B mixed_int4 | 6060,4 | mit |
| gemma-4-12B-it-gpu | 6195,7 | apache-2.0 (salvedad de Web) |

### 1.4 Licencias y gating

- **Los upstream con gating fallan sin token**, porque la app descarga de forma anónima:
  - google/gemma-3n-E2B/E4B-it-litert-lm (gating manual).
  - En litert-community: Gemma3-1B-IT, gemma-3-270m-it, functiongemma-270m-ft-mobile-actions y -tiny-garden, Llama-3.2-1B/3B, MedGemma-1.5-4B-IT y Llama-4-Scout (gating automático).
  - Las entradas actuales de esos modelos funcionan solo porque apuntan a mirrors de warped-community sin gating. Ninguno del top 10 tiene gating.
- **Redistribuir modelos con gating es otra cuestión.** Los mirrors deben llevar los términos de upstream:
  - Gemma Terms of Use para gemma-3 y 3n.
  - Llama 3.2 Community License para Llama.
  - La licencia "other" de MedGemma.
- **Mirrors sin licencia en su tarjeta:** gemma-3-1b-it, gemma-3-270m-it, gemma-3n-E2B-it, gemma-3n-E4B-it, gemma-4-E2B-it y gemma-4-E4B-it. Hay que añadirla. Gemma 4 es apache-2.0 en upstream, así que en esos dos solo falta arreglar la tarjeta.
- **Licencias no estándar que hay que revisar:**
  - Todos los Liquid (LFM2, LFM2.5, LFM3): `lfm1.0` o `lfm-open-license-v1.0`. Ya se publican cuatro entradas LFM.
  - Falcon-H1 y NVIDIA Nemotron: "other".
  - FastVLM: `apple-amlr`. Ya está en la allowlist; hay que comprobar si sus términos permiten usarlo en la app.
  - Parakeet: cc-by-4.0, que obliga a dar atribución.
- **No usar como descargas del catálogo:** archivos `-Web`, `_cpu` y de NPU concreta (backend o SoC equivocado), ni nada de más de 10 GB.

---

## 2. ¿Es viable soportar GGUF (llama.cpp)?

**Veredicto: VIABLE CON CONDICIONES, como segundo motor local opcional y solo en arm64-v8a (más x86_64 para el emulador).**

**Resumen ejecutivo**
- **Encaja bien en la arquitectura actual:**
  - `LlmModelHelper` ya hace de interfaz.
  - `modelFormat` ya se guarda como texto en Room, así que no hace falta migración.
  - `EngineManager` ya garantiza un solo motor cargado a la vez.
  - La licencia es MIT y las `.so` cumplen la alineación de 16 KB.
- **No resuelve los teléfonos Go de 32 bits.** llama.cpp upstream no soporta `armeabi-v7a`. Para 32 bits habría que evaluar antes MediaPipe tasks-genai u ONNX Runtime, que sí traen v7a, y no un fork propio.
- **Lo que aporta de verdad es amplitud de catálogo en gama media y alta**, y más parámetros configurables (repeat penalty, hilos, tamaño de contexto). En gama baja solo vale la pena si gana a LiteRT en una medición real (P0).
- **El plan de integración no compila tal como está escrito.** Hay que corregir el CMake (librerías compartidas, `llama-common`, `LLAMA_OPENSSL`) y añadir un proceso aislado.
- **Esfuerzo:** el MVP de texto es de unas **3–4 semanas** de un ingeniero. La paridad completa (catálogo con variantes, herramientas y thinking, visión) suma unas **7–10 semanas**. Son estimaciones, no mediciones.

### 2.1 Razonamiento

- **Ecosistema:** hay muchos más repos GGUF que LiteRT-LM.
  - La cifra de 226.754 frente a 714 (unas 317 veces más) no es fiable; ver §2.5.
  - Aun así, para un catálogo curado con allowlist lo que cuenta es cuántos modelos de 0,3–1,5B verificados en dispositivo se pueden ofrecer.
  - GGUF cubre arquitecturas y fine-tunes que nunca llegarán a `.litertlm`.
- **Tamaños GGUF frente a LiteRT** (verificados con el endpoint tree):

| Modelo | GGUF | LiteRT en la allowlist |
|---|---|---|
| gemma-3-270m-it | Q4_0 241.574.944 | 304.005.120 |
| Qwen2.5-0.5B-Instruct | Q4_0 428.730.208 | 546.660.344 |
| Llama-3.2-1B-Instruct | Q4_0 773.025.920 | 963.903.488 |
| gemma-3-1b-it | Q4_K_M 806.058.240 (ggml-org); Q4_0 721.918.496 (unsloth) | **584.417.280 (LiteRT es más pequeño)** |
| SmolLM2-360M | Q4_K_M 270.590.880 | 373.719.040 |
| Qwen3-0.6B | Q8_0 639.446.688 (único archivo del repo oficial) | — |

- **Coste en el APK (arm64, librerías stripped):**
  - Solo texto con las 7 variantes de CPU: unos 13,2 MB por ABI (unos 5 MB comprimido).
  - Con `libmtmd` y `libllama-common` (Jinja): unos 22 MB (unos 9 MB comprimido).
- **Rendimiento:**
  - Medido por terceros con Qwen3-0.6B Q4_K_M: unos 50 t/s generando y 200 t/s de prefill en un Snapdragon 865; unos 62 y 284 t/s en un Dimensity 9400.
  - **No hay datos para A53 o A55 con modelos de 1–3B**, ni una comparación directa con LiteRT-LM. Por eso P0 es la fase que decide.
- **GPU:**
  - Vulkan en Android está inmaduro: 14 issues abiertos de cuelgues y resultados erróneos.
  - OpenCL solo funciona bien en Adreno 750 o superior.
  - Hexagon es experimental.
  - El MVP es **solo CPU**.

### 2.2 Condiciones

1. **Solo arm64-v8a y x86_64.** El objetivo de 2 GB se cumple en teléfonos de 2 GB con sistema de 64 bits.
2. **CMake corregido:**
   - `BUILD_SHARED_LIBS=ON` + `GGML_BACKEND_DL=ON` + `GGML_CPU_ALL_VARIANTS=ON` + `GGML_NATIVE=OFF`, con KleidiAI en arm64. Esto da despacho de CPU en tiempo de ejecución: armv8.0 para A53, y dotprod, i8mm, SVE2 o SME en flagships.
   - `LLAMA_BUILD_COMMON=ON` y enlazar el target **`llama-common`**.
   - `LLAMA_OPENSSL=OFF` y quitar `LLAMA_CURL` (está deprecado).
   - Evitar o desactivar `cpp-httplib` si es posible.
   - Resolver OpenMP: o se empaqueta libomp del NDK o se pone `GGML_OPENMP=OFF`. Hay que medir el efecto en batería y calor.
3. **KleidiAI descargado con antelación y fijado.** Nada de `FetchContent` de red en la CI, que hoy lo verifica solo con MD5.
4. **NDK r28 o posterior en la CI**, para tener 16 KB por defecto y alinearse con lo que se prueba upstream. Con r27 haría falta `-Wl,-z,max-page-size=16384`.
5. **Tag de llama.cpp fijado,** de al menos dos semanas de antigüedad. La capa JNI se escribe sobre la API nueva (`llama_batch_ext_*` / `llama_process`) y los cambios de tag se hacen de forma explícita en la CI.
6. **Inferencia en un proceso aislado** (`android:process=":llama"`) con AIDL o Binder para hacer streaming y cancelar, un lock de cambio de motor entre procesos y comprobación de RAM antes de cargar.
7. **Allowlist curada:**
   - Q4_0 o IQ4_XS para 2 GB, Q4_K_M para 3–4 GB, y Q5_K_M o Q8_0 para 6 GB o más.
   - Se excluyen BF16, F16, IQ1 e IQ2, y **`Q4_0_4_4`, `Q4_0_4_8` y `Q4_0_8_8`**, cuyo soporte se eliminó (`ggml.h:250`).
   - Los tamaños se fijan en el asset. HF limita la tasa a las pocas llamadas anónimas.
8. **KV cache en q8_0 con Flash Attention** en gama baja. Hay que limitar n_ctx (por ejemplo `LOW_RAM_GGUF_N_CTX = 2048`) y los hilos.
9. **Reutilizar la caché del turno del asistente desde P1:** reescribir el final de la caché con los tokens del turno renderizado. Sin esto, en un A53 cada turno puede tardar decenas de segundos en dar el primer token.
10. **Fallback seguro para `ProviderType.valueOf`**, por ejemplo `runCatching { valueOf(it) }.getOrDefault(LITE_RT_LM)`, para que un downgrade no tumbe la app.

### 2.3 Plan por fases (un ingeniero; estimación, no medición)

| Fase | Alcance | Esfuerzo | Criterio de salida |
|---|---|---|---|
| **P0: medición de go/no-go** | `llama-bench` en un teléfono arm64 de 2 GB con A53/A55. Comparar gemma-3-1b Q4_0 en GGUF con el `.litertlm` (584.417.280 B) en t/s, TTFT, **RSS y fallos de página**, con repack activado y desactivado. | 3–5 días | Si LiteRT gana o empata en gama baja, GGUF queda solo para gama media y alta. |
| **P0b: alternativa para 32 bits (en paralelo)** | Probar MediaPipe `tasks-genai:0.10.35` en v7a (y ORT si hace falta) en un Go real de 32 bits. | 1–2 días | Decidir si se persigue el objetivo de 32 bits y con qué motor. |
| **P1: MVP de texto en CPU arm64** | Lo detallado en la tabla siguiente. | **3–4 semanas** | Chat GGUF estable en arm64. CI en verde. |
| **P2: catálogo GGUF** | Schema `format` / `variants` / `defaultQuant` / `architecture` / `contextLength`; selector de cuantización por RAM; badge de formato; entradas curadas (unsloth, bartowski, ggml-org, Qwen o mirror en warped-community). | ~1 semana | Descargar y montar varias cuantizaciones por repo. |
| **P3: herramientas y thinking** | Pasar el bucle de herramientas a tipos de dominio (`LocalToolLoopDriver`, `PendingToolCall`); plantillas con `tools`; parseo con `common_chat_parse`; `supportsFunctionCalling` solo para entradas verificadas. | 1–2 semanas | Tool calling verificado en 2–3 modelos. |
| **P4: visión** | `libmtmd` con un `mmprojFile` aparte (segunda descarga) y ruta de imagen en `chatInternal`. El audio sigue solo en LiteRT. | 1–2 semanas | Chat con imagen en SmolVLM-500M. |
| **P5: GPU / NPU** | OpenCL para Adreno 750 o superior, y quizá Hexagon. | Aplazado | Cuando maduren upstream. |
| **P6: 32 bits** | Solo si P0b falla y el objetivo sigue en pie. Requiere un fork v7a propio de llama.cpp y AAB con splits por ABI. Rompe la paridad de funciones: v7a no tiene LiteRT. | Sin estimar (alto) | — |

**Alcance de P1:**

| Área | Trabajo |
|---|---|
| Capa nativa | Submódulo fijado; CMake corregido; JNI sobre la API nueva. |
| Proceso aislado | Proceso `:llama` con AIDL o Binder. |
| Kotlin | `LlamaCppEngine`, `LlamaCppProvider` y `LlamaCppLlmHelper`. |
| Dispatch de motores | `LocalInferenceEngine` con dispatch por tipo en `EngineManager`. |
| Formato y proveedor | `ModelFormat`; `ProviderType.LLAMA_CPP` con fallback seguro. |
| Importación y memoria | Importar `.gguf` comprobando la firma GGUF; `GgufHeaderReader`; estimación de memoria GGUF en `MemoryChecker`. |
| Caché de conversación | Diff de prefijo más reescritura del turno del asistente; política de desbordamiento de contexto. |
| CI | `submodules: recursive`, `cmake;3.22.1+`, ccache, solo arm64 en las PR, comprobación de alineación de 16 KB, auditoría del tag del submódulo. |
| Licencias | Pantalla de licencias con KleidiAI, cpp-httplib y el motor Jinja de common. |

### 2.4 Riesgos principales

- **La API cambia rápido.** llama.cpp publica varios builds al día y hay una transición en curso (`llama_batch_ext`, `llama_process`). Mitigación: capa JNI fina, tag fijado y actualizaciones explícitas.
- **Un fallo nativo mata el proceso.** Un abort o un segfault en ggml, o falta de memoria al cargar, tumba todo. Mitigación: proceso aislado y comprobación de RAM antes de cargar. Coste: otra VM ART, decenas de MB sin medir.
- **El mmap puede saturar la memoria en 2 GB.** El sistema expulsa las páginas mapeadas bajo presión y hay que volver a leerlas de la flash en cada token. Además, el repack copia los pesos a memoria anónima, que lmkd sí contabiliza.
- **Prefill lento en A53.** Afecta al tiempo hasta el primer token si no se reutiliza la caché (condición 9).
- **Cadena de suministro.** KleidiAI se descarga en tiempo de compilación y el submódulo no pasa por `auditDependencies`.
- **Fragmentación de funciones** si algún día se añade v7a (P6).
- **Tamaño del release:** `debugSymbolLevel = "FULL"` empezará a generar símbolos nativos, lo que aumenta el AAB.

### 2.5 Dónde discrepó el crítico y quién tiene razón

| Tema | Evaluación técnica o plan | Crítico | Quién tiene razón |
|---|---|---|---|
| "GGUF es la única vía a los Go de 32 bits" (plan) | El plan lo afirma. La evaluación técnica ya decía que upstream no soporta v7a. | Es falso. Upstream no tiene v7a, y MediaPipe `tasks-genai:0.10.35` (`libllm_inference_engine_jni.so`, 19,2 MB) y `onnxruntime-android:1.32.0` (25,8 MB) sí traen v7a. | **El crítico**, que lo verificó en Google Maven y Maven Central. Quedan sin verificar si MediaPipe está deprecado y qué formatos carga, y si ORT GenAI funciona en v7a. Hay que quitar la frase del plan. |
| CMake estático con un solo `.so` (plan) | `BUILD_SHARED_LIBS=OFF`, `LLAMA_CURL=OFF`, target `common`. | No compila: `GGML_BACKEND_DL` exige librerías compartidas (`ggml/src/CMakeLists.txt:182-183`). `LLAMA_CURL` está deprecado; `common` no se compila por defecto con `add_subdirectory` y su target es `llama-common`. | **El crítico**, que cita las líneas del CMake de master. Sin esto, o no hay despacho de CPU (regresión en flagships) o hay riesgo de SIGILL. |
| Proceso aislado | La evaluación lo exige; el plan no lo incluye. | Contradicción entre los dos documentos: faltan 3–5 días de AIDL y un lock entre procesos. | **El crítico.** Se incluye en P1, y por eso el MVP pasa de 2–3 a 3–4 semanas. |
| Volver a evaluar el turno del asistente | El plan lo deja para "optimizar más adelante". | En un A53 cuesta decenas de segundos por turno; hay que hacerlo en P1. | **El crítico**, aunque es una estimación sin medir. El riesgo es lo bastante alto para adelantarlo. |
| Conteo de 226.754 frente a 714 (317 veces) | La evaluación lo presenta como dato. | La metodología es sospechosa: HF ignora `library=litert-lm`. No se pudo reproducir por el límite de tasa. | **El crítico** en cuanto a la cautela. La dirección (GGUF tiene muchísimos más repos) es sin duda correcta, pero la cifra no debe publicarse. Para un catálogo curado no cambia la decisión. |
| NDK 27 (plan) frente a 29 (ejemplo y CI upstream) | Las dos opciones. | Las dos sirven, pero conviene r28 o posterior. | **Los dos tienen razón en parte.** r27 funciona con el flag de 16 KB; subir a r28 o posterior reduce el riesgo. |
| Cuantizaciones `Q4_0_4_x` y `Q4_0_8_8` | Se daban como "no verificado". | Confirmado que se eliminaron (`ggml.h:250`, `ggml.c:912`). | **El crítico.** Hay que excluirlas. |
| Tamaño de gemma-3-1b Q4_K_M (806.058.240 frente a 806.058.272) | Parecía una discrepancia. | Son repos distintos (ggml-org y unsloth). | No hay contradicción. |
| Número de entradas de la allowlist (63 en el plan) | — | Son 64. | **El crítico.** Es un detalle menor. |
| Riesgos no mencionados por nadie más | — | OpenMP y libomp, KleidiAI con MD5, fallback de `valueOf`, saturación de memoria por mmap, avisos de licencias. | **El crítico.** Ya están incorporados en las condiciones. |

**Conclusión de la reconciliación:** los tres análisis coinciden en que GGUF es viable en arm64. El crítico tiene razón en todas las correcciones técnicas verificables. El veredicto final es más prudente que el del plan: GGUF es un motor opcional para ampliar el catálogo, decidido por la medición de P0, y no la solución para los 32 bits.

---

## Próximos pasos recomendados (por valor/esfuerzo)

1. **Volver a copiar `qwen3.5-2b-vl` desde upstream** (corrige el bucle de repetición) y actualizar su `sizeInBytes`. Es poco esfuerzo y evita un bug visible para el usuario.
2. **Limpiar la allowlist:** quitar el duplicado de gemma-3n-E2B, averiguar qué archivo es `qwen3-4b` (el oid no coincide), aclarar el origen de `qwen3-0.6b` y actualizar el `meta` a 0.20.0.
3. **Revisar las licencias de Liquid AI y FastVLM** y añadir la licencia a las 6 tarjetas de Gemma de warped-community.
4. **Añadir el top 10** del JSON y verificar en dispositivo con 0.20.0 antes de activar más flags.
5. **Volver a copiar los otros 21 mirrors** y revisar el changelog de cada tarjeta.
6. **GGUF P0 (3–5 días):** medir GGUF frente a LiteRT en un teléfono arm64 de 2 GB con A53/A55. Esta medición decide el go/no-go.
7. **Prueba de MediaPipe tasks-genai en v7a (1–2 días)**, en paralelo, si los teléfonos Go de 32 bits siguen siendo objetivo.
8. **Si P0 sale bien: P1, el MVP de GGUF (3–4 semanas)** con el CMake corregido y el proceso aislado. Después P2 (catálogo), P3 (herramientas y thinking) y P4 (visión).

Los datos de origen están en el scratchpad:
- Datos del árbol de HF: `/tmp/claude-1000/-home-cotizcesar-Documents-warped/c8e718eb-760e-47cb-8974-646d0196cf3c/scratchpad/data/sweep.json`
- Tamaños GGUF en HF: `/tmp/claude-1000/-home-cotizcesar-Documents-warped/c8e718eb-760e-47cb-8974-646d0196cf3c/scratchpad/hf_sizes.txt`
- Respuestas de HF del plan de integración: `/tmp/claude-1000/-home-cotizcesar-Documents-warped/c8e718eb-760e-47cb-8974-646d0196cf3c/scratchpad/hf/`
- Release de llama.cpp medida: `/tmp/claude-1000/-home-cotizcesar-Documents-warped/c8e718eb-760e-47cb-8974-646d0196cf3c/scratchpad/llrel/`
- Pruebas de la revisión crítica (CMake y `llama.h` de llama.cpp, AAR de LiteRT-LM): `/tmp/claude-1000/-home-cotizcesar-Documents-warped/c8e718eb-760e-47cb-8974-646d0196cf3c/scratchpad/rev/`