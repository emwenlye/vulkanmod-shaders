# VulkanMod Shaders

A standalone companion mod that adds shader-pack support alongside VulkanMod,
without modifying VulkanMod itself. Not a fork of VulkanMod - this Mixins into
its own classes from the outside, the same way other VulkanMod addons
(Not Enough Vulkan, Beryl, etc.) do.

Long-term goal: BSL Shaders support. See the project plan for the full phased
roadmap - this is genuinely multi-milestone work, not a weekend project.

## Current status: Phase 4, first slice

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

- **Phase 3, step 1 (done, confirmed working):** real per-vertex
  shaderpack attributes (`mc_Entity`, `at_tangent`, `mc_midTexCoord`) need
  per-vertex data VulkanMod doesn't currently track. Before building
  anything, decompiled VulkanMod's actual terrain vertex pipeline: terrain
  vertices are a packed 16-byte struct (3x i16 position + i16 light + 2x
  i16 UV + i32 color, zero spare bytes) with no room to extend in place -
  any real attribute data has to live in a separate, parallel side buffer.

  Found that `TerrainBuilder.setBlockAttributes(BlockState)` already
  exists in VulkanMod's own source as a no-op, called once per block from
  `BlockRenderer` - the exact hook Iris itself uses upstream for
  mc_Entity's block-to-ID lookup. Step 1's minimal, purely observational
  Mixin confirmed it fires with real `BlockState`s (stone, dirt,
  oak_log/oak_leaves variants, ...) across multiple concurrent builder
  threads, no crash, before building anything real around it.
- **Phase 3, step 2 (done, confirmed working):** the real per-vertex side
  buffer. `setBlockAttributes` now assigns a placeholder ID per *Block*
  (not full `BlockState` - oak_log's axis variants and oak_leaves'
  distance variants collapse to one ID each, matching Iris's own
  mc_Entity convention) and pushes it to all of that section's buffer
  builders via a small duck interface (`BlockIdHolder`). Each
  `TerrainBufferBuilder` keeps a **plain Java `int[]`**, not native memory
  - deliberately, since nothing consumes this via Vulkan yet, and a
  managed array is categorically safer than hand-rolling malloc/realloc/
  free bookkeeping for data that isn't being handed to the GPU. Kept in
  lockstep by hooking `endVertex()` (the one place every vertex-emission
  path already funnels through) and `clear()`.

  Added temporary, capped verification: on `end()`, logs whether the side
  array's vertex count actually matches the real buffer's - confirmation
  if so, a warning if not, capped at 10 either way. Confirmed: 10/10 OK,
  zero mismatches, vertex counts from 40 to 1120 across multiple builder
  threads.

  One real bug hit and fixed first: `BlockIdHolder` crashed at launch
  because it lived inside `net.vulkanmodshaders.mixin` - the package
  Mixin itself owns per `vulkanmod_shaders.mixins.json`, which refuses to
  let normal code reference anything inside it directly. Fixed by moving
  it to the ordinary `net.vulkanmodshaders` package.

- **Phase 3, readback proof (done, confirmed working):** step 2 only
  proved the side buffer stays in sync with itself - this proves
  something else can actually *read* it. `TerrainBufferBuilder.end()`
  also samples the first ID genuinely sitting in a real side buffer
  (once, ever) into `BlockIdSample`, and logs which real block it is and
  which color to expect. `CornerIndicatorPipeline` reads that sample back
  to decide, at runtime, which of two otherwise identical pre-built
  pipelines to draw - red for an even sampled ID, blue for odd. No new
  GPU binding mechanism (no SSBO, no custom uniform injection) - the read
  happens in Java and only picks which already-proven shader runs, but
  the color on screen is still genuinely determined by a real value read
  back out of the real side buffer at runtime. Confirmed: a red square in
  the top-right corner, matching the logged prediction exactly.

  One more real bug caught from the user's own log: two different
  builder threads both logged a sample with *different* IDs -
  `hasSample()`/`tryCapture()` weren't atomic together, so both could see
  "no sample yet" before either actually captured one. Fixed by making
  `tryCapture()` report whether the caller actually won the race, only
  logging in that case.

  **Phase 3's core validation work is done:** the hook fires with real
  data, the side buffer stays in sync with itself, and it's genuinely
  readable by other code and correctly influences what renders. Three
  real bugs found and fixed along the way, none silent.
