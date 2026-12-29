package net.vulkanmodshaders;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A one-time capture of a real compiled terrain section's full set of per-vertex positions (plus
 * its vertex count), read back out of TerrainBufferBuilderMixin's side buffer the same way
 * BlockIdSample captured a single block ID for the Phase 3 readback proof - except this captures
 * a whole array, for feeding into a real vertex buffer later instead of just picking between two
 * pre-built pipelines. The coordinate space here is whatever TerrainBufferBuilder.vertex(...)
 * itself receives (confirmed via the real decompiled source to be BlockRenderer.bufferQuad's
 * `pos.xyz() + quad.getXYZ(idx)`) - not yet resolved to true world-absolute coordinates; that's
 * the next step once this capture itself is confirmed working.
 */
public final class TerrainPositionSample {

    private static final AtomicBoolean CAPTURED = new AtomicBoolean(false);
    private static volatile float[] positions;
    private static volatile int vertexCount;

    /**
     * Returns true only for the caller that actually won the race to set the sample - same
     * "boolean result decides whether to log/use it" discipline as BlockIdSample.tryCapture,
     * since multiple builder threads can race to be first here too.
     */
    public static boolean tryCapture(float[] sourcePositions, int count) {
        if (!CAPTURED.compareAndSet(false, true)) {
            return false;
        }
        positions = java.util.Arrays.copyOf(sourcePositions, count * 3);
        vertexCount = count;
        return true;
    }

    public static boolean hasSample() {
        return CAPTURED.get();
    }

    public static float[] positions() {
        return positions;
    }

    public static int vertexCount() {
        return vertexCount;
    }

    private TerrainPositionSample() {}
}
