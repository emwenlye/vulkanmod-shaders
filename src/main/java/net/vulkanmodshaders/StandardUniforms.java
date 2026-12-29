package net.vulkanmodshaders;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;

/**
 * Phase 4, first slice: real per-frame standard uniform data (a tiny proof subset - just a
 * continuously increasing time value and the real camera position - not Iris's actual ~100
 * uniform set yet), written into a small native buffer each frame for
 * StandardUniformsPipeline's ManualUBO to copy into the GPU.
 *
 * Two vec4-sized fields (32 bytes total), deliberately avoiding std140's float/vec3 alignment
 * padding rules for this first proof - correctness of the full standard-uniform layout is later
 * work, this is about proving the custom-UBO data path itself works end to end.
 */
public final class StandardUniforms {

    private static final int SIZE_BYTES = 32;
    private static final long START_NANOS = System.nanoTime();

    private static long bufferPtr;

    public static long ptr() {
        if (bufferPtr == 0) {
            bufferPtr = MemoryUtil.nmemAlloc(SIZE_BYTES);
        }
        return bufferPtr;
    }

    public static int sizeBytes() {
        return SIZE_BYTES;
    }

    public static void writeCurrent() {
        long p = ptr();

        float elapsedSeconds = (System.nanoTime() - START_NANOS) / 1.0e9f;
        MemoryUtil.memPutFloat(p, elapsedSeconds);
        MemoryUtil.memPutFloat(p + 4, 0f);
        MemoryUtil.memPutFloat(p + 8, 0f);
        MemoryUtil.memPutFloat(p + 12, 0f);

        Vec3 cameraPos = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        MemoryUtil.memPutFloat(p + 16, (float) cameraPos.x);
        MemoryUtil.memPutFloat(p + 20, (float) cameraPos.y);
        MemoryUtil.memPutFloat(p + 24, (float) cameraPos.z);
        MemoryUtil.memPutFloat(p + 28, 0f);
    }

    private StandardUniforms() {}
}
