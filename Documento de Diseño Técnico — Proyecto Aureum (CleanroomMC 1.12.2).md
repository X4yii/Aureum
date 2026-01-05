# **Documento de Diseño Técnico — Proyecto Aureum (CleanroomMC 1.12.2)**

# **1. Resumen Ejecutivo y Entorno Real CleanroomMC**

## **1.1 Identificación del Proyecto**

* **Nombre en Clave:** Aureum Core Renderer
* **Plataforma y Stack Target:** CleanroomMC 1.12.2 ejecutado sobre Java 25+, backend gráfico LWJGL 3 + SDL 3 (`LWJGLY`), cargador de clases `Foundation` (reemplazo moderno de LaunchWrapper), `ImagineBreaker`, `CleanroomGradle`, motor de mixins `CleanMix` / `MixinBooter 12+` (registro mediante atributo de Manifest `MixinConnector`, interfaz `IMixinConnector` y `ModDiscoverer.isModPresent()`, omitiendo sistemas obsoletos como `IEarlyMixinLoader` / `ILateMixinLoader`) y `MixinExtras` integrado.
* **Ecosistema y Coexistencia Proactiva:** Integración y coexistencia preventiva con `Kirino Engine` (módulo de renderizado en desarrollo de CleanroomMC), `Fugue` (parches de compatibilidad Forge), `VintageFix` (memoria), `Alfheim` (iluminación) y aprovechamiento nativo de la `Caching API` de Cleanroom.
* **Naturaleza del Software:** Mod exclusivo de cliente (**Strict Client-Side Only**) enfocado en rendimiento gráfico puro. No incluye pipeline de shaderpacks externos (tipo Iris/OptiFine Shaders). Expone interfaces SPI de costo cero para que un futuro mod de servidor o extensiones de terceros puedan acoplarse opcionalmente sin rigidez ni dependencias de red en el núcleo.

## **1.2 Propuesta de Valor**

Aureum aborda el cuello de botella fundamental de Minecraft 1.12.2: una arquitectura de renderizado diseñada en la era de OpenGL 1.1 / 2.1 que satura el hilo principal (`Client Thread`) con miles de llamadas de dibujado individuales, sube datos redundantes a VRAM y penaliza la latencia por fotograma (*frametime* P95/P99).

El proyecto reemplaza el pipeline de renderizado de 1.12.2 por un backend moderno multi-hilo diseñado **GL 4.5-First** (Multi-Draw Indirect, Persistent Mapped Buffers, Render Regions y gestión off-heap sobre la Foreign Function & Memory API de Java 25+), preparado arquitectónicamente tras una interfaz `ChunkRenderBackend` para incorporar progresivamente backends de OpenGL antiguo (GL 3.3 / 4.3) mediante pruebas comunitarias.

Además, Aureum reimplementa de forma limpia e independiente las características cosméticas clave históricamente provistas por OptiFine (CTM, Better Grass/Snow, Smart Animations, Luces Dinámicas en GPU, CEM y Custom Sky) manteniendo compatibilidad binaria y en tiempo de ejecución con el ecosistema de mods de Forge 1.12.2.

---

# **2. Estrategia de Hardware, Memoria Off-Heap y Perfiles Adaptativos**

## **2.1 Detección Dinámica de Hardware y Gestión Off-Heap (`HardwareDetector` & `OffHeapArenaManager`)**

Al inicializar el contexto gráfico sobre LWJGL 3 / SDL 3, `HardwareDetector` inspecciona la topología del sistema: núcleos físicos/lógicos de CPU, memoria del sistema, proveedor/driver de GPU y extensiones críticas de OpenGL (`GL_ARB_buffer_storage`, `GL_ARB_multi_draw_indirect`, `GL_ARB_shader_draw_parameters`, `GL_ARB_direct_state_access`).

