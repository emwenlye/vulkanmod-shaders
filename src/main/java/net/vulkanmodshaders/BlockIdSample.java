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

    /**
     * Returns true only for the caller that actually won the race to set the sample - multiple
     * builder threads can both pass a "has a sample been captured yet?" check before either
     * calls this, so the boolean result (not a separate check beforehand) is the only way to
     * know which caller's value actually stuck.
     */
    public static boolean tryCapture(int id) {
        return VALUE.compareAndSet(Integer.MIN_VALUE, id);
    }

    public static boolean hasSample() {
        return VALUE.get() != Integer.MIN_VALUE;
    }

    public static int get() {
        return VALUE.get();
    }

    private BlockIdSample() {}
}
