# VulkanMod Shaders

A standalone companion mod that adds shader-pack support alongside VulkanMod,
without modifying VulkanMod itself. Not a fork of VulkanMod - this Mixins into
its own classes from the outside, the same way other VulkanMod addons
(Not Enough Vulkan, Beryl, etc.) do.

Long-term goal: BSL Shaders support. See the project plan for the full phased
roadmap - this is genuinely multi-milestone work, not a weekend project.

## Current status: Phase 1a

- **Phase 0 (done, confirmed working):** injects one extra full-screen draw
  call into VulkanMod's own render loop (`DrawUtil.blitToScreen()`), using a
  brand new Vulkan graphics pipeline built from this mod's own bundled shader
  via the same `Pipeline.Builder`/`PipelineConfig` classes VulkanMod uses
  internally. Proved a custom pipeline from this mod really executes inside
  VulkanMod's frame (whole screen tinted magenta).
- **Phase 1a (current):** proves real multi-render-target (MRT) support -
  something VulkanMod's own `RenderPass`/`GraphicsPipeline`/`Framebuffer`
  classes cannot do today (confirmed by decompiling the actual installed jar:
  `RenderPass` and `GraphicsPipeline` both hardcode exactly one color
  attachment at the Vulkan struct level, and `Framebuffer.Builder` explicitly
  rejects more than one). `MultiTargetOffscreenPass` is a small, self-contained,
  parallel render pass/framebuffer/pipeline implementation (raw LWJGL Vulkan
  calls, modeled on VulkanMod's own code but generalized to N attachments) that
  renders two distinct colors to two separate attachments in a single draw
  call. `MrtCompositePipeline` then composites both back onto the screen using
  VulkanMod's existing (perfectly adequate for single-output, multi-input)
  pipeline machinery - no custom code needed for that half.

**What to expect if it works:** the left half of the screen tinted red, the
right half tinted green, both translucent over whatever VulkanMod is normally
rendering. That's proof the two attachments actually received distinct data
from one draw call - the real precondition for eventually running BSL's
G-buffer passes, which need up to ~5 simultaneous targets.

**What this does NOT yet do:** BSL compatibility, legacy-GLSL (`#version 120`)
translation, the extra per-vertex attributes (`mc_Entity`, `at_tangent`, ...)
shaderpacks expect, or a shadow pass. Those are later phases.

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
