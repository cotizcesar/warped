# Qué le falta a Warped y cómo hacerla muchísimo mejor

*Informe para el dueño de Warped. Revisé en modo solo lectura la rama `feature/m3-lowram-audit` el 2026-11-27. Combina 4 líneas de análisis: inventario, calidad, comunidad y competencia. Mientras tanto avanzan otras dos líneas de investigación: (a) ampliar el catálogo de Hugging Face y (b) ver si GGUF y llama.cpp son viables. Las cito como dependencias cuando un ítem las necesita.*

---

## 1. Resumen ejecutivo

- **La conversación básica se rompe justo donde Warped quiere ganar, en teléfonos de 2 GB.** No hay gestión de contexto: se envía el historial completo y `contextSize` no llega al motor fuera del modo de poca RAM (`LiteRTLmEngine.kt:160`). Además, la propia app descarga el motor al pasar a segundo plano (`EngineManager.kt:380`), y la respuesta parcial solo se guarda al llegar `Done`.
- **La app promete más de lo que entrega.** Ofrece 5 tipos de proveedor remoto y solo funciona LM Studio: OpenAI, Anthropic, Ollama y Custom lanzan `error(...)` al enviar (`ProviderRouter.kt:145`). Hay 4 pantallas construidas a las que no se puede llegar: Prompt Lab, Benchmark, Models (con la importación) y Endpoints.
- **Faltan cosas que cualquier usuario de LM Studio espera:** system prompt (la columna existe pero siempre se escribe como `null`, `ChatRepositoryImpl.kt:63`), regenerar o editar mensajes, buscar chats, exportar o hacer copia de seguridad, y tok/s en inferencia local.
- **Hay muchas mejoras rápidas y baratas:** TTS del sistema, recibir texto compartido (ACTION_SEND y PROCESS_TEXT), HUD de rendimiento, búsqueda FTS4 y errores localizados. Cada una cuesta una semana o menos y todas usan código que ya existe.
- **El diferenciador a medio plazo es un servidor compatible con OpenAI en el propio teléfono, más RAG local.** El servidor es la petición más votada en PocketPal y en Gallery. Warped ya va por delante en privacidad (SQLCipher y Keystore), y ninguna app de la competencia lo destaca.