- **Phase 3, mc_midTexCoord/at_tangent (done, confirmed working):** the
  remaining per-vertex shaderpack attributes. `BlockRenderer.bufferQuad`
  receives a quad's 4 raw corner positions/UVs directly as parameters
  before its own loop emits them - both attributes compute entirely from
  that, with zero need to touch the loop itself. `mc_midTexCoord` is the
  average of the 4 corner UVs (identical to Iris's own (min+max)/2 for an
  axis-aligned quad); `at_tangent` is the standard tangent-basis formula
  from two edge vectors and their UV deltas, with a degenerate-UV
  fallback to avoid NaN/Infinity from a near-zero denominator. Pushed
  onto the side buffer through a new `QuadAttributeHolder` duck
  interface, using the same per-vertex array + `endVertex()` hook the
  block ID already proved.

  Confirmed: all 10 samples finite, zero `NOT FINITE` warnings, and the
  values are semantically sensible, not just numerically well-behaved -
  plausible atlas-space UV fractions, properly normalized tangent unit
  vectors along cardinal axes and diagonals, and the same midTexCoord
  recurring across different tangent directions in a way that matches a
  cube block reusing one texture across differently-oriented faces.

**Phase 3 is now substantially complete:** every per-vertex shaderpack
attribute this project set out to capture (mc_Entity's block ID,
mc_midTexCoord, at_tangent) is captured, stored in a side buffer proven to
stay in lockstep with the real one, and - for the block ID - proven
genuinely readable and correctly influential on what renders. Four real
bugs found and fixed along the way, none silent.

- **Phase 4, first slice (done, confirmed working):** real per-frame standard uniforms -
  needed before any shaderpack content can render correctly (camera
  position, time, lighting state, ~100 values total in real Iris/BSL
  usage). First question: does VulkanMod's existing `uploadAndBindUBOs`
  support custom uniform values, or only a fixed set it tracks itself?
  Found `ManualUBO` - a `UBO` subclass whose `update(ptr)` copies from a
  caller-supplied source instead of VulkanMod's own tracking - but tracing
  `PipelineConfig.fromJson`'s `"ManualUBOs"` JSON option showed it
  actually builds a plain `UBO`, not a real `ManualUBO`, leaving nowhere
  for a mod to write data. The real extension point: construct a
  `ManualUBO` directly and add it via `Pipeline.Builder.addUBO(...)`,
  bypassing `PipelineConfig.fromJson` for this.

  Built a minimal proof with just two real values (not the full ~100
  yet): a continuously increasing elapsed-time float and the real camera
  position (`Minecraft.gameRenderer.getMainCamera().getPosition()`),
  written into a small native buffer every frame and handed to the
  `ManualUBO` via `setSrc(...)` before each draw.

Confirmed: a small square in the bottom-left corner continuously cycles
through colors. The time-based term dominates the cycling (0.3/sec vs.
0.05 per block moved at walking speed, so the camera-position shift is
hard to isolate visually on its own) - but the core proof stands either
way: real per-frame data this mod writes is genuinely reaching the shader
through a Vulkan descriptor path it controls, not a build-time constant or
one of VulkanMod's own tracked values.

