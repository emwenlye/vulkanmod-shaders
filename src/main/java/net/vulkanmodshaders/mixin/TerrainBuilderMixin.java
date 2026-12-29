package net.vulkanmodshaders.mixin;

import net.minecraft.world.level.block.state.BlockState;
import net.vulkanmod.render.vertex.TerrainBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Phase 3, step 1: confirms the hook real vertex attributes (mc_Entity and friends) would need
 * actually fires with real data, before building anything around it. TerrainBuilder.setBlockAttributes(BlockState)
 * already exists in VulkanMod's own source as a no-op - this is the exact per-block hook Mojang's
 * vanilla BufferBuilder interface calls (the same one Iris itself hooks upstream), so it's the
 * right injection point if it actually fires as expected.
 *
 * This is deliberately cheap and temporary: dedupes by block, caps at 20 distinct blocks logged,
 * then does nothing further - proof only, not the real side-buffer system Phase 3 actually needs
 * (that has to mirror TerrainBufferBuilder's own resize/clear/free lifecycle to avoid leaking
 * native memory, which this skips entirely since nothing here is kept across frames).
 */
@Mixin(value = TerrainBuilder.class, remap = false)
public class TerrainBuilderMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger("vulkanmod-shaders");
    private static final Set<String> SEEN_BLOCKS = Collections.synchronizedSet(new HashSet<>());
    private static final int LOG_CAP = 20;

    @Inject(method = "setBlockAttributes", at = @At("TAIL"))
    private void vulkanmodShaders$captureBlockAttributes(BlockState blockState, CallbackInfo ci) {
        if (SEEN_BLOCKS.size() >= LOG_CAP) {
            return;
        }
        String key = blockState.toString();
        if (SEEN_BLOCKS.add(key)) {
            LOGGER.info("[vulkanmod_shaders] Phase 3 proof: setBlockAttributes fired for {}", key);
        }
    }
}
