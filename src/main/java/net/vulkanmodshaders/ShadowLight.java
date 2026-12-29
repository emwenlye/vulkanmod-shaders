package net.vulkanmodshaders;

import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Real light-space transform for the shadow pass, replacing the fixed clip-space triangles used
 * to prove the depth-only render target itself. The sun direction is built from the exact
 * formula vanilla's own LevelRenderer.renderSky uses to position the sun sprite (confirmed by
 * decompiling it, not guessed): poseStack.mulPose(Axis.YP.rotationDegrees(-90));
 * poseStack.mulPose(Axis.XP.rotationDegrees(level.getTimeOfDay(f) * 360)); with the sun quad
 * drawn at local +Y - so the world-space sun direction is those two rotations applied to
 * (0, 1, 0). Using Mojang's own Axis class directly (public API) rather than reimplementing the
 * rotation by hand removes any risk of getting the axis order or sign convention wrong.
 */
public final class ShadowLight {

    // Widened from the original 20/100 (sized for one 16-block section) now that the shadow mesh
    // can combine up to TerrainPositionSample.MAX_SECTIONS sections, which load order doesn't
    // guarantee are close together - enough headroom (a handful of chunks each way) to make
    // clipping real captured geometry out of the frustum unlikely without chasing an exact bound.
    private static final float ORTHO_HALF_SIZE = 64f;
    private static final float LIGHT_DISTANCE = 200f;
    private static final Logger LOGGER = LoggerFactory.getLogger("vulkanmod-shaders");
    private static final AtomicInteger LOG_COUNT = new AtomicInteger();

    public static Matrix4f computeViewProjection() {
        Minecraft minecraft = Minecraft.getInstance();
        Level level = minecraft.level;
        float timeOfDay = level != null ? level.getTimeOfDay(1.0f) : 0f;

        Quaternionf rotation = Axis.YP.rotationDegrees(-90f).mul(Axis.XP.rotationDegrees(timeOfDay * 360f));
        Vector3f sunDirection = rotation.transform(new Vector3f(0f, 1f, 0f));

        Vector3f eye = new Vector3f(sunDirection).mul(LIGHT_DISTANCE);
        Vector3f center = new Vector3f(0f, 0f, 0f);
        Vector3f up = Math.abs(sunDirection.y) > 0.99f ? new Vector3f(0f, 0f, 1f) : new Vector3f(0f, 1f, 0f);

        Matrix4f view = new Matrix4f().lookAt(eye, center, up);
        Matrix4f projection = new Matrix4f().ortho(
                -ORTHO_HALF_SIZE, ORTHO_HALF_SIZE, -ORTHO_HALF_SIZE, ORTHO_HALF_SIZE,
                1f, LIGHT_DISTANCE * 2f);

        // Logged every ~5 seconds (at 60fps), same spirit as Phase 4's uniform logging: the sun
        // direction has a known plausible range (a unit vector, y-component swinging between -1
        // and 1 over a full day) and should visibly change between log lines as time passes -
        // a mistake in the rotation formula or its application would very likely produce either
        // an implausible vector or one that never changes, not just a NaN.
        if (LOG_COUNT.incrementAndGet() % 300 == 1) {
            LOGGER.info("[vulkanmod_shaders] Shadow light: timeOfDay={} sunDirection=({}, {}, {}) length={}",
                    timeOfDay, sunDirection.x, sunDirection.y, sunDirection.z, sunDirection.length());
        }

        return projection.mul(view);
    }

    private ShadowLight() {}
}