- **Phase 4, scaling to real uniforms (done, confirmed working):** expanded from 2 proof
  values to 12 real ones matching BSL's actual usage: `frameCounter`,
  `isEyeInWater`, `moonPhase`, `worldTime`, `frameTimeCounter`, `near`,
  `far`, `rainStrength`, `screenBrightness`, `timeAngle`,
  `viewWidth`/`viewHeight`, `cameraPosition`. All real, sourced from
  Minecraft/VulkanMod state verified against the actual jar
  (`Level.getDayTime()`/`getRainLevel`, `DimensionType.moonPhase`/
  `timeOfDay`, `Camera.getFluidInCamera()`, `Options.
  getEffectiveRenderDistance()`/`gamma()`). `renderStage` and the 3
  gbuffer matrices deferred - `renderStage` has no meaningful value at
  this mod's current single end-of-frame draw point, and the matrices
  need real camera-matrix math, a separate unit of work.

  Every field still padded to a full vec4/ivec4 (16 bytes) even where
  only one component is real - wasteful but sidesteps std140's genuine
  edge cases (a vec3's 16-byte alignment vs. 12-byte size, scalars
  packing into the gap afterward) entirely, since N consecutive
  vec4-family fields are always exactly N*16 bytes with no padding to
  calculate by hand. A std140 mistake is a dangerous, silent failure mode
  - wrong values reaching the shader, not a crash - not worth the risk
  here.

Confirmed with unusually strong evidence - not just plausible ranges but
exact cross-checks against *other, independent* parts of the same log:
`far=192.0` matched the actual render distance exactly (12 chunks x 16
blocks); `viewSize=(854.0, 480.0)` matched the window size the launcher
itself reported; `cameraPos` matched the player's logged spawn position
from the server to the same decimals; `timeAngle=0.93` at
`worldTime=3746` is consistent with Mojang's actual celestial-angle
formula applied by hand. `frameCounter` advanced ~300 every ~5 seconds
(~60fps, correct) across three log lines. Four independent, exact
cross-checks all lining up - this isn't just "didn't crash," it's "the
actual numbers are right."

