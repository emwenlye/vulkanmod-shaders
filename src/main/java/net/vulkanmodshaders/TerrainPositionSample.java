package net.vulkanmodshaders;

import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Feeding real terrain into the shadow pass, step 3: captures up to MAX_SECTIONS distinct
 * compiled sections (not just one, as the earlier single-sample version did), each with its real
 * positions AND its real world-space origin (from CurrentSectionOrigin, set by BuildTaskMixin) -
 * enough to place multiple sections correctly relative to each other instead of just proving one
 * section's geometry on its own.
 *
 * Thread-safe via a simple claim-a-slot pattern: AtomicInteger.getAndIncrement() hands each
 * racing builder thread a distinct index with no retry loop needed; a thread that draws an index
 * past the cap just does nothing; AtomicReferenceArray gives proper cross-thread visibility for
 * the slot writes themselves (a plain array could let another thread see a stale/half-written
 * reference under the JVM's memory model).
 *
 * Deduplicated by section origin, not just by call count - a real run showed why this matters:
 * each render type (solid, cutout, cutout_mipped, translucent, tripwire) gets its own
 * TerrainBufferBuilder per section, and tryCapture() fires once per buffer that exceeds the
 * vertex threshold, not once per section. Without deduplication, a single busy section can win
 * most or all of the MAX_SECTIONS slots with its own different render-type buffers before any
 * other section gets a chance - confirmed from a real log where 5 of 6 captured "sections" turned
 * out to share the exact same origin. SEEN_ORIGINS makes only the first buffer from a given
 * origin actually claim a slot, so the slots are spent on genuinely distinct sections instead.
 */
public final class TerrainPositionSample {

    public static final int MAX_SECTIONS = 6;

    private static final AtomicInteger NEXT_INDEX = new AtomicInteger(0);
    private static final AtomicReferenceArray<Section> SECTIONS = new AtomicReferenceArray<>(MAX_SECTIONS);
    private static final Set<Origin> SEEN_ORIGINS = ConcurrentHashMap.newKeySet();

    public record Section(float[] positions, int vertexCount, int originX, int originY, int originZ) {}

    private record Origin(int x, int y, int z) {}

    /**
     * Returns true only if this call actually claimed a slot for a genuinely new section's
     * origin and stored its data - false if MAX_SECTIONS have already been claimed, or if a
     * different render-type buffer from this same section's origin already claimed a slot first.
     */
    public static boolean tryCapture(float[] sourcePositions, int vertexCount) {
        if (isFull()) {
            return false;
        }
        int[] origin = CurrentSectionOrigin.get();
        if (!SEEN_ORIGINS.add(new Origin(origin[0], origin[1], origin[2]))) {
            return false;
        }
        int index = NEXT_INDEX.getAndIncrement();
        if (index >= MAX_SECTIONS) {
            return false;
        }
        SECTIONS.set(index, new Section(
                Arrays.copyOf(sourcePositions, vertexCount * 3), vertexCount, origin[0], origin[1], origin[2]));
        return true;
    }

    public static boolean hasAnySample() {
        return sectionCount() > 0;
    }

    public static boolean isFull() {
        return sectionCount() >= MAX_SECTIONS;
    }

    public static int sectionCount() {
        int claimed = Math.min(NEXT_INDEX.get(), MAX_SECTIONS);
        // A slot can be claimed (NEXT_INDEX already advanced) before its Section is actually
        // stored - only count slots that have genuinely finished writing.
        int count = 0;
        for (int i = 0; i < claimed; i++) {
            if (SECTIONS.get(i) != null) {
                count++;
            } else {
                break;
            }
        }
        return count;
    }

    public static Section section(int i) {
        return SECTIONS.get(i);
    }

    private TerrainPositionSample() {}
}
