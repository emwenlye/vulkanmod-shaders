package net.vulkanmodshaders.mixin;

import net.vulkanmod.render.chunk.build.light.data.QuadLightData;
import net.vulkanmod.render.chunk.build.renderer.BlockRenderer;
import net.vulkanmod.render.chunk.cull.QuadFacing;
import net.vulkanmod.render.model.quad.ModelQuadView;
import net.vulkanmod.render.vertex.TerrainBufferBuilder;
import net.vulkanmod.render.vertex.TerrainBuilder;
import net.vulkanmodshaders.QuadAttributeHolder;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Phase 3 continued: mc_midTexCoord and at_tangent, the remaining per-vertex shaderpack
 * attributes alongside mc_Entity's block ID (already proven - see TerrainBuilderMixin/
 * TerrainBufferBuilderMixin). Both are per-QUAD values (shared by all 4 corners of one quad,
 * matching real Iris-compiled shaders' own convention for an axis-aligned block face), computed
 * here from the same 4 raw corner positions/UVs bufferQuad's own loop is about to consume -
 * nothing about that loop or the real vertex data it writes is touched.
 *
 * Injects at HEAD, before bufferQuad's own loop runs, using only the method's own parameters
 * (no @Shadow needed) - computes once, then pushes the result onto every one of this call's
 * TerrainBuilder's own buffer builders (same redundant-but-safe pattern TerrainBuilderMixin
 * already uses for the block ID, rather than duplicating bufferQuad's own facing-selection logic
 * to target just the one that will actually receive this quad).
 */
@Mixin(value = BlockRenderer.class, remap = false)
public class BlockRendererMixin {

    @Inject(method = "bufferQuad", at = @At("HEAD"))
    private void vulkanmodShaders$captureQuadAttributes(
            TerrainBuilder terrainBuilder, Vector3f pos, ModelQuadView quad, QuadLightData quadLightData, CallbackInfo ci) {
        float u0 = quad.getU(0), v0 = quad.getV(0);
        float u1 = quad.getU(1), v1 = quad.getV(1);
        float u2 = quad.getU(2), v2 = quad.getV(2);
        float u3 = quad.getU(3), v3 = quad.getV(3);
        float midU = (u0 + u1 + u2 + u3) * 0.25f;
        float midV = (v0 + v1 + v2 + v3) * 0.25f;

        float x0 = quad.getX(0), y0 = quad.getY(0), z0 = quad.getZ(0);
        float x1 = quad.getX(1), y1 = quad.getY(1), z1 = quad.getZ(1);
        float x2 = quad.getX(2), y2 = quad.getY(2), z2 = quad.getZ(2);

        float edge1x = x1 - x0, edge1y = y1 - y0, edge1z = z1 - z0;
        float edge2x = x2 - x0, edge2y = y2 - y0, edge2z = z2 - z0;
        float deltaU1 = u1 - u0, deltaV1 = v1 - v0;
        float deltaU2 = u2 - u0, deltaV2 = v2 - v0;

        float denom = deltaU1 * deltaV2 - deltaU2 * deltaV1;
        float tx, ty, tz, tw;
        if (Math.abs(denom) < 1.0e-8f) {
            // Degenerate UV mapping (e.g. a zero-area quad) - fall back to an arbitrary unit
            // tangent rather than dividing by ~zero and producing NaN/Infinity.
            tx = 1.0f;
            ty = 0.0f;
            tz = 0.0f;
            tw = 1.0f;
        } else {
            float r = 1.0f / denom;
            tx = r * (deltaV2 * edge1x - deltaV1 * edge2x);
            ty = r * (deltaV2 * edge1y - deltaV1 * edge2y);
            tz = r * (deltaV2 * edge1z - deltaV1 * edge2z);
            float len = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (len > 1.0e-8f) {
                tx /= len;
                ty /= len;
                tz /= len;
            }
            // Bitangent (not stored - only its sign relative to tangent x normal is used),
            // standard tangent-space handedness convention.
            float bx = r * (deltaU1 * edge2x - deltaU2 * edge1x);
            float by = r * (deltaU1 * edge2y - deltaU2 * edge1y);
            float bz = r * (deltaU1 * edge2z - deltaU2 * edge1z);
            float nx = edge1y * edge2z - edge1z * edge2y;
            float ny = edge1z * edge2x - edge1x * edge2z;
            float nz = edge1x * edge2y - edge1y * edge2x;
            float cx = ny * tz - nz * ty;
            float cy = nz * tx - nx * tz;
            float cz = nx * ty - ny * tx;
            tw = (cx * bx + cy * by + cz * bz) < 0.0f ? -1.0f : 1.0f;
        }

        for (int i = 0; i < QuadFacing.COUNT; i++) {
            TerrainBufferBuilder bufferBuilder = terrainBuilder.getBufferBuilder(i);
            QuadAttributeHolder holder = (QuadAttributeHolder) (Object) bufferBuilder;
            holder.vulkanmodShaders$setCurrentMidTexCoord(midU, midV);
            holder.vulkanmodShaders$setCurrentTangent(tx, ty, tz, tw);
        }
    }
}
