package net.vulkanmodshaders;

/**
 * Bridges a real section's world-space origin (known only inside BuildTask.compile(), via its
 * RenderSection field) to TerrainBufferBuilderMixin's capture point deep inside
 * TerrainBufferBuilder.end() - these run on the same worker thread, synchronously, within one
 * section's compile, so a plain ThreadLocal is enough: BuildTaskMixin sets it once per section at
 * the start of compile(), and it's still correct by the time end() fires later in that same
 * thread's call stack, well before that thread could start compiling a different section.
 */
public final class CurrentSectionOrigin {

    private static final ThreadLocal<int[]> ORIGIN = ThreadLocal.withInitial(() -> new int[3]);

    public static void set(int x, int y, int z) {
        int[] origin = ORIGIN.get();
        origin[0] = x;
        origin[1] = y;
        origin[2] = z;
    }

    public static int[] get() {
        return ORIGIN.get();
    }

    private CurrentSectionOrigin() {}
}
