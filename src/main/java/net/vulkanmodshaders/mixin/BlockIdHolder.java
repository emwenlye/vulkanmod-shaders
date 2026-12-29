package net.vulkanmodshaders.mixin;

/**
 * Added to TerrainBufferBuilder by TerrainBufferBuilderMixin so TerrainBuilderMixin can tell
 * each of a TerrainBuilder's per-facing buffer builders which block is currently being
 * buffered, right before its quads are emitted.
 */
public interface BlockIdHolder {
    void vulkanmodShaders$setCurrentBlockId(int id);
}
