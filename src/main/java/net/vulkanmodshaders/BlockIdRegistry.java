package net.vulkanmodshaders;

import net.minecraft.world.level.block.Block;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The placeholder per-Block ID scheme TerrainBuilderMixin assigns (a stand-in for Iris's own
 * block.properties-driven mc_Entity numbering, which needs real shaderpack-loading
 * infrastructure this mod doesn't have yet).
 *
 * Deliberately NOT in net.vulkanmodshaders.mixin, same reason as BlockIdHolder: a mixin class's
 * own static methods are only safely callable from other code once woven onto their *target*
 * class, which needs its own duck-interface/accessor plumbing for statics too - simpler to just
 * keep this logic in an ordinary class the mixin delegates to.
 */
public final class BlockIdRegistry {

    private static final Map<Block, Integer> BLOCK_IDS = new ConcurrentHashMap<>();
    private static final Map<Integer, Block> ID_TO_BLOCK = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger();

    public static int idFor(Block block) {
        return BLOCK_IDS.computeIfAbsent(block, b -> {
            int newId = NEXT_ID.getAndIncrement();
            ID_TO_BLOCK.put(newId, b);
            return newId;
        });
    }

    public static Block blockForId(int id) {
        return ID_TO_BLOCK.get(id);
    }

    private BlockIdRegistry() {}
}