* **OpenGL Compatibility Profile (Obligatorio):** Aureum opera sobre contextos **OpenGL Compatibility Profile** (no Core Profile). Minecraft 1.12.2 y la gran mayoría de mods legacy ejecutan llamadas directas al pipeline fijo (`GL11`, `GlStateManager`, `GL_QUADS`). El Compatibility Profile permite que el núcleo de Aureum ejecute OpenGL 4.5 moderno mientras preserva el 100% de compatibilidad para rutas de *fallback* de mods de terceros.
* **Llamadas Directas a LWJGL 3:** En las rutas críticas (*hot paths*), Aureum invoca directamente bindings nativos de LWJGL 3 (`org.lwjgl.opengl.GL45` y variantes `ngl*` por dirección de memoria `long`), evitando el overhead de traducción del shim `LWJGLY`.
* **Memoria Off-Heap sin Safepoint Spikes:** Para evitar pausas de GC y *safepoints* globales de la JVM, Aureum utiliza un **Slab / Ring Allocator propio** respaldado por una `Arena` persistente de larga vida (o memoria nativa gestionada vía `MemorySegment` / `MemoryUtil`), evitando crear y cerrar instancias de `Arena.ofShared()` por cada chunk compilado.

## **2.2 Estrategia Progresiva de Backends OpenGL**

1. **Prioridad Inicial — OpenGL Moderno (`GL45MDIBackend`):** Objetivo principal de desarrollo. Requiere GL 4.5 Compatibility (o GL 4.3+ con `ARB_buffer_storage`, `ARB_multi_draw_indirect` y `ARB_shader_draw_parameters`).
2. **Expansión Comunitaria — OpenGL Legacy (`GL33VBOBackend`):** Implementado posteriormente tras la misma interfaz `ChunkRenderBackend`, utilizando VAO/VBO indexados con *buffer orphaning* y `glMultiDrawElements`, afinado con telemetría real de drivers antiguos (Intel HD legacy, AMD/NVIDIA antiguos, Mesa Linux).

## **2.3 Perfiles Adaptativos**

Todos los perfiles comparten el mismo **formato de vértices compacto y alineado de 20 bytes**, eliminando la duplicación de shaders y codificadores. Los perfiles ajustan concurrencia, presupuesto de VRAM, presupuesto de luces dinámicas y agresividad de culling:

| Perfil | Hardware Objetivo | Hilos de Meshing | Presupuesto VRAM / Regiones | Luces Dinámicas (UBO) | Culling y Animaciones |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Ultra-Lite** *(con backend legacy o iGPU)* | iGPUs antiguas / 2–4 Cores / 2–4 GB RAM | `1–2` hilos (prioridad baja) | Pool compacto (~256–512 MB VRAM) | Desactivado o hasta 16 fuentes en **Vertex Shader** | Graph + Frustum + Facing Culling, Smart Animations activo, decaimiento agresivo de partículas bajo umbral FPS. |
| **Balanced** | GPUs de entrada / iGPU moderna (Vega, Iris Xe) / 4–6 Cores | `max(2, Cores - 2)` | Pool medio (~1–2 GB VRAM) | Hasta 32 fuentes en **Vertex Shader** | Graph + Frustum + Facing Culling, Smart Animations activo, Dynamic Lights balanceado. |
| **High-Throughput** | GPUs dedicadas modernas (GTX/RTX, RX) / 8+ Cores | `max(2, Cores - 1)` | Pool amplio (2–4+ GB VRAM) | Hasta 64 fuentes (**Vertex** o **Fragment** configurable) | Culling completo, Render Regions amplias, Smart Animations continuo. |

---

# **3. Arquitectura del Motor Gráfico (Aureum Render Engine)**

Aureum reemplaza el renderizado legado de Minecraft 1.12.2 mediante 4 capas claramente desacopladas, con un único formato de vértices y control estricto del estado OpenGL.

