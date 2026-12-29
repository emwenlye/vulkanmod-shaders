package net.vulkanmodshaders.mixin;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.vulkanmod.render.vertex.TerrainBuilder;
import net.vulkanmod.render.vertex.TerrainBufferBuilder;
import net.vulkanmodshaders.BlockIdHolder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase 3, step 2: TerrainBuilder.setBlockAttributes(BlockState), confirmed in step 1 to fire
 * with real data once per block during normal chunk building, now actually does something -
 * assigns a per-block ID (a placeholder stand-in for Iris's own block.properties-driven
 * mc_Entity scheme, which needs real shaderpack-loading infrastructure this mod doesn't have
 * yet) and pushes it to every one of this TerrainBuilder's own per-facing buffer builders, so
 * whichever one ends up receiving this block's quads knows which block they belong to.
 *
 * IDs are assigned per Block, not per full BlockState - matching Iris's own convention where
 * e.g. every oak_log rotation/every oak_leaves distance variant shares one mc_Entity value,
 * confirmed from step 1's log output showing those as distinct BlockStates that should still
 * collapse to the same ID.
 */
@Mixin(value = TerrainBuilder.class, remap = false)
public class TerrainBuilderMixin {

    @Shadow
    @Final
    private TerrainBufferBuilder[] bufferBuilders;

    private static final Map<Block, Integer> BLOCK_IDS = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger();

    @Inject(method = "setBlockAttributes", at = @At("TAIL"))
    private void vulkanmodShaders$captureBlockAttributes(BlockState blockState, CallbackInfo ci) {
        int id = BLOCK_IDS.computeIfAbsent(blockState.getBlock(), b -> NEXT_ID.getAndIncrement());
        for (TerrainBufferBuilder bufferBuilder : this.bufferBuilders) {
            ((BlockIdHolder) (Object) bufferBuilder).vulkanmodShaders$setCurrentBlockId(id);
        }
    }
}
