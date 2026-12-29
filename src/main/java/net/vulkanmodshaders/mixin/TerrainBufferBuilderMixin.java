package net.vulkanmodshaders.mixin;

import net.minecraft.world.level.block.Block;
import net.vulkanmod.render.vertex.TerrainBufferBuilder;
import net.vulkanmodshaders.BlockIdHolder;
import net.vulkanmodshaders.BlockIdRegistry;
import net.vulkanmodshaders.BlockIdSample;
import net.vulkanmodshaders.QuadAttributeHolder;
import net.vulkanmodshaders.TerrainPositionSample;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase 3: a parallel, plain-Java side buffer of per-vertex shaderpack attributes (mc_Entity's
 * block ID, mc_midTexCoord, at_tangent), kept in lockstep with TerrainBufferBuilder's own
 * native-memory vertex buffer. Deliberately NOT raw native memory like the real buffer - there's
 * no Vulkan-side consumer for this data yet (nothing draws terrain with a shaderpack's own
 * pipeline today), so plain growable arrays are both simpler and categorically safer than
 * hand-rolling malloc/realloc/free bookkeeping for something that isn't being handed to the GPU
 * yet. Switching to native memory is Phase 4's problem, once there's an actual upload path that
 * needs a raw pointer.
 *
 * endVertex() is the one place that already exists in the real class for every vertex emission
 * path (both the vertex(...) convenience method and the method_22912-start/method_1336-color/
 * etc.-based builder-pattern flow call it) - injecting there, after the real vertex count has
 * already advanced, keeps these arrays' sizes exactly one entry per real vertex without touching
 * any of the real vertex-writing logic itself.
 */
