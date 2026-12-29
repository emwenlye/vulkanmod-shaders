package net.vulkanmodshaders;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase 3 readback proof: the first per-vertex block ID actually read back out of a real
 * TerrainBufferBuilder's side buffer, captured once from TerrainBufferBuilderMixin.end() and
 * consumed by CornerIndicatorPipeline to prove the data is genuinely usable by something other
 * than the code that wrote it - not just internally self-consistent (already proven by step 2's
 * vertex-count parity check).
 */
public final class BlockIdSample {

    private static final AtomicInteger VALUE = new AtomicInteger(Integer.MIN_VALUE);

    public static void tryCapture(int id) {
        VALUE.compareAndSet(Integer.MIN_VALUE, id);
    }

    public static boolean hasSample() {
        return VALUE.get() != Integer.MIN_VALUE;
    }

    public static int get() {
        return VALUE.get();
    }

    private BlockIdSample() {}
}
