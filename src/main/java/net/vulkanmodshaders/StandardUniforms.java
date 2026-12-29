package net.vulkanmodshaders;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase 4: real per-frame standard uniform data, written into a small native buffer each frame
 * for StandardUniformsPipeline's ManualUBO to copy into the GPU.
 *
 * Every field is padded to a full vec4/ivec4 (16 bytes), even plain scalars - this is wasteful
 * (192 bytes for 12 values that could std140-pack into far less) but makes the layout trivially
 * correct: N consecutive vec4-family fields are exactly N*16 bytes with zero padding between
 * them under std140, no matter the mix of int/float/vec2/vec3 semantics packed into each one's
 * unused components. Getting std140 packing "efficiently" right by hand (vec3's 16-byte
 * alignment but 12-byte size, scalars packing into the gaps afterward, etc.) is exactly the kind
 * of mistake that produces wrong values silently instead of a crash - not worth the risk for
 * this phase. Revisit if/when the real uniform count makes the waste actually matter.
 */
public final class StandardUniforms {

    private static final int FIELD_COUNT = 12;
    private static final int SIZE_BYTES = FIELD_COUNT * 16;
    private static final long START_NANOS = System.nanoTime();
    private static final Logger LOGGER = LoggerFactory.getLogger("vulkanmod-shaders");
    private static final AtomicInteger LOG_COUNT = new AtomicInteger();

    private static long bufferPtr;
    private static int frameCounter;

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
        Minecraft minecraft = Minecraft.getInstance();
        Level level = minecraft.level;

        int isEyeInWater = 0;
        int moonPhase = 0;
        int worldTime = 0;
        float rainStrength = 0f;
        float timeAngle = 0f;
        if (level != null) {
            FogType fluidInCamera = minecraft.gameRenderer.getMainCamera().getFluidInCamera();
            isEyeInWater = fluidInCamera == FogType.WATER ? 1 : fluidInCamera == FogType.LAVA ? 2 : 0;
            long dayTime = level.getDayTime();
            moonPhase = level.dimensionType().moonPhase(dayTime);
            worldTime = (int) (dayTime % 24000L);
            rainStrength = level.getRainLevel(1.0f);
            timeAngle = level.dimensionType().timeOfDay(dayTime);
        }

        float frameTimeCounter = (System.nanoTime() - START_NANOS) / 1.0e9f;
        float near = 0.05f;
        float far = minecraft.options.getEffectiveRenderDistance() * 16f;
        float screenBrightness = minecraft.options.gamma().get().floatValue();
        var window = minecraft.getWindow();
        float viewWidth = window.getWidth();
        float viewHeight = window.getHeight();
        Vec3 cameraPos = minecraft.gameRenderer.getMainCamera().getPosition();

        int i = 0;
        putInt(p, i++, frameCounter++);
        putInt(p, i++, isEyeInWater);
        putInt(p, i++, moonPhase);
        putInt(p, i++, worldTime);
        putFloat1(p, i++, frameTimeCounter);
        putFloat1(p, i++, near);
        putFloat1(p, i++, far);
        putFloat1(p, i++, rainStrength);
        putFloat1(p, i++, screenBrightness);
        putFloat1(p, i++, timeAngle);
        putFloat2(p, i++, viewWidth, viewHeight);
        putFloat3(p, i, (float) cameraPos.x, (float) cameraPos.y, (float) cameraPos.z);

        // Sanity-check logging, same spirit as Phase 3's: these values have known plausible
        // ranges (worldTime 0-24000, moonPhase 0-7, rainStrength/screenBrightness/timeAngle
        // 0-1ish) that a real std140 layout mistake - reading the wrong field's bytes - would
        // very likely violate, unlike a NaN/Infinity check which wouldn't catch "plausible but
        // wrong" values. Logged every ~5 seconds (at 60fps), not capped by count, since these
        // values are expected to visibly change over a session (unlike Phase 3's one-shot
        // samples) and a few hundred log lines over a long session is fine.
        if (LOG_COUNT.incrementAndGet() % 300 == 1) {
            LOGGER.info("[vulkanmod_shaders] Phase 4 uniforms: frameCounter={} isEyeInWater={} moonPhase={} worldTime={} "
                            + "frameTimeCounter={} near={} far={} rainStrength={} screenBrightness={} timeAngle={} "
                            + "viewSize=({}, {}) cameraPos=({}, {}, {})",
                    frameCounter, isEyeInWater, moonPhase, worldTime, frameTimeCounter, near, far, rainStrength,
                    screenBrightness, timeAngle, viewWidth, viewHeight, cameraPos.x, cameraPos.y, cameraPos.z);
        }
    }

    private static long fieldOffset(int index) {
        return index * 16L;
    }

    private static void putInt(long base, int index, int x) {
        long off = base + fieldOffset(index);
        MemoryUtil.memPutInt(off, x);
        MemoryUtil.memPutInt(off + 4, 0);
        MemoryUtil.memPutInt(off + 8, 0);
        MemoryUtil.memPutInt(off + 12, 0);
    }

    private static void putFloat1(long base, int index, float x) {
        long off = base + fieldOffset(index);
        MemoryUtil.memPutFloat(off, x);
        MemoryUtil.memPutFloat(off + 4, 0f);
        MemoryUtil.memPutFloat(off + 8, 0f);
        MemoryUtil.memPutFloat(off + 12, 0f);
    }

    private static void putFloat2(long base, int index, float x, float y) {
        long off = base + fieldOffset(index);
        MemoryUtil.memPutFloat(off, x);
        MemoryUtil.memPutFloat(off + 4, y);
        MemoryUtil.memPutFloat(off + 8, 0f);
        MemoryUtil.memPutFloat(off + 12, 0f);
    }

    private static void putFloat3(long base, int index, float x, float y, float z) {
        long off = base + fieldOffset(index);
        MemoryUtil.memPutFloat(off, x);
        MemoryUtil.memPutFloat(off + 4, y);
        MemoryUtil.memPutFloat(off + 8, z);
        MemoryUtil.memPutFloat(off + 12, 0f);
    }

    private StandardUniforms() {}
}
