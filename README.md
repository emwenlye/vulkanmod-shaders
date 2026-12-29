# VulkanMod Shaders

A standalone companion mod that adds shader-pack support alongside VulkanMod,
without modifying VulkanMod itself. Not a fork of VulkanMod - this Mixins into
its own classes from the outside, the same way other VulkanMod addons
(Not Enough Vulkan, Beryl, etc.) do.

Long-term goal: BSL Shaders support. See the project plan for the full phased
roadmap - this is genuinely multi-milestone work, not a weekend project.

## Current status: Phase 0

Proves the architecture works at all: injects one extra full-screen draw call
into VulkanMod's own render loop (`DrawUtil.blitToScreen()`, right before the
frame's render pass closes), using a brand new Vulkan graphics pipeline built
entirely from this mod's own bundled shader (`assets/vulkanmod_shaders/shaders/tint`),
via the same `Pipeline.Builder`/`PipelineConfig` classes VulkanMod uses
internally for its own pipelines.

**What to expect if it works:** the whole screen (title screen and in-game,
anything VulkanMod renders) gets an obvious translucent magenta tint. That's
the point - it's not meant to look good, it's meant to be unmistakable proof
that a custom pipeline from this mod is actually executing inside VulkanMod's
frame.

**What this does NOT yet do:** anything shader-pack related. No multi-render-target
support, no BSL compatibility, no vertex attribute extensions. That's Phase 1+.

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
