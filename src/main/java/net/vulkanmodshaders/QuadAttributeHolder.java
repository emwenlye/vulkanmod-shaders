package net.vulkanmodshaders;

/**
 * Added to TerrainBufferBuilder by TerrainBufferBuilderMixin so BlockRendererMixin can tell it
 * the current quad's mc_midTexCoord (the atlas-space UV midpoint shared by all 4 corners of an
 * axis-aligned quad) and at_tangent (the per-quad tangent basis vector, handedness in .w),
 * right before that quad's 4 vertices are emitted.
 *
 * Deliberately NOT in net.vulkanmodshaders.mixin, same reason as BlockIdHolder.
 */
public interface QuadAttributeHolder {
    void vulkanmodShaders$setCurrentMidTexCoord(float u, float v);

    void vulkanmodShaders$setCurrentTangent(float x, float y, float z, float w);
}