**Estrella del norte: «chats que nunca mueren».** Es un ciclo de vida fiable de la generación que junta tres ítems: gestión de contexto (#1), supervivencia en segundo plano (#2) y protección al cargar modelos (#5). Las 4 líneas de análisis coinciden en esto, y los crashes y el «contexto lleno» son el mayor grupo de quejas en todos los repositorios de la competencia. Además, el servidor y el RAG necesitan esa misma base: un presupuestador de tokens, un foreground service y guardado incremental.

---

## 2. Diagnóstico

| Área | Fortaleza actual | Brecha principal | Quién lo hace mejor |
|---|---|---|---|
| Privacidad | BD con SQLCipher y claves API cifradas con Keystore (líder del sector) | No hay declaración de privacidad escrita ni APK firmado fuera de Play | Ninguna app comunica cifrado; F-Droid y Obtainium cuentan para este público |
| Modelos | Catálogo de 64 entradas, recomendaciones según la RAM y descargas con pausa | Sin búsqueda ni filtros, sin token de HF, la importación es inalcanzable, sin gestor de almacenamiento, 18 entradas «próximamente» | PocketPal y Off Grid (búsqueda en HF, coste de RAM por modelo) |
| Inferencia local | LiteRT-LM, detección de poca RAM, `onTrimMemory` | Sin presupuesto de contexto ni recuperación cuando se desborda, sin tok/s, TTFT ni medidor, `token_count = length/4` | LM Studio; ChatterUI (estimador de contexto) |
| Remoto | Funciona LM Studio, con stats | OpenAI, Anthropic, Ollama y Custom fallan al enviar | Todas las demás que tienen modo remoto |
| Chat | Streaming, Markdown, panel de razonamiento con interruptor, herramientas web, adjuntos y visión | Sin system prompt, sin regenerar ni editar, sin búsqueda, renombrar ni fijar, sin exportar | PocketPal (Pals, regenerar), ChatterUI (Card v2, exportar) |
| Voz | Dictado con SpeechRecognizer | Sin TTS, sin modo manos libres, el STT no está garantizado offline | PocketPal (Kokoro y TTS del sistema), Off Grid (Whisper, manos libres) |
| Integración con Android | — | El manifest solo tiene MAIN: sin share target, PROCESS_TEXT ni tile | Gallery (share-in) |
| Servidor y agentes | Herramientas web agénticas | Sin servidor local, sin MCP, sin RAG local | OlliteRT (servidor sobre el mismo motor), Gallery (MCP, EmbeddingGemma) |
| Fiabilidad y rendimiento | Checkpoints de descarga | El motor se descarga a mitad de una respuesta, sin foreground service, Markdown O(n²) en el hilo principal, baseline profile vacío, KDF y Keystore en el arranque, sin diagnóstico ni control térmico | Nadie gestiona la temperatura: es una oportunidad |
| Calidad interna | Cero warnings y CI verde | `ChatViewModel.kt` tiene 4216 líneas, androidTest no corre en CI, unos 40 errores en inglés fijo | — |

---

## 3. Hoja de ruta

Esfuerzo: **S** = una semana o menos, **M** = 1 a 3 semanas, **L** = 1 a 2 meses, **XL** = más de 2 meses.

### Ahora: mejoras rápidas (sprint 1 y 2)

| # | Qué es | Por qué importa (evidencia) | Esfuerzo | Dependencias |
|---|---|---|---|---|
| 6 | System prompt por chat y global, y una hoja rápida de parámetros en el chat | Es lo primero que espera un usuario de LM Studio. La columna `system_prompt` ya existe y basta con quitar el `null` en `ChatRepositoryImpl.kt:63` y añadir la UI. Las 3 líneas que tocan el chat lo piden | S | Ninguna. Añadir también el campo a los presets |
| 4 | Hacer alcanzables Prompt Lab, Benchmark, Models (con importación) y Endpoints | Están registradas en `NavGraph.kt` (L457, L537, L540) pero no tienen entrada. El README anuncia Prompt Lab y Benchmark. `ModelImportManager` está construido y no se usa | S | La línea (b) decide cuánto se promociona la importación de GGUF |
| 3 | Conectar los proveedores OpenAI, Anthropic, Ollama y Custom | Hoy 4 de los 5 tipos fallan al enviar, lo que se lee como una promesa rota. `chat()` ya existe en cada proveedor: falta un adaptador en `ProviderRouter.resolveHelper` y la ruta de carga en `ChatViewModel` (~L944 y ~L3374) | M (casi rápido) | Ninguna. Añadir tests de contrato por proveedor |
| 8 | HUD local con tok/s, TTFT, medidor de contexto y `token_count` real | La velocidad es la métrica que define el «LM Studio». El formato de stats ya existe en la ruta de LM Studio: hay que medir el tiempo en `LiteRTLmProvider` y emitir `Done(stats)` | S/M | Un tokenizador exacto según el motor (línea b) |
| 9 | Lectura en voz alta con TTS del sistema y, después, manos libres | Funciona offline y no ocupa RAM en teléfonos de 2 GB. Cierra el ciclo de voz, porque el dictado ya existe. Lo tienen PocketPal, ChatterUI, Layla y Off Grid | S | Ninguna. Las voces neuronales quedan para equipos de gama alta |
| 12 | ACTION_SEND y PROCESS_TEXT (el tile va después) | Es la forma más natural de llegar al asistente en Android. Solo pide cambiar el manifest y rellenar el campo de entrada | S (tile: M) | Ninguna |
| 10 | Búsqueda FTS4, renombrar, fijar chats y estado vacío | FTS4 funciona con SQLCipher y `updateTitle` ya existe. Ningún competidor móvil tiene una búsqueda buena | S/M | Ninguna |
| 13 | Errores tipados y localizados con una acción de recuperación | Unos 40 strings en inglés fijo rompen la versión en español. Es requisito para los botones de recuperación de #1 | S | Ninguna |
| 21 | Control fino del razonamiento: presupuesto de tokens, mapeo por modelo y copiar el texto | El interruptor ya existe (`AdvancedPreferences.thinkingEnabled`). En teléfonos lentos, apagar el razonamiento es lo que los hace usables | S | Ninguna |
| 24 | Filtros del catálogo («cabe en mi RAM», capacidad) y token de HF | Son baratos, y su valor crece con el catálogo ampliado | S | **Línea (a)** |
| 31 | APK firmados en GitHub Releases (Obtainium) y declaración de privacidad | El público objetivo es sensible a la privacidad. Es sobre todo trabajo de CI | S/M | Ninguna. F-Droid después |

### Próximo: diferenciadores (trimestre 1 y 2)

| # | Qué es | Por qué importa (evidencia) | Esfuerzo | Dependencias |
|---|---|---|---|---|
| **1** ★ | Gestión de contexto: un presupuestador real, `params.contextSize` pasado a `EngineConfig.maxNumTokens` y recuperación del desbordamiento (recortar o resumir y reintentar) | Hoy un chat largo queda roto para siempre: reintentar reenvía el mismo historial (`ChatViewModel.kt:1035`, `buildHistoryMessages`). Las 4 líneas lo señalan | M | `n_ctx` y tokenizador exactos (línea b). Hacerlo junto con #30 |
| **2** ★ | Supervivencia en segundo plano: no descargar el motor durante una generación, un foreground service corto, notificación al terminar y guardar el borrador de forma incremental | `EngineManager.kt:380` trata `TRIM_BACKGROUND` como crítico y contradice su propio KDoc. Si el proceso muere, se pierde toda la respuesta | M | Ninguna. Es la base de #16 |
| **5** ★ | Protección al cargar: comprobar que el modelo cabe antes de descargarlo o cargarlo, y modo seguro después de un crash nativo | Los crashes y las cargas fallidas son el mayor grupo de quejas (31 a 39 títulos de cada 400 issues por repo) | M | Datos de #19 para calibrar |
| 7 | Regenerar, editar y reenviar, y variantes | Lo respaldan 3 líneas. Los modelos pequeños necesitan un segundo intento más que los grandes | M | #30 (toca ChatViewModel) |
| 32 | «Reintentar con otro modelo» | Es la versión barata de comparar modelos. Hacerlo en paralelo no es viable con 2 GB | S sobre #7 | #7 |
| 11 | Exportar a MD o JSON y copia de seguridad cifrada, sin claves API | Con SQLCipher y `allowBackup=false`, quien cambia de teléfono lo pierde todo | M | Ninguna |
| 15 | Rendimiento en gama baja: Markdown incremental fuera del hilo principal, baseline profile real (módulo `:baselineprofile`) y Keystore y KDF fuera del arranque (clave en bruto y `PRAGMA rekey`) | Hoy se reparsea todo cada 50 ms, O(n²), en equipos que ya van por debajo de 10 tok/s | M ×3 | Migración de la clave con riesgo medio |
| 16 | Servidor local compatible con OpenAI (LAN, token, foreground service) | Es la identidad de «LM Studio para móvil». Es la petición más votada en PocketPal y Gallery, y OlliteRT demuestra que funciona con LiteRT-LM | L | **#2** (servicio), #1 |
| 17 | RAG en el dispositivo (EmbeddingGemma, vectores en SQLCipher) | Hace útiles los modelos de 1 a 4B con documentos largos. EmbeddingGemma ya figura como «próximamente» | L | #1, **línea (a)** para el embedder |
| 18 | GPU o NPU fiable: volver a CPU automáticamente, recordar el resultado por equipo y mostrar el acelerador | Gallery usa el mismo motor y tiene 42 títulos y 127 comentarios sobre fallos de backend: Warped tendrá los mismos | M/L | Línea (b) si se añade OpenCL o Hexagon |
| 19 | Diagnóstico local opcional (ring buffer, `ApplicationExitInfo`, informe por ACTION_SEND) | Da datos reales sobre los cierres por poca memoria para afinar #2 y #5. Sin servicios externos | M | Ninguna |
| 14 | Atención a temperatura y batería (ThermalMonitor, bajar el ritmo) | Ningún competidor lo hace, así que es diferenciador y barato | M | Ninguna |
| 22 | Gestor de almacenamiento: disco por modelo y cargar en el sitio sin copiar | ChatterUI y Off Grid lo tienen | M | **Líneas (a) y (b)** |
| 23 | Accesibilidad: zonas táctiles de 48 dp, `heightIn`, anuncio al terminar la respuesta, TalkBack | Hoy hay zonas de 20, 32 y 40 dp, y la fuente al 200 % recorta texto | M | Ninguna |
| 20, 25 | Personas (importar y exportar Card v2) y STT offline (Whisper o Gemma audio) | Segundo nivel de prioridad, con demanda real en ChatterUI, PocketPal y Off Grid | M, M/L | #25: **líneas (a) y (b)** |
| 29, 30 | CI con androidTest en un dispositivo gestionado, y dividir ChatViewModel (TurnOrchestrator y otros) | No aportan valor directo al usuario, pero cada arreglo de #1, #2 y #7 cae en esas 4216 líneas | L | Planificarlo **dentro de** #1 y #2, no aparte |

### Después: moonshots

| # | Qué es | Por qué importa | Esfuerzo | Dependencias |
|---|---|---|---|---|
| 26 | Cliente MCP (Streamable HTTP) y herramientas offline | Gallery ya lo ofrece, pero pocos usuarios móviles tienen servidores MCP | L | Después de #16 |
| 27 | Modo solo remoto para 32 bits y Android Go | Es coherente con el objetivo de 2 GB, que hoy los deja fuera | L, riesgo alto | La inferencia local en 32 bits depende de la **línea (b)** (llama.cpp armeabi-v7a) |
| — | Modelos de catálogo «próximamente» (Whisper, Kokoro, OCR) | Abren capacidades nuevas | L–XL | **Líneas (a) y (b)** y el motor. La generación de imágenes queda sin prioridad |
| 28 | Layouts adaptativos para tablets y plegables | Bajo impacto en el público objetivo | M | Ninguna |

**Orden sugerido:** sprint 1 con #6, #4, #13, #8 y #3. Sprint 2 con #9, #12, #10 y #21. Después, el bloque estrella #1, #2 y #5 junto con #30, y luego #7, #11, #15 y #16.

---

## 4. Riesgos y qué NO hacer

**Riesgos**
- **Tocar ChatViewModel (4216 líneas) sin tests.** Cada arreglo del bloque estrella puede romper otra cosa. Conviene extraer colaboradores a medida que se avanza y meter androidTest en CI.
- **Migrar la clave de SQLCipher (#15).** Si `PRAGMA rekey` sale mal, se pierde el historial. Hace falta una migración probada con un plan de vuelta atrás, y es mejor hacerla después de tener la copia de seguridad (#11).
- **GPU y NPU (#18).** La evidencia viene de apps parecidas, no de Warped. Hay que medirlo con #19 antes de invertir.
- **Foreground service (#2 y #16).** Las políticas de Play para `foregroundServiceType` son estrictas: hay que justificar el tipo de servicio y mantenerlo corto.
- **Servidor en la LAN (#16).** Abre superficie de ataque. Debe ir con token obligatorio, solo LAN por defecto y apagado de inicio.

**Qué NO hacer**
- No rehacer lo que ya existe: el interruptor de razonamiento, la pausa de descargas y la importación por SAF ya están hechos. El problema de la importación es que no se puede llegar a ella.
- No construir la rejilla de búsqueda de imágenes (DuckDuckGo `includeImages`). Depende de scraping no oficial: es mejor quitarla del README.
- No usar TTS neuronal (Kokoro o Piper) por defecto: es un segundo modelo en RAM en teléfonos de 2 GB.
- No usar ACRA ni telemetría con un endpoint externo, porque contradice la privacidad y el modo offline. Lo correcto es un informe local que el usuario comparte a mano (#19).
- No añadir sincronización en la nube ni mesh sync, porque contradice una restricción del proyecto.
- No comparar modelos en paralelo, porque es imposible con 2 GB.
- No hacer lorebooks, chat grupal, structured output ni plugin de Tasker por ahora: hay poca evidencia y mucho esfuerzo.
- No traducir con la comunidad (Weblate o Crowdin) antes de #13, porque los strings ni siquiera están en `strings.xml`.
- No duplicar el selector de cuantización, la cuantización de la KV cache ni OpenCL o Hexagon: eso pertenece a las líneas (a) y (b).
- Corregir de paso la desactualización de la documentación (el README dice 2.4.0 y el roadmap va por v3.1; MILESTONES describe Agent Skills que ya no existen), sin convertirlo en un proyecto.

---

## 5. Métricas de éxito

| Métrica | Objetivo | Cómo medirla | Ítems |
|---|---|---|---|
| Conversaciones que quedan inutilizables por desbordar el contexto | 0 % (hoy cualquier chat largo) | Prueba de 50 turnos en un equipo de 2 GB más la cuenta de «Chat error» genéricos en #19 | #1 |
| Respuestas cortadas al cambiar de app | 0 en una prueba de 20 cambios a mitad de respuesta | Prueba manual o automatizada más `ApplicationExitInfo` | #2 |
| Texto parcial que sobrevive a matar el proceso | 100 % de lo ya generado | Prueba de matar el proceso con `adb` | #2 |
| Sesiones sin crash nativo | 99,5 % o más, con modo seguro activo tras un crash | Diagnóstico local (#19) y Play Vitals | #5, #18 |
| Proveedores remotos que funcionan de punta a punta | 5 de 5 (hoy 1 de 5) | Tests de contrato en CI | #3, #29 |
| Pantallas anunciadas que son alcanzables | 100 % (hoy faltan 4) | Prueba de navegación | #4 |
| tok/s y TTFT visibles en turnos locales | 100 % de los turnos | Prueba de UI | #8 |
| Fluidez del streaming en gama baja | Ningún frame por encima de 50 ms mientras se transmite una respuesta de 2.000 tokens | Macrobenchmark con FrameTimingMetric | #15 |
| Arranque en frío en un equipo de 2 GB | −30 % frente a la referencia actual | Macrobenchmark con StartupTimingMetric y baseline profile | #15 |
| Strings sin localizar | 0 (hoy unos 40) | Lint con HardcodedText y revisión de errores | #13 |
| Adopción de funciones | Más del 20 % de usuarios activos usan TTS, compartir o búsqueda al mes | Contadores locales opcionales, nunca enviados sin permiso | #9, #10, #12 |
| Valoración y reseñas | Menos del 10 % de reseñas que mencionan crash o contexto | Revisión manual de Play (no hubo acceso automático) | Bloque estrella |

Rutas clave citadas: `app/src/main/java/com/warped/data/repository/ChatRepositoryImpl.kt`, `.../data/remote/provider/ProviderRouter.kt`, `EngineManager.kt`, `LiteRTLmEngine.kt`, `.../ui/chat/ChatViewModel.kt`, `.../ui/navigation/NavGraph.kt`, `.../ui/endpoints/components/EndpointForm.kt`, `.../ui/models/ModelsScreen.kt`, `.../data/grounding/DuckDuckGoSearchRepository.kt`.