# VulkanMod Shaders

A standalone companion mod that adds shader-pack support alongside VulkanMod,
without modifying VulkanMod itself. Not a fork of VulkanMod - this Mixins into
its own classes from the outside, the same way other VulkanMod addons
(Not Enough Vulkan, Beryl, etc.) do.

Long-term goal: BSL Shaders support. See the project plan for the full phased
roadmap - this is genuinely multi-milestone work, not a weekend project.

## Current status: Phase 3, step 1

**Risk note:** Phases 0-2 only ever added new, parallel draw calls that run
alongside VulkanMod's own rendering - nothing they did could affect normal
rendering even if something went wrong. Phase 3 touches the actual
per-vertex data VulkanMod uses to draw every block in every chunk, every
frame. A mistake here could visibly break normal terrain rendering, not
just a test overlay - which is why step 1 below is observation-only before
anything real gets built.

- **Phase 0 (done, confirmed working):** injects one extra full-screen draw
  call into VulkanMod's own render loop (`DrawUtil.blitToScreen()`), using a
  brand new Vulkan graphics pipeline built from this mod's own bundled shader
  via the same `Pipeline.Builder`/`PipelineConfig` classes VulkanMod uses
  internally. Proved a custom pipeline from this mod really executes inside
  VulkanMod's frame (whole screen tinted magenta).
- **Phase 1a (done, confirmed working):** proved real multi-render-target
  (MRT) support - something VulkanMod's own `RenderPass`/`GraphicsPipeline`/
  `Framebuffer` classes cannot do today (confirmed by decompiling the actual
  installed jar: `RenderPass` and `GraphicsPipeline` both hardcode exactly one
  color attachment at the Vulkan struct level, and `Framebuffer.Builder`
  explicitly rejects more than one). Rendered two distinct colors to two
  separate attachments in a single draw call, composited back onto the screen
  using VulkanMod's existing (perfectly adequate for single-output,
  multi-input) pipeline machinery. One real bug found along the way: the
  offscreen render pass tried to begin while VulkanMod's own main render pass
  was still open on the same command buffer (illegal nesting in Vulkan) -
  crashed inside Intel's driver natively. Fixed by suspending the main pass
  before the offscreen one and resuming it after, using VulkanMod's own
  existing suspend/resume mechanism.
- **Phase 1b (done, confirmed working):** scaled `MultiTargetOffscreenPass`
  from 2 to 5 simultaneous color attachments - BSL's documented maximum (its
  `DRAWBUFFERS` directives never ask for more than 5 targets at once, even
  though the pack uses 11 distinct persistent buffers across the whole
  frame). Confirmed: five correctly-colored vertical screen stripes.
- **Phase 2 (done):** `LegacyGlslTranslator` rewrites legacy
  OptiFine/Iris shaderpack GLSL (`#version 120`/`130`, `attribute`/`varying`,
  fixed-function built-ins like `gl_Vertex`/`gl_MultiTexCoord0`/
  `gl_ModelViewMatrix`/`gl_ProjectionMatrix`/`ftransform()`/`gl_FragData[N]`/
  `gl_FragColor`, the legacy `texture2D`/`shadow2D`/`*Lod`/`*GradARB`-family
  sampling calls, and OptiFine's convention of literally naming the main
  texture sampler `texture` - a reserved word collision in modern GLSL)
  into GLSL an actual Vulkan SPIR-V compiler accepts. Each placeholder
  attribute/uniform it introduces is only declared when the construct it
  stands in for is actually used - a shader that never touches `gl_Vertex`
  gets no unused `in` attribute, so translated output only ever declares
  the interface it actually needs.

  Batch-tested against BSL's **entire** real `world0` program set - every
  `gbuffers_*` variant, every composite/deferred/final pass, the shadow
  pass (31 files, 62 shader stages) - through splice -> preprocess ->
  translate -> `glslangValidator` -> `spirv-val`. 60/62 pass; the only 2
  failures are in the Distant Horizons integration shaders
  (`dhMaterialId` undeclared - a DH-specific variable unrelated to legacy
  GLSL translation, and DH is disabled anyway).

  Proven two ways: (1) against BSL's real `gbuffers_basic.vsh`/`.fsh` (its
  real settings/library `#include` tree resolved first, ~2000 lines) -
  verified independently through `glslangValidator --target-env vulkan1.2`
  and `spirv-val`, both passing for both shader stages - proving the syntax
  translation handles real, complex shaderpack source. (2) **In-game**, via
  a new `LegacyTestPipeline`: a small synthetic legacy-style shader (written
  for this test, not BSL's - no copyright concern) is translated at runtime
  and fed through VulkanMod's own real `Pipeline.Builder` -> `GraphicsPipeline`
  -> shaderc path, exactly like the Phase 0/1 pipelines - closing the loop
  beyond the standalone compiler check alone. Deliberately narrow: only
  exercises `varying`->`in`/`out` and `gl_FragData[N]`->named-output, using
  the no-vertex-buffer full-screen-triangle trick so there's no vertex
  attribute interface to get wrong (confirmed `CustomVertexFormat.NONE`
  declares zero pipeline vertex attributes - any shader-side `in` attribute
  here would be a real interface mismatch). The attribute/`gl_Vertex`/
  uniform-matrix rules stay proven only at the compile level for now -
  exercising those live needs real per-vertex data and UBO wiring (Phase
  3/4). BSL's own shader source was never bundled or committed - all testing
  against it happened in scratch files outside the repo, against the copy
  the user already owns.

- **Phase 3, step 1 (current):** real per-vertex shaderpack attributes
  (`mc_Entity`, `at_tangent`, `mc_midTexCoord`) need per-vertex data VulkanMod
  doesn't currently track. Before building anything, decompiled VulkanMod's
  actual terrain vertex pipeline: terrain vertices are a packed 16-byte
  struct (3x i16 position + i16 light + 2x i16 UV + i32 color, zero spare
  bytes) with no room to extend in place - any real attribute data has to
  live in a separate, parallel side buffer, not the existing one.

  Found that `TerrainBuilder.setBlockAttributes(BlockState)` already exists
  in VulkanMod's own source as a no-op, called once per block from
  `BlockRenderer` - the exact hook Iris itself uses upstream for mc_Entity's
  block-to-ID lookup. Step 1 is a minimal, purely observational Mixin into
  that hook (dedupes by block, logs the first 20 distinct blocks seen, then
  goes silent) confirming it actually fires with real data during normal
  chunk building, before any real per-vertex side-buffer work gets built
  around it. Zero behavior change to normal rendering.

**What to expect if it works:** no visual change at all (this step changes
nothing about rendering) - check the game's log for lines like
`[vulkanmod_shaders] Phase 3 proof: setBlockAttributes fired for ...` with
real block names, appearing while you walk around / load new chunks.

## Building from source

This depends on the exact VulkanMod jar you're running, placed locally (not
committed - see `.gitignore`):

```
libs/VulkanMod-0.6.7+1.21.1.jar
```

Then:

```bash
./gradlew build
```

## Install

1. Make sure VulkanMod is installed (this mod depends on it).
2. Drop the built jar from `build/libs/` into your `mods` folder.
3. Launch. The whole screen should look tinted magenta.