```
[Mundo / Bloques / Entidades / TESR]
                  │
                  ▼
┌──────────────────────────────────────────────────────────┐
│ Capa 1: Frontend, WorldSlice & Compatibilidad ASM/Mods   │
│ - Snapshot inmutable 18x18x18 en Client Thread           │
│ - Captura rápida + CompatibilityFallback + Bridge Stubs  │
└─────────────────────────┬────────────────────────────────┘
                          │
                          ▼
┌──────────────────────────────────────────────────────────┐
│ Capa 2: Compilador de Mallas Asíncrono (RenderWorkerPool)│
│ - Empaquetado único de 20 Bytes alineado (rango [-8,24]) │
│ - 7 Facing-Buckets (N/S/E/W/U/D/Unassigned)              │
│ - Translucent Index-Only Sorting sin reescribir VBOs     │
└─────────────────────────┬────────────────────────────────┘
                          │
                          ▼
┌──────────────────────────────────────────────────────────┐
│ Capa 3: Backend OpenGL Modular (ChunkRenderBackend)      │
│ - GLStateTracker (aislamiento de estado con mods)        │
│ - GL45MDIBackend: Regions 8x4x8, Shared IBO, Ring+Fence, │
│   glMultiDrawElementsIndirect + SSBO + Shader Interno    │
│ - (Post-MVP) GL33VBOBackend para hardware legacy         │
└─────────────────────────┬────────────────────────────────┘
                          │
                          ▼
┌──────────────────────────────────────────────────────────┐
│ Capa 4: Batching Inmediato (Font, HUD, Entities, FastTESR│
│ - Agrupación por textura y estado en streaming buffer    │
│ - Sin inyección insegura de TESR arbitrarios en chunks   │
└──────────────────────────────────────────────────────────┘
```

## **3.1 Capa 1: Frontend, `WorldSlice` y Puente de Compatibilidad**