- **Phase 4, gbuffer matrices (done, confirmed working):** added `gbufferModelView`,
  `gbufferModelViewInverse`, and `gbufferProjectionInverse`. Rather than
  reading VulkanMod's own tracked `VRenderSystem.modelViewMatrix`/
  `projectionMatrix` (found via decompiling `VRenderSystem` - real
  public accessors exist), decompiled `GameRenderer.class` directly to
  find the exact formula vanilla itself uses to build its view matrix:
  `camera.rotation().conjugate(new Quaternionf())` built into a
  pure-rotation `Matrix4f` - no guessing, no reconstructing conventions
  by hand. This also sidesteps a real timing question that would have
  applied to VulkanMod's own tracked matrices: whether they still hold
  the *world* camera's matrices by the time this mod's draw call runs
  (at the very end of the frame, likely after GUI rendering has already
  overwritten them with its own orthographic ones) - building
  independently from the camera's own real position/rotation state
  (already proven correct via Phase 4's cross-checks) avoids the
  question entirely. `gbufferProjectionInverse` uses the same real
  `GameRenderer.getProjectionMatrix(fovDegrees)` accessor vanilla itself
  calls, with the raw `fov()` option setting as an honest approximation
  of the exact effective FOV (which also factors in zoom/scope state via
  a private method this mod can't call).

  Mat4 fields need no vec4-padding trick - under std140 a mat4 is
  already 4 consecutive 16-byte-aligned vec4 columns, so appending 3 of
  them after the existing vec4 block needed no new alignment reasoning.

  Added a real mathematical correctness check, not just a range/NaN
  check: `gbufferModelView` is a pure rotation, so its 3 column vectors
  must be unit length and mutually perpendicular - logged as an
  orthonormality pass/fail with the actual lengths and dot products. A
  wrong quaternion-to-matrix conversion or a memory-layout bug scrambling
  values would very likely break this.

Confirmed working: the orthonormality check passed and the test square
visibly shifts color as the camera turns, matching Minecraft's own axis
convention (+X east, +Y up, +Z south) applied to the real direction the
camera is looking.

**Phase 4's scalar uniforms, vector uniforms, and camera matrices are
all now real, verified, and confirmed working.** What's left of the
originally-scoped phase is the shadow pass and `renderStage`.

- **Shadow pass, first slice (done, confirmed working):** a real surprise on
  investigation - expected a depth-only render target to fit VulkanMod's
  existing single-attachment capability, but decompiling `RenderPass`/
  `Framebuffer` found neither actually supports depth-only: `RenderPass.
  createRenderPass()` unconditionally dereferences `colorAttachmentInfo.
  finalLayout` with no null check, and `Framebuffer.createFramebuffer()`
  has an explicit `else { throw new IllegalStateException(); }` branch
  for exactly this case. Built `ShadowMapPass` - a small, self-contained,
  parallel depth-only render pass/framebuffer/pipeline using raw LWJGL
  Vulkan calls, modeled closely on the already-proven
  `MultiTargetOffscreenPass` pattern from Phase 1a/1b.

  Deliberately narrow scope: no real scene geometry or light-space
  transform yet - three triangles at three fixed depths, specified
  directly in clip space, rendered into a 1024x1024 depth-only target.
  The question this proves: can a depth-only attachment be created,
  rendered into, and sampled back correctly as a texture at all - the
  same "read many, write one" shape Iris itself uses for its own shadow
  pass. `ShadowMapViewPipeline` samples it back and visualizes the raw
  depth as grayscale in a new bottom-right test square.

**Crashed on the first attempt, found and fixed.** Real crash:
`java.lang.IllegalArgumentException` at `ImageDescriptor.<init>`. Root
cause, found by reading the actual decompiled source: `PipelineConfig.
parseSamplerNode` resolves a JSON sampler's `"name"` via
`VTextureSelector.getTextureIdx(name)`, which is a hardcoded `switch`
recognizing only a fixed list ("Sampler0".."Sampler7" plus a few vanilla
aliases) - not a free-form lookup. This slice's custom name "ShadowMap"
wasn't in that list, so it resolved to `imageIdx=-1`, which
`ImageDescriptor`'s constructor explicitly rejects. Fixed by renaming
the sampler to "Sampler0", matching `MrtCompositePipeline`'s own
convention exactly - a constraint that pipeline was already satisfying
by accident, not something previously understood as a hard requirement.

Confirmed working: no crash, and the test square shows three vertical
bands of different grey, matching the prediction exactly. This proves
the full depth-only round trip end to end - a depth-only Vulkan
attachment created (working around VulkanMod's own gaps), rendered into
with real depth values, and sampled back correctly as a texture by
separate pipeline code.

- **Shadow pass, real light-space transform (done, confirmed with an
  exact mathematical cross-check):** replaced the
  fixed clip-space triangles with a real per-frame light view-projection
  matrix (`ShadowLight`), built from the actual current sun direction -
  not guessed, but the exact formula vanilla's own `LevelRenderer.
  renderSky` uses to position the sun sprite (confirmed by decompiling
  it): `Axis.YP.rotationDegrees(-90)` then `Axis.XP.rotationDegrees(
  level.getTimeOfDay(f) * 360)` applied to `(0, 1, 0)`. Using Mojang's
  own `Axis` class directly (public API) instead of reimplementing the
  rotation by hand removes any risk of getting the axis order or sign
  convention wrong. `level.getTimeOfDay(float)` turned out to be a
  `default` method on the `LevelTimeAccess` interface - which is why it
  didn't show up when `javap`-dumping `Level`/`ClientLevel` directly,
  only discovered by reading the real bytecode's method references.

  The shadow map now re-renders every frame (previously once) since the
  light direction changes with time of day; the matrix is supplied via a
  Vulkan push constant - simplest option for one 64-byte value that
  changes every frame with no other consumer yet. The test geometry is
  now 3 fixed world-space triangles at 3 heights (still not real terrain
  - nothing feeds that in yet) transformed by the real light matrix,
  instead of raw clip-space positions.

Confirmed with an exact mathematical cross-check, not just
plausibility. No crash. Working out the closed form by hand for this
rotation composition (`Ry(-90) * Rx(theta) * (0,1,0)`, where
`theta = timeOfDay * 360` degrees) gives
`sunDirection = (-sin(theta), cos(theta), 0)`. All 4 logged samples
matched this hand-derived formula to 4-5 significant figures (e.g.
`timeOfDay=0.002848189` predicts `(-0.0179, 0.99984, 0)`, logged
`(-0.017894747, 0.99983996, 0.0)`), and the direction changed smoothly
and continuously across samples - not frozen, not jumping. This
confirms the actual implementation matches the intended math, not just
that the numbers look reasonable.

- **Feeding real terrain into the shadow pass, step 1: capture (current):**
  the first step toward replacing the 3 fixed test triangles with real
  world geometry. Extended `TerrainBufferBuilderMixin`'s existing side
  buffer (already proven for block ID/midTexCoord/tangent) with real
  per-vertex positions, captured by injecting directly into
  `TerrainBufferBuilder.vertex(x,y,z,...)` itself rather than at the
  `BlockRenderer.bufferQuad` call site - position is per-*vertex* (unlike
  the quad-shared midTexCoord/tangent), so capturing it at `bufferQuad`
  would mean replicating its own per-corner iteration order (which starts
  at a light-data-dependent index and wraps with `& 3`) - a real risk of
  silently misaligning positions with the wrong vertex. Hooking
  `vertex(...)` directly sidesteps that risk entirely, since it's the
  exact method that already receives each vertex's resolved coordinates
  in the real order.

  Added a one-time capture (`TerrainPositionSample`, same pattern as
  `BlockIdSample`) of a whole compiled section's worth of real positions
  (not just a single value) for building an actual GPU vertex buffer in
  the next step, plus numeric verification logging (finite-check and the
  real x/y/z bounding range) - this also answers a real open question:
  whether these positions are section-relative (small, bounded values)
  or already world-absolute, which the next step's math depends on
  getting right.

Confirmed: real logged range was `x=[0.0, 16.0] y=[7.0, 16.0] z=[0.0,
16.0]` - genuinely section-relative (a 16x16 section footprint), not
world-absolute. This settles the open question the next step needed
answered.

- **Feeding real terrain into the shadow pass, step 2: a real GPU vertex
  buffer (done, confirmed working):** replaces the 3 fixed test triangles with the
  actual captured section's real positions, rendered through a real
  Vulkan vertex buffer for the first time in this project. Reused
  VulkanMod's own `Buffer`/`MemoryTypes` abstractions (found by reading
  the decompiled `net.vulkanmod.vulkan.memory` package) rather than
  hand-rolling `vkAllocateMemory`/memory-type discovery - the same
  "reuse a proven abstraction instead of writing new low-level code"
  approach already used for `VulkanImage.builder()` with the shadow
  depth image itself. Positions are shifted by -8 on x/z (matching the
  earlier test triangles' centering convention) so the captured section
  sits roughly centered in the existing ortho frustum.

  This is a genuinely higher-risk increment - the first real GPU vertex
  buffer in this project (previous pipelines either had no vertex input
  at all or used a hardcoded in-shader array), and the first use of
  VulkanMod's `Buffer`/`MemoryTypes` classes. Until a real section's
  worth of positions has been captured (typically within the first
  second of a world loading), nothing is drawn into the shadow map that
  frame rather than falling back to the old test triangles.

Confirmed working: no crash across a full session (world load, real
gameplay, save/pause), with a real section genuinely captured
(`620 vertices, x=[2.0, 16.0] y=[1.0, 9.0] z=[0.0, 16.0]`), and the
bottom-right square showed a real terrain shape - a visible silhouette
of the actual captured section, not the old synthetic triangle bands.
Full confirmation: the whole new chain (`Buffer`/`MemoryTypes`-based
allocation, host-visible upload, the new vertex-input pipeline state,
the bind+draw call) works end to end, and real terrain is genuinely
visible in the shadow map.

- **Feeding real terrain into the shadow pass, step 3: multiple sections
  (done, confirmed working):** captures up to `TerrainPositionSample.MAX_SECTIONS` (6)
  distinct compiled sections instead of just the first one encountered,
  each tagged with its real world-space origin, combined into one mesh
  placed correctly relative to the others.

  The real origin wasn't available at the existing capture point
  (`TerrainBufferBuilder.end()`, deep inside the per-vertex side buffer)
  - found by reading `BuildTask.compile()`'s decompiled body: it builds
  `startBlockPos` from `this.section.xOffset()/yOffset()/zOffset()` (the
  section's real world block coordinate) and separately computes each
  block's position as `blockPos & 0xF` (confirmed: exactly the
  section-relative [0,16] range already observed). Bridged the two
  points with `CurrentSectionOrigin`, a `ThreadLocal` set once per
  section by a new `BuildTaskMixin` injection and read later in the same
  thread's call stack by the existing capture logic - safe because each
  worker thread compiles one section at a time, synchronously.

  A real Mixin pitfall hit along the way: `section` is declared on
  `ChunkTask` (`BuildTask`'s superclass), not `BuildTask` itself -
  attempting `@Shadow` directly on a `BuildTask`-targeted mixin produced
  a real annotation-processor warning ("Cannot find target for @Shadow
  field"). Fixed by mixing into `ChunkTask` itself (where the field is
  actually declared, so its own `@Shadow` resolves cleanly) and exposing
  it via a duck interface (`SectionOriginHolder`) - the same
  cross-mixin-communication pattern already proven for `BlockIdHolder`/
  `QuadAttributeHolder` earlier in this project.

  `TerrainShadowMesh` now combines all captured sections using the first
  one's origin as a local reference point (every other section's
  position offset by `itsOrigin - referenceOrigin`), builds once either
  once all 6 slots fill or after ~120 frames with at least one section
  captured (whichever comes first, so a small/sparse world doesn't wait
  forever for a full set). Widened the shadow frustum (ortho half-size
  20->64, light distance 100->200) since multiple sections' real load
  order doesn't guarantee they're close together, unlike the single
  centered section this was originally sized for.

Confirmed working: no crash across a multi-minute session (world load
through several saves). Log confirmed all 6 slots filled: `Terrain
shadow mesh built: 6 sections, 2904 total vertices, reference
origin=(-976, 48, -272)`.

A real, honest nuance in what actually got captured this run: 5 of the
6 slots shared the exact same origin `(-976, 64, -272)` - they're the
same physical section's different render-type buffers (solid, cutout,
translucent, etc. each get their own `TerrainBufferBuilder`, and
`tryCapture()` fires per render-type buffer, not once per section), not
6 geographically distinct chunks. Only one slot was a genuinely
different section. Not a bug - the combined mesh is still correct, real
data (all of one section's render-layers plus one more nearby section)
- but "6 sections" overstated the geographic diversity achieved in this
particular run.

- **Feeding real terrain into the shadow pass, step 4: deduplicate by
  section (done, confirmed working):** fixes the nuance above. `TerrainPositionSample`
  now tracks which section origins have already claimed a slot
  (`SEEN_ORIGINS`, a `Set` of a small `Origin(x,y,z)` record) - only the
  *first* render-type buffer encountered for a given origin can actually
  claim one of the `MAX_SECTIONS` slots; every other buffer from that
  same section (its other render types) is skipped instead of
  consuming another slot. The 6 slots should now go to 6 genuinely
  distinct sections rather than mostly one section's render layers.

Confirmed working: no crash, and the fix verified exactly as intended.
All 6 captured origins were genuinely distinct this run:
`(-992,64,-288)`, `(-1008,64,-288)`, `(-1008,64,-304)`,
`(-992,64,-304)`, `(-976,64,-288)`, `(-992,64,-256)` - a real
neighborhood of nearby sections, not duplicates of one. Final result:
`Terrain shadow mesh built: 6 sections, 3388 total vertices, reference
origin=(-992, 64, -288)`.

**This closes out the "feeding real terrain into the shadow pass" arc
at a solid stopping point:** real positions captured, a real GPU vertex
buffer, multiple genuinely distinct sections combined with correct
relative placement - all confirmed working end to end in real gameplay.

### Phase 5 - compute shaders

- **Phase 5, first slice (current):** a real Vulkan compute pipeline -
  genuinely new infrastructure, not just a new graphics pipeline shape.
  BSL's own `shadowcomp.csh` needs this, and VulkanMod itself has no
  compute pipeline support at all to extend (confirmed: no
  `VK_SHADER_STAGE_COMPUTE`/`ComputePipeline`/`vkCreateComputePipelines`
  reference anywhere in its decompiled source). `SPIRVUtils.
  compileShader` already supports `ShaderKind.COMPUTE_SHADER`, so no new
  shader-compilation machinery was needed - just a new pipeline type.
  This is also the first descriptor set built from scratch in this
  project (confirmed by reading `Pipeline.Builder`'s source: it only
  supports `addUBO`/`addImageDescriptor`, nothing for an arbitrary
  storage buffer).

  Deliberately scoped narrower than the shadow pass's first slice:
  proves the compute dispatch and descriptor set work via a delayed
  CPU-side readback, rather than also building a second raw graphics
  pipeline sharing VulkanMod's main render pass in the same increment -
  that has a real compatibility risk that deserves its own slice once
  this foundational piece is confirmed. The compute shader writes
  `index * 0.1` into each of 16 elements of a host-coherent storage
  buffer; the readback happens 120 frames after dispatch (not a real GPU
  fence/wait - a deliberate, documented simplification for a one-shot
  debug readback, with enough margin to make "the GPU hasn't finished
  yet" implausible) and checks every value against what's expected.

**This is a materially higher-risk increment than most recent work** -
the first compute shader, storage buffer, and hand-built descriptor set
in this project, none of it covered by any existing VulkanMod
abstraction. A crash or a wrong readback on the first attempt would not
be surprising - watch for a crash first, then check the log for
`[vulkanmod_shaders] Compute test readback (OK, matches expected i*0.1
for every element): [...]`.

**DONE, confirmed working - no crash-and-fix cycle needed this time.**
Full session log (world load, real gameplay, world save/pause), no
crash anywhere. The readback logged exactly:
`Compute test readback (OK, matches expected i*0.1 for every element):
[0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.90000004, 1.0, 1.1, 1.2,
1.3000001, 1.4, 1.5]` - all 16 values matching `index * 0.1` exactly
(the trailing-digit values are ordinary float rounding, not errors).
First genuinely new category of Vulkan machinery in this project to
work correctly on the very first attempt.

**Still ahead for Phase 5:** feeding this compute output into a later
graphics pass within the same frame - deliberately deferred from this
slice since it needs a second raw graphics pipeline sharing VulkanMod's
own main render pass, a real compatibility risk that deserves its own
slice now that the compute side itself is proven.

### Real bug found: shadow map solid black on NVIDIA/Linux

A user report ("the bottom left corner is all black") turned out, once
pinned down with logs and a screenshot from the actual machine, to
actually be the **shadow-view square (bottom-right)**, not the
bottom-left uniforms square - that one was rendering a correct, if
unexpected, purple from the interactive look-direction formula.

Root cause, found by reading VulkanMod's own source rather than
guessing: `ShadowMapPass`'s depth image reused `Vulkan.
getDefaultDepthFormat()` - a hardware/settings-dependent choice
(`DeviceManager.findDepthFormat()`) that can resolve to either a pure
depth format or a **combined depth+stencil format**
(`VK_FORMAT_D24_UNORM_S8_UINT`/`D32_SFLOAT_S8_UINT`). `VulkanImage.
getAspect()` bakes a combined DEPTH+STENCIL aspect mask into the image
view whenever the format is one of those. `ShadowMapViewPipeline`
samples that same view through a plain `sampler2D` to visualize raw
depth as grayscale - sampling a combined depth+stencil aspect through
a plain color-style sampler is invalid Vulkan usage (only the depth
aspect should be isolated for that), and GPU drivers differ in how
forgiving they are about it. This read back correctly on the project's
primary Intel test machine (which evidently picked a pure-depth
format) but came back as solid black on an NVIDIA/Linux machine
(which commonly prefers the combined format) - a genuine, driver-
dependent correctness bug, not a flaky test.

**Fix:** `ShadowMapPass` now hardcodes `VK_FORMAT_D32_SFLOAT` for its
own depth image instead of reusing VulkanMod's shared default - a pure
depth format (no stencil, aspect = depth-only) with guaranteed
depth-stencil-attachment support on every Vulkan-compliant GPU, the
standard vendor-safe choice for a sampled shadow map for exactly this
reason. This image is this mod's own, separate from VulkanMod's main
depth buffer, so nothing required matching its format. **Awaiting
confirmation from the user's friend's machine** (the one that showed
the bug) before considering this closed.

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
