# Aureum

**Aureum** is a modern, OpenGL 4.5-first client-side render engine for **CleanroomMC 1.12.2 (Java 25)**.

> **Alpha Status (`alpha-1.3`)**: Aureum is in active alpha development. Configuration options and internal APIs may evolve without backwards-compatibility guarantees.

## Requirements

- **Minecraft**: `1.12.2`
- **Loader**: **CleanroomMC `0.7.16+`** (Java 25)
- **Required Dependency**: **[x4ui](https://modrinth.com/mod/x4ui) `r1.0b8`**
- **GPU**: OpenGL `4.3+` / `4.5` Compatibility Profile with Multi-Draw Indirect (MDI), SSBO, Compute Shaders, and Direct State Access (DSA)

## Features

- **GPU-Driven Chunk Renderer**: OpenGL 4.5 MDI + DSA backend, optional 2-Phase Hi-Z GPU occlusion culling, persistent staging uploads, adaptive off-heap memory arenas, multi-threaded chunk meshing, distance-scoped translucent quad sorting, and progressive circular chunk loading.
- **GPU Volumetric Dynamic Lights**: Zero-chunk-rebuild dynamic lighting (`OFF`, `FAST`, `REALTIME`), per-fragment flat lighting when Smooth Lighting is off, zero-latency player/hand sampling, and smooth liquid fade (`Disable Lights in Liquids` option).
- **Resource Pack & Visual Features**:
  - Clear Water (modern water transparency and realistic deep-ocean underwater fog)
  - Connected Textures (CTM), Emissive Textures, Fast Leaves Backdrop
  - Custom Entity Models (CEM `.jem`/`.jpm`, including FreshAnimations packs) & Random Entities
  - Custom Sky & Custom Colormaps
  - Smart Animations, Better Grass & Snow, Fast Clouds, Fast Weather, GPU Instanced Particles, Atmospheric Fog
- **UI & Quality of Life** (built on `x4ui r1.0b8`):
  - Modern searchable Video Settings screen with hardware diagnostics, dynamic recommendations, and hidden `Internals` tab (`Left CTRL`)
  - Native camera Zoom with smooth vignette, FPS Reducer (idle/unfocused/minimized throttling + audio reduction), customizable FPS HUD, and F3 engine telemetry
  - Unified compatibility screen for incompatible and redundant mods (English & Spanish)

## Mod Compatibility

### Incompatible Mods
Aureum detects incompatible renderers silently at startup (without crashing) and opens a compatibility screen in `x4ui`:
- **Kirino Engine** (built into CleanroomMC `0.7.16+` — set `B:enable=false` in `config/kirino_engine.cfg`)
- **OptiFine** & **OptiNotFine**
- **Celeritas**
- **Nothirium** & **Vintagium**
- **ShadersMod**
- **BetterFps**

### Coexistence & Native Integrations
- **Pulsar** & **Alfheim** (pluggable lighting engine integration)
- **Flare** (deep zero-mixin integration via `FlareAPI`: automatic `ExportProps` telemetry comment, 9-subsystem companion JSON snapshot on recording completion, and live F3 / Diagnostics render timings)
- **Aqua Acrobatics** (automatic Clear Water / underwater fog coexistence)
- **VintageFix**, **Universal Tweaks**, **CTM**, and **JEI / HEI**

### Replaced by Aureum (Optional Removal)
Aureum natively covers and flags redundant mods such as Zoom mods, Dynamic Lights, FPS Reducer / Dynamic FPS, FPS Display HUDs, CEM / Random Entities, Fog Control, Particle Culling, Smart Animations / TexFix, and Better Grass.

## Benchmarks (`alpha-1.3`)

Measured on **CleanroomMC `0.7.19-alpha` (Java 25)**, **Intel Core i3-1115G4 / Mesa Intel UHD Graphics (TGL GT2)** with **Flare `0.9.1`** (`Client thread` execution profiler). Aureum was tested with **`DynLights=REALTIME`**, **Clear Water**, **CTM**, and **CEM** active (raw links in [benchmarks.txt](benchmarks.txt)):

| Configuration | Client CPU (% wall) | Process CPU (1m) | `renderWorld` | `renderBlockLayer` | `renderEntities` | Heap Used | G1 Young GC | MSPT (mean / max) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **Vanilla** | 74.1% | 42.9% | 77.0% | 27.1% | 23.6% | 710 MB | 12 (every 8.1s) | 10.42 / 184 ms |
| **OptiFine** | 51.4% | 46.4% | 76.4% | 16.7% | 14.4% | 606 MB | 28 (every 5.3s) | 8.96 / 223 ms |
| **Celeritas** | 38.2% | 26.6% | 59.8% | 7.5% | 27.8% | 564 MB | 7 (every 26.6s) | 9.21 / 252 ms |
| **Aureum `alpha-1.3`** | **44.6%** | **28.1%** | **59.2%** | **11.0%** | **15.8%** | **455 MB** | **6 (every 40.4s)** | **9.03 / 152 ms** |
| **Aureum + Alfheim** | **42.6%** | 34.3% | **60.5%** | **10.0%** | **15.0%** | 593 MB | 9 (every 11.8s) | 9.50 / 272 ms |
| **Aureum + Pulsar** | **41.3%** | 37.6% | **62.3%** | **10.9%** | **13.3%** | 694 MB | 7 (every 15.6s) | 10.51 / 373 ms |

- **0 G1 Old Gen (Full GC)** pauses across all Aureum runs.
- Lower heap footprint (`455 MB`), lower MSPT spikes (`152 ms`), and nearly half the entity pass cost (`13.3%–15.8%`) compared to Celeritas (`27.8%`), while significantly outperforming Vanilla and OptiFine in both CPU usage and GC pressure.

## License

Licensed under the [MIT License](LICENSE).