* **`WorldSlice` Inmutable (Thread-Safety Real):** Antes de despachar la compilación de una sección $16\times 16\times 16$ a un hilo secundario, el `Client Thread` captura un snapshot inmutable de $18\times 18\times 18$ (estados de bloque, biomas, luz de bloque/cielo y referencias seguras). Esto evita `ConcurrentModificationException` al descargarse chunks o mutar `TileEntity`s.
* **Preservación de Firmas (`ForgeBridgeStubs`):** Mantiene intactos los métodos puente con firmas exactas de Forge 1.12.2 para evitar `NoSuchMethodError` al coexistir con `Fugue` o transformadores ASM clásicos (Chisel, Thaumcraft, Tinkers' Construct, Thermal).
* **Modo de Captura Dual:**
  * *Ruta Rápida:* `BlockModelRenderer` escribe quads estándar directamente al `QuadEncoder` off-heap.
  * *Ruta de Fallback (`CompatibilityFallback`):* Bloques con `IBakedModel` dinámicos que consultan `TileEntity` de forma insegura o emiten llamadas directas a `BufferBuilder`/OpenGL se aíslan y capturan en el hilo principal sin detener ni degradar el resto del pipeline.

## **3.2 Capa 2: Compilador de Mallas Asíncrono, Formato 20B y Translucidez**

* **Formato Único de Vértices de 20 Bytes (Alineado a 4 Bytes):**
  * `0..5` (6 bytes): **Position** — `3x uint16` cuantizados sobre el rango **`[-8.0, 24.0]`** (32 unidades escaladas a `0..65535`, precisión `1/2048` de bloque). Este margen evita desbordamientos (*overflow/underflow*) en modelos de mods o bloques vanilla que sobresalen del rango `[0, 16]`.
  * `6..7` (2 bytes): **Lightmap UV** — `2x uint8` normalizados (`0..255`), preservando el *Smooth Lighting* interpolado sin pérdida de suavidad.
  * `8..11` (4 bytes): **Color** — `uint32` (RGBA8888 empaquetado, alineado a 4 bytes).
  * `12..15` (4 bytes): **Texture UV** — `2x uint16` normalizados en el atlas de texturas.
  * `16..19` (4 bytes): **Normal & Flags** — `3x int8` (normal empaquetada) + `1x uint8` (flags de material, AO y metadatos).
* **7 Facing-Buckets por Sección:** Cada sección clasifica sus quads en 7 rangos contiguos (`NORTH`, `SOUTH`, `EAST`, `WEST`, `UP`, `DOWN`, `UNASSIGNED`). Durante el renderizado, el CPU compara la cámara contra el AABB de la sección y omite directamente los comandos de las caras traseras, reduciendo vértices procesados en GPU hasta un 40–50%.
* **Translucent Index-Only Sorting:** La geometría translúcida (agua, cristal tintado, hielo) se separa y se ordena asíncronamente por distancia al centroide modificando únicamente su **buffer de índices**, sin reescribir ni reasignar los datos de vértices en VRAM.

## **3.3 Capa 3: Backend OpenGL 4.5 MDI y `GLStateTracker`**

* **`ChunkRenderBackend` (Interfaz Desacoplada):** Toda la interacción con GPU pasa por esta abstracción para soportar `GL45MDIBackend` desde el día 1 y permitir futuros backends (`GL33VBOBackend`) sin alterar las capas superiores.
* **`GL45MDIBackend` (Pipeline Principal):**
  * **Render Regions ($8\times 4\times 8$ secciones):** Agrupa secciones contiguas en allocators de VRAM por región para reducir fragmentación y cambios de buffer.
  * **Static Shared Index Buffer:** Un único IBO global precalculado (`0, 1, 2, 2, 3, 0...`) compartido por toda la geometría de quads opacos, ahorrando ~33% de ancho de banda y memoria de índices.
  * **Persistent Mapped Ring Buffer + `glFenceSync`:** Los comandos de dibujado y metadatos se escriben en un ring buffer triple mapeado persistentemente (`GL_MAP_PERSISTENT_BIT | GL_MAP_COHERENT_BIT`), sincronizado explícitamente con fences por fotograma en vuelo para eliminar *data races* entre CPU y GPU.
  * **Multi-Draw Indirect Real (`glMultiDrawElementsIndirect`):** Usa `GL_DRAW_INDIRECT_BUFFER` junto con `GL_ARB_shader_draw_parameters` (`gl_BaseInstance` / `gl_DrawID`) leyendo el offset de cada sección desde un **SSBO**. Permite dibujar una región o capa completa en una sola llamada de dibujado.
  * **Shader Interno Mínimo:** Programa GLSL interno dedicado únicamente a decodificar el formato de 20B, aplicar niebla, lightmap y luces dinámicas (UBO). Sin soporte de shaderpacks externos.
* **`GLStateTracker`:** Guarda y restaura limpiamente VAO, VBO, IBO, Program y FBO en las fronteras de cada pasada de Aureum, evitando corrupción visual cuando mods como Botania, Astral Sorcery o Thaumcraft vinculan sus propios shaders o framebuffers.

## **3.4 Capa 4: Pipeline de Renderizado Inmediato (Immediate Batching)**

Inspirado en `ImmediatelyFast`, optimiza los cuellos de botella de CPU en bases cargadas y menús:

* **Optimización de Texto y HUD (`FontRenderer`):** Agrupa glifos y primitivas de interfaz en un buffer persistente en streaming para reducir drásticamente las llamadas individuales (especialmente notorio en JEI e inventarios).
* **Batching de Entidades (`EntityBatchRenderer`):** Agrupa llamadas de `RenderLivingBase` e ítems caídos por textura y estado de material.
* **Batching de `FastTESR` y Culling de `TESR`:** Agrupa `FastTESR` por `ResourceLocation` de textura y aplica frustum/distance culling agresivo a `TileEntitySpecialRenderer` clásicos. **No inyecta TESR arbitrarios dentro de los VBOs de chunks** para evitar romper animaciones dependientes de `partialTicks` o texturas externas al Block Atlas.

---

# **4. Subsistemas de Optimización del Cliente**

## **4.1 Sistema de Culling Multicapa (`Aureum Culling`)**

* **Graph Visibility Culling (BFS de Secciones):** Recorrido espacial desde la sección de la cámara a través de caras visibles (evolución del `VisGraph`), descartando secciones subterráneas u ocultas antes de evaluar geometría.
* **Frustum Culling (JIT C2 Auto-Vectorizado):** Evaluación AABB contra planos de cámara con matemática escalar limpia que el compilador JIT C2 de Java 25 auto-vectoriza nativamente, **sin depender del módulo incubator `jdk.incubator.vector`** (evitando crashes si el launcher no añade `--add-modules`).
* **Block-Face & Facing-Bucket Culling:** Oclusión de caras interiores entre bloques opacos en tiempo de meshing + descarte por bitmask de orientación en tiempo de dibujado.
* **Occlusion Culling de Entidades/TESR (Opcional / Post-MVP):** Módulo opcional acotado (con caché por ticks) activable en megabases densas.

## **4.2 Memoria, Partículas y Dynamic FPS (`Aureum Client Core`)**

* **Coexistencia en Memoria e Iluminación:** Aureum coexiste con `VintageFix` (deduplicación de `BlockState`/`BakedQuad`) y `Alfheim` (propagación de luz síncrona). Se descarta la mutación asíncrona de arrays de luz en caliente (riesgo de *data races* en 1.12.2) y el reemplazo del subsistema de audio (riesgo de romper mods de sonido).
* **Gestión Inteligente de Partículas:** Frustum Culling de partículas y decaimiento dinámico configurable si el *frametime* supera el objetivo del perfil.
* **Dynamic FPS Configurable:** Control granular en `AureumConfig` para limitar FPS cuando la ventana pierde foco (`unfocusedMaxFps`, por defecto `15`, `0` = desactivado) o se minimiza (`minimizedMaxFps`, por defecto `5`), con opción independiente para pausar animaciones de texturas en segundo plano sin comprometer el *keep-alive* de red en servidores.

---

# **5. Reimplementación de Características Cosméticas de OptiFine**

Aureum lee directamente las estructuras estándar de resource packs en `assets/minecraft/optifine/` y `mcpatcher/`, manteniendo el foco en cero sobrecarga innecesaria:

* **Smart Animations:** Rastrea los sprites animados visibles en las secciones dentro del frustum y únicamente sube (`glTexSubImage2D`) los fotogramas presentes en pantalla. En modpacks con >200 mods esto elimina bloqueos masivos de GPU cada tick.
* **Connected Textures (CTM) y Better Grass / Better Snow:** Evaluados **una sola vez durante el meshing del chunk** en hilos secundarios (con soporte de caché en disco vía `Caching API` de Cleanroom para reglas/metadatos). Cero costo por fotograma en runtime.
* **Luces Dinámicas en GPU (UBO):** Uniform Buffer Object con 16–64 fuentes activas evaluadas en el shader interno de Aureum (modo **Vertex** por defecto para máximo rendimiento; modo **Fragment** opcional). Cero recompilaciones de chunks y cero paquetes al servidor.
* **Custom Sky, Colormaps y Control de Niebla:** Capas celestes interpoladas por hora/clima/bioma con culling automático bajo tierra.
* **Custom Entity Models (CEM) y Random Entities:** Parser nativo para `.jem`, `.jpm` y `.properties` con caché de variantes por entidad/bioma.

---

# **6. Compatibilidad, Reglas de Mixin, Telemetría y Extensibilidad**

## **6.1 Política de Conflictos y Coexistencia (`AureumMixinConnector`)**

Mediante `IMixinConnector` y `ModDiscoverer.isModPresent()`, Aureum gestiona únicamente sus propios mixins y alertas tempranas:

| Mod Detectado | Naturaleza | Acción de Aureum |
| :--- | :--- | :--- |
| **OptiFine** | Modificación invasiva de bytecode base y duplicación total de renderer. | **Incompatibilidad Dura.** Detiene la carga con pantalla/log claro pidiendo retirar OptiFine. |
| **Celeritas / Nothirium / Vintagium** | Reemplazo superpuesto del pipeline de `RenderChunk` y buffers GL. | **Incompatibilidad Dura.** Aviso claro al usuario para elegir un solo motor de renderizado. |
| **Kirino Engine (`module/kirino`)** | Runtime gráfico interno en desarrollo de CleanroomMC. | **Coexistencia.** Detecta el módulo y desactiva parches solapados de Aureum. |
| **VintageFix / Alfheim** | Optimizaciones de memoria y motor de luz respectivamente. | **Coexistencia Total.** Aureum no duplica ni interfiere con sus subsistemas. |

## **6.2 Reglas de Higiene de Mixins**

* **Prohibición de `@Overwrite`:** Prohibido salvo justificación arquitectónica explícita documentada.
* **Inyecciones Precisas:** Uso estricto de `@Inject`, `@Redirect` acotado, `@ModifyVariable` y `MixinExtras` (`@WrapOperation`, `@ModifyExpressionValue`) con puntos de anclaje inequívocos.
* **Cancelación Limpia:** Verificar el estado interno de Aureum y *feature flags* antes de cancelar el método original (`cancellable = true`).

## **6.3 Telemetría y Diagnóstico (`Flare` & `AureumF3Overlay`)**

* **Integración con `Flare`:** Puntos de instrumentación de bajo costo para perfilar tiempos de `WorldSlice`, meshing por hilo, subida VRAM y pasadas GL.
* **Overlay Técnico F3:** Backend GL activo, número de *draw calls*, regiones/secciones visibles vs descartadas, uso de VRAM off-heap, velocidad de compilación (chunks/s), *frametime* P95/P99 y contador de bloques en `CompatibilityFallback`.

## **6.4 Extensibilidad Desacoplada para un Futuro Mod de Servidor (`com.aureum.api.spi`)**

Aureum **no incluye código de red ni asume un protocolo de servidor**, pero mantiene sus subsistemas desacoplados mediante interfaces SPI ligeras (con implementaciones *no-op* por defecto que el JIT elimina a costo cero):

* `IOcclusionHintProvider`: Permite inyectar hints externos de visibilidad/secciones vacías en el culler.
* `IEntityRenderBudgetProvider`: Permite marcar entidades o TileEntities en reposo para reducir su frecuencia de renderizado.
* `IRenderExtension`: Hooks seguros para mods de terceros que deseen integrarse con el pipeline de Aureum.

---

# **7. Arquitectura de Paquetes**

```
com.aureum
├── AureumMod.java
├── api
│   ├── IRenderExtension.java
│   └── spi
│       ├── AureumSpiRegistry.java
│       ├── IEntityRenderBudgetProvider.java
│       └── IOcclusionHintProvider.java
├── compat
│   └── asm
│       └── ForgeBridgeStubs.java
├── config
│   ├── AureumConfig.java
│   ├── HardwareDetector.java
│   └── ProfileManager.java
├── core
│   ├── AureumClientCore.java
│   ├── DynamicFpsController.java
│   ├── memory
│   │   └── OffHeapArenaManager.java
│   └── particle
│       └── ParticleCullingManager.java
├── debug
│   └── AureumF3Overlay.java
├── engine
│   ├── backend
│   │   ├── ChunkRenderBackend.java
│   │   ├── GLStateTracker.java
│   │   ├── gl45
│   │   │   ├── GL45MDIBackend.java
│   │   │   ├── PersistentRingBuffer.java
│   │   │   ├── RenderRegion.java
│   │   │   ├── SharedIndexBuffer.java
│   │   │   └── ChunkShaderProgram.java
│   │   └── gl33                          // Post-MVP (Testing Comunitario)
│   │       └── GL33VBOBackend.java
│   ├── culling
│   │   ├── FrustumCuller.java
│   │   └── GraphVisibilityCuller.java
│   ├── meshing
│   │   ├── ChunkMeshingPipeline.java
│   │   ├── FacingBucket.java
│   │   ├── QuadEncoder.java
│   │   ├── TranslucentIndexSorter.java
│   │   ├── VertexFormat20B.java
│   │   └── WorldSlice.java
│   └── pipeline
│       ├── CompatibilityFallback.java
│       ├── EntityBatchRenderer.java
│       ├── FastTesrBatcher.java
│       └── ImmediateBufferBuilder.java
├── features
│   ├── animations
│   │   └── SmartAnimationTracker.java
│   ├── ctm
│   │   ├── CTMEvaluator.java
│   │   └── CTMParser.java
│   ├── customsky
│   │   └── CustomSkyRenderer.java
│   ├── dynamiclights
│   │   ├── DynamicLightManager.java
│   │   └── UniformLightBuffer.java
│   └── entitymodels
│       ├── CEMParser.java
│       └── CustomEntityModel.java
├── gui
│   ├── AureumOptionsScreen.java
│   └── components
│       ├── OptionSlider.java
│       └── ProfileSelectorWidget.java
└── mixin
    ├── AureumMixinConnector.java
    ├── AureumMixinPlugin.java
    ├── client
    │   ├── MixinMinecraft.java
    │   ├── MixinRenderGlobal.java
    │   └── MixinWorldClient.java
    ├── compatibility
    │   └── MixinBufferBuilder.java
    ├── gui
    │   └── MixinFontRenderer.java
    └── optifine
        ├── MixinBlockModelRenderer.java
        └── MixinParticleManager.java
```

---

# **8. Hoja de Ruta de Desarrollo por Fases**

| Fase | Enfoque | Entregables Clave | Criterio de Aceptación |
| :--- | :--- | :--- | :--- |
| **Fase 0** | Setup CleanroomMC y Diagnóstico | • Proyecto `CleanroomGradle` + Java 25.<br>• `AureumMixinConnector` (`IMixinConnector` + `ModDiscoverer`).<br>• `HardwareDetector`, `AureumConfig` (feature flags + Dynamic FPS) y `AureumF3Overlay`. | Arranque limpio en CleanroomMC 1.12.2, F3 muestra capacidades GL 4.5 reales y 0 errores de mixin. |
| **Fase 1** | Cimientos Off-Heap, Estado GL y `WorldSlice` | • `OffHeapArenaManager` (slab/ring persistente).<br>• `GLStateTracker` + interfaz `ChunkRenderBackend`.<br>• `WorldSlice` 18×18×18 inmutable + `com.aureum.api.spi`. | Tests unitarios sin fugas ni safepoint spikes; `WorldSlice` seguro bajo carga sin alterar aún el render vanilla. |
| **Fase 2** | Motor de Chunks GL 4.5 MDI (MVP) | • `QuadEncoder` (20B alineado, `[-8, 24]`, 7 Facing-Buckets).<br>• `ChunkMeshingPipeline` + `CompatibilityFallback`.<br>• `GL45MDIBackend` (Regions 8×4×8, Shared IBO, Persistent Ring + `glFenceSync`, `glMultiDrawElementsIndirect` + SSBO).<br>• Graph/Frustum/Facing Culling + Translucent Index Sorting. | Mundo vanilla + mods canarios renderizados en GL 4.5 MDI con mejora drástica en FPS y frametime P99 sin glitches. |
| **Fase 3** | Batching Inmediato, Smart Animations y Dynamic Lights | • `FontRenderer`, HUD, `EntityBatchRenderer`, `FastTesrBatcher`.<br>• `SmartAnimationTracker` (UV culling).<br>• Dynamic Lights UBO + `DynamicFpsController` configurable. | Mejora medible en bases cargadas/JEI y 0 recompilaciones de chunks con luces dinámicas. |
| **Fase 4** | Suite Cosmética OptiFine y GUI | • CTM / Better Grass & Snow en compilación.<br>• Custom Sky, Colormaps, CEM / Random Entities.<br>• `AureumOptionsScreen` + pruebas en modpacks >250 mods. | Paridad cosmética con resource packs OptiFine y estabilidad en sesiones prolongadas (>4 horas). |
| **Fase 5** | Backends Legacy (Comunidad) | • `GL33VBOBackend` sobre `ChunkRenderBackend`.<br>• Builds beta comunitarias en iGPUs/drivers antiguos. | Paridad visual en OpenGL 3.3/4.0+ con perfiles Ultra-Lite afinados con telemetría real. |