@Mixin(value = TerrainBufferBuilder.class, remap = false)
public class TerrainBufferBuilderMixin implements BlockIdHolder, QuadAttributeHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger("vulkanmod-shaders");
    private static final AtomicInteger MISMATCH_LOGS = new AtomicInteger();
    private static final AtomicInteger OK_LOGS = new AtomicInteger();
    private static final AtomicInteger VERIFY_LOGS = new AtomicInteger();

    private int vulkanmodShaders$currentBlockId = -1;
    private int[] vulkanmodShaders$blockIds = new int[64];

    private float vulkanmodShaders$currentX, vulkanmodShaders$currentY, vulkanmodShaders$currentZ;
    private float[] vulkanmodShaders$positions = new float[192];

    private float vulkanmodShaders$currentMidU, vulkanmodShaders$currentMidV;
    private float[] vulkanmodShaders$midTexCoords = new float[128];

    private float vulkanmodShaders$currentTanX, vulkanmodShaders$currentTanY,
            vulkanmodShaders$currentTanZ, vulkanmodShaders$currentTanW;
    private float[] vulkanmodShaders$tangents = new float[256];

    private int vulkanmodShaders$size = 0;

    @Override
    public void vulkanmodShaders$setCurrentBlockId(int id) {
        this.vulkanmodShaders$currentBlockId = id;
    }

    @Override
    public void vulkanmodShaders$setCurrentMidTexCoord(float u, float v) {
        this.vulkanmodShaders$currentMidU = u;
        this.vulkanmodShaders$currentMidV = v;
    }

    @Override
    public void vulkanmodShaders$setCurrentTangent(float x, float y, float z, float w) {
        this.vulkanmodShaders$currentTanX = x;
        this.vulkanmodShaders$currentTanY = y;
        this.vulkanmodShaders$currentTanZ = z;
        this.vulkanmodShaders$currentTanW = w;
    }

    // Real per-vertex position, for feeding real terrain geometry into the shadow pass (as
    // opposed to the fixed test triangles ShadowMapPass currently draws). Captured by injecting
    // directly into vertex(...) itself - the real method's own body (confirmed from the
    // decompiled source) writes the compressed vertex data then calls endVertex() internally, so
    // by the time the existing endVertex() TAIL hook below runs, these "current" fields are
    // already set to the right vertex's values. This sidesteps needing to replicate
    // BlockRenderer.bufferQuad's own per-corner iteration order (which starts at a
    // light-data-dependent index and wraps with & 3) - a real risk if position capture had been
    // done at the bufferQuad call site instead, the way mc_midTexCoord/at_tangent are (those are
    // quad-shared, not per-vertex, so getting the order wrong there wouldn't misalign anything).
    @Inject(method = "vertex", at = @At("HEAD"))
    private void vulkanmodShaders$captureCurrentPosition(
            float x, float y, float z, int color, float u, float v, int light, int packedNormal, CallbackInfo ci) {
        this.vulkanmodShaders$currentX = x;
        this.vulkanmodShaders$currentY = y;
        this.vulkanmodShaders$currentZ = z;
    }

    @Inject(method = "endVertex", at = @At("TAIL"))
    private void vulkanmodShaders$recordAttributes(CallbackInfo ci) {
        if (this.vulkanmodShaders$size == this.vulkanmodShaders$blockIds.length) {
            this.vulkanmodShaders$blockIds =
                    Arrays.copyOf(this.vulkanmodShaders$blockIds, this.vulkanmodShaders$blockIds.length * 2);
            this.vulkanmodShaders$midTexCoords =
                    Arrays.copyOf(this.vulkanmodShaders$midTexCoords, this.vulkanmodShaders$midTexCoords.length * 2);
            this.vulkanmodShaders$tangents =
                    Arrays.copyOf(this.vulkanmodShaders$tangents, this.vulkanmodShaders$tangents.length * 2);
            this.vulkanmodShaders$positions =
                    Arrays.copyOf(this.vulkanmodShaders$positions, this.vulkanmodShaders$positions.length * 2);
        }
        int i = this.vulkanmodShaders$size;
        this.vulkanmodShaders$blockIds[i] = this.vulkanmodShaders$currentBlockId;
        this.vulkanmodShaders$midTexCoords[i * 2] = this.vulkanmodShaders$currentMidU;
        this.vulkanmodShaders$midTexCoords[i * 2 + 1] = this.vulkanmodShaders$currentMidV;
        this.vulkanmodShaders$tangents[i * 4] = this.vulkanmodShaders$currentTanX;
        this.vulkanmodShaders$tangents[i * 4 + 1] = this.vulkanmodShaders$currentTanY;
        this.vulkanmodShaders$tangents[i * 4 + 2] = this.vulkanmodShaders$currentTanZ;
        this.vulkanmodShaders$tangents[i * 4 + 3] = this.vulkanmodShaders$currentTanW;
        this.vulkanmodShaders$positions[i * 3] = this.vulkanmodShaders$currentX;
        this.vulkanmodShaders$positions[i * 3 + 1] = this.vulkanmodShaders$currentY;
        this.vulkanmodShaders$positions[i * 3 + 2] = this.vulkanmodShaders$currentZ;
        this.vulkanmodShaders$size = i + 1;
    }

    @Inject(method = "clear", at = @At("TAIL"))
    private void vulkanmodShaders$onClear(CallbackInfo ci) {
        this.vulkanmodShaders$size = 0;
    }

    // Deliberately temporary verification, same spirit as step 1's observational logging: proves
    // the side buffer actually stays in lockstep with the real one under real gameplay (chunk
    // building/resizing/clearing happening continuously) before anything depends on it. Capped
    // both ways so it can't spam the log either way.
    @Inject(method = "end", at = @At("TAIL"))
    private void vulkanmodShaders$verifyParity(CallbackInfo ci) {
        TerrainBufferBuilder self = (TerrainBufferBuilder) (Object) this;
        int realVertices = self.getVertices();
        if (this.vulkanmodShaders$size != realVertices) {
            if (MISMATCH_LOGS.getAndIncrement() < 10) {
                LOGGER.warn("[vulkanmod_shaders] Phase 3 side buffer MISMATCH: {} block IDs recorded vs {} real vertices",
                        this.vulkanmodShaders$size, realVertices);
            }
        } else if (realVertices > 0 && OK_LOGS.getAndIncrement() < 10) {
            LOGGER.info("[vulkanmod_shaders] Phase 3 side buffer OK: {} vertices, IDs in sync", realVertices);
        }

        // Readback proof: grab the very first ID actually sitting in the side buffer (not the
        // one TerrainBuilderMixin just assigned - this specifically reads back out of the array
        // endVertex() wrote into) and hand it to CornerIndicatorPipeline, which renders based on
        // it. Multiple builder threads can race here - hasSample() alone isn't enough to decide
        // whether to log, since two threads can both see "no sample yet" before either captures
        // one. Only log when tryCapture() itself reports winning the race, so the logged value
        // is always the one actually in effect.
        if (realVertices > 0 && BlockIdSample.tryCapture(this.vulkanmodShaders$blockIds[0])) {
            int sampledId = BlockIdSample.get();
            Block block = BlockIdRegistry.blockForId(sampledId);
            LOGGER.info("[vulkanmod_shaders] Phase 3 readback sample: id {} read back from side buffer = {} (parity {} -> expect {})",
                    sampledId, block, sampledId % 2 == 0 ? "even" : "odd", sampledId % 2 == 0 ? "RED" : "BLUE");
        }

        // Real terrain for the shadow pass: capture up to TerrainPositionSample.MAX_SECTIONS
        // distinct compiled sections' worth of real per-vertex positions (not just one, and not
        // just a single sample value like BlockIdSample), each tagged with its real world-space
        // origin (CurrentSectionOrigin, set by BuildTaskMixin), for building an actual multi-
        // section GPU vertex buffer later. Require a reasonably sized section (not a near-empty
        // one from a mostly-air chunk) so each captured section is visually meaningful once drawn.
        if (realVertices >= 200 && !TerrainPositionSample.isFull()
                && TerrainPositionSample.tryCapture(this.vulkanmodShaders$positions, realVertices)) {
            int index = TerrainPositionSample.sectionCount() - 1;
            TerrainPositionSample.Section captured = index >= 0 ? TerrainPositionSample.section(index) : null;
            boolean allFinite = true;
            float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
            float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            float minZ = Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
            for (int v = 0; v < realVertices; v++) {
                float px = this.vulkanmodShaders$positions[v * 3];
                float py = this.vulkanmodShaders$positions[v * 3 + 1];
                float pz = this.vulkanmodShaders$positions[v * 3 + 2];
                if (!Float.isFinite(px) || !Float.isFinite(py) || !Float.isFinite(pz)) {
                    allFinite = false;
                    break;
                }
                minX = Math.min(minX, px); maxX = Math.max(maxX, px);
                minY = Math.min(minY, py); maxY = Math.max(maxY, py);
                minZ = Math.min(minZ, pz); maxZ = Math.max(maxZ, pz);
            }
            if (allFinite) {
                LOGGER.info("[vulkanmod_shaders] Terrain position sample ({}/{}): {} vertices, "
                                + "origin=({}, {}, {}), local x=[{}, {}] y=[{}, {}] z=[{}, {}]",
                        TerrainPositionSample.sectionCount(), TerrainPositionSample.MAX_SECTIONS, realVertices,
                        captured != null ? captured.originX() : -1,
                        captured != null ? captured.originY() : -1,
                        captured != null ? captured.originZ() : -1,
                        minX, maxX, minY, maxY, minZ, maxZ);
            } else {
                LOGGER.warn("[vulkanmod_shaders] Terrain position sample: {} vertices, NOT ALL FINITE", realVertices);
            }
        }

        // mc_midTexCoord/at_tangent are new math (UV averaging, tangent-basis computation from
        // quad edges), unlike the block ID (which only proved the plumbing). The thing actually
        // worth checking here is numerical sanity - a degenerate quad (zero UV area) feeding the
        // tangent formula's division would be the way this breaks silently.
        if (realVertices > 0 && VERIFY_LOGS.getAndIncrement() < 10) {
            float midU = this.vulkanmodShaders$midTexCoords[0];
            float midV = this.vulkanmodShaders$midTexCoords[1];
            float tx = this.vulkanmodShaders$tangents[0];
            float ty = this.vulkanmodShaders$tangents[1];
            float tz = this.vulkanmodShaders$tangents[2];
            float tw = this.vulkanmodShaders$tangents[3];
            boolean finite = Float.isFinite(midU) && Float.isFinite(midV) && Float.isFinite(tx)
                    && Float.isFinite(ty) && Float.isFinite(tz) && Float.isFinite(tw);
            if (finite) {
                LOGGER.info("[vulkanmod_shaders] Phase 3 quad attributes OK: midTexCoord=({}, {}) tangent=({}, {}, {}, {})",
                        midU, midV, tx, ty, tz, tw);
            } else {
                LOGGER.warn("[vulkanmod_shaders] Phase 3 quad attributes NOT FINITE: midTexCoord=({}, {}) tangent=({}, {}, {}, {})",
                        midU, midV, tx, ty, tz, tw);
            }
        }
    }
}
