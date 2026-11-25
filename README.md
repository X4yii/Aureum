# Aureum

**Aureum** is a modern, OpenGL 4.5-first client-side render engine for **CleanroomMC 1.12.2 (Java 25)**.

> **Alpha Status (`alpha-1.0`)**: Aureum is in active alpha development. Public APIs under `com.aureum.api` (`@AureumExperimentalApi`) may evolve without backwards-compatibility guarantees.

## Requirements

- **Minecraft**: `1.12.2`
- **Loader**: **CleanroomMC `0.7.X`** (Java 25)
- **Required Dependency**: **[x4ui](https://modrinth.com/mod/x4ui) `r1.0b7`**
- **GPU**: OpenGL `4.3+` / `4.5` with Multi-Draw Indirect (MDI) & Direct State Access (DSA) recommended (automatically falls back to vanilla rendering on unsupported hardware)

## Features

- **GPU-Driven Chunk Renderer**: OpenGL 4.5 MDI + DSA backend, persistent staging uploads, off-heap memory arenas, multi-threaded chunk meshing, frustum & hierarchical visibility culling.
- **GPU Volumetric Dynamic Lights**: Zero-chunk-rebuild dynamic lighting (`OFF`, `FAST`, `REALTIME`).
- **Resource Pack & Visual Features**:
  - Connected Textures (CTM)
  - Custom Entity Models (CEM `.jem`/`.jpm`, including FreshAnimations packs) & Random Entities
  - Custom Sky & Custom Colormaps
  - Smart Animations, Better Grass, Fast Clouds, Fast Weather, GPU Instanced Particles, Atmospheric Fog
- **UI & Quality of Life** (built on `x4ui r1.0b7`):
  - Modern searchable Video Settings screen with hot-reload coordination
  - Native camera Zoom, Dynamic FPS (unfocused/minimized throttling), FPS HUD, and F3 engine telemetry
  - Unified compatibility screen for incompatible and redundant mods (English & Spanish)

## Mod Compatibility

### Incompatible Mods
Aureum detects incompatible renderers silently at startup (without crashing) and opens a compatibility screen in `x4ui`:
- **Kirino Engine** (built into CleanroomMC `0.7.16+` — set `B:enable=false` in `config/kirino_engine.cfg`)
- **OptiFine** & **OptiNotFine**
- **Celeritas** / Embeddium / Sodium
- **Nothirium** & **Vintagium**
- **ShadersMod**
- **BetterFps**

### Coexistence
- **VintageFix** and **Alfheim** are supported alongside Aureum.

### Replaced by Aureum (Optional Removal)
Aureum natively covers and flags redundant mods such as Zoom mods, Dynamic Lights, FPS Reducer / Dynamic FPS, FPS Display HUDs, CEM / Random Entities, Fog Control, Particle Culling, Smart Animations / TexFix, and Better Grass.


## License

Licensed under the [MIT License](LICENSE).
