package net.vulkanmodshaders.mixin;

import net.minecraft.world.level.block.Block;
import net.vulkanmod.render.vertex.TerrainBufferBuilder;
import net.vulkanmodshaders.BlockIdHolder;
import net.vulkanmodshaders.BlockIdRegistry;
import net.vulkanmodshaders.BlockIdSample;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase 3, step 2: a parallel, plain-Java side buffer of per-vertex block IDs, kept in lockstep
 * with TerrainBufferBuilder's own native-memory vertex buffer. Deliberately NOT raw native
 * memory like the real buffer - there's no Vulkan-side consumer for this data yet (nothing
 * draws terrain with a shaderpack's own pipeline today), so a plain growable int[] is both
 * simpler and categorically safer than hand-rolling malloc/realloc/free bookkeeping for
 * something that isn't being handed to the GPU yet. Switching to native memory is Phase 4's
 * problem, once there's an actual upload path that needs a raw pointer.
 *
 * endVertex() is the one place that already exists in the real class for every vertex emission
 * path (both the vertex(...) convenience method and the method_22912-start/method_1336-color/
 * etc.-based builder-pattern flow call it) - injecting there, after the real vertex count has
 * already advanced, keeps this array's size exactly one entry per real vertex without touching
 * any of the real vertex-writing logic itself.
 */
@Mixin(value = TerrainBufferBuilder.class, remap = false)
public class TerrainBufferBuilderMixin implements BlockIdHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger("vulkanmod-shaders");
    private static final AtomicInteger MISMATCH_LOGS = new AtomicInteger();
    private static final AtomicInteger OK_LOGS = new AtomicInteger();

    private int vulkanmodShaders$currentBlockId = -1;
    private int[] vulkanmodShaders$blockIds = new int[64];
    private int vulkanmodShaders$size = 0;

    @Override
    public void vulkanmodShaders$setCurrentBlockId(int id) {
        this.vulkanmodShaders$currentBlockId = id;
    }

    @Inject(method = "endVertex", at = @At("TAIL"))
    private void vulkanmodShaders$recordBlockId(CallbackInfo ci) {
        if (this.vulkanmodShaders$size == this.vulkanmodShaders$blockIds.length) {
            this.vulkanmodShaders$blockIds =
                    Arrays.copyOf(this.vulkanmodShaders$blockIds, this.vulkanmodShaders$blockIds.length * 2);
        }
        this.vulkanmodShaders$blockIds[this.vulkanmodShaders$size++] = this.vulkanmodShaders$currentBlockId;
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
    }
}
