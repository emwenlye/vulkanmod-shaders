package net.vulkanmodshaders;

/**
 * Added to TerrainBufferBuilder by TerrainBufferBuilderMixin so TerrainBuilderMixin can tell
 * each of a TerrainBuilder's per-facing buffer builders which block is currently being
 * buffered, right before its quads are emitted.
 *
 * Deliberately NOT in the net.vulkanmodshaders.mixin package: Mixin's loader treats that whole
 * package as its own namespace (declared via vulkanmod_shaders.mixins.json's "package") and
 * refuses to let any other code reference classes inside it directly - crashed at startup with
 * "is in a defined mixin package ... and cannot be referenced directly" the first time this
 * lived next to the actual @Mixin classes.
 */
public interface BlockIdHolder {
    void vulkanmodShaders$setCurrentBlockId(int id);
}
