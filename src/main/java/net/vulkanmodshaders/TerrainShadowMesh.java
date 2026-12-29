package net.vulkanmodshaders;

import net.vulkanmod.vulkan.memory.MemoryTypes;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.FloatBuffer;

import static org.lwjgl.vulkan.VK10.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT;

/**
 * Feeding real terrain into the shadow pass, step 3: a real GPU vertex buffer combining
 * TerrainPositionSample's multiple captured sections (not just one, as the earlier version did),
 * placed correctly relative to each other using their real world-space origins.
 *
 * Reuses VulkanMod's own Buffer/MemoryTypes abstractions (found by reading the decompiled
 * net.vulkanmod.vulkan.memory package) rather than hand-rolling raw vkAllocateMemory/memory-type
 * discovery - Buffer.createBuffer()+copyBuffer() already handles that correctly, the same way
 * VulkanImage.builder() was reused for the shadow depth image itself instead of writing new image
 * allocation code.
 *
 * Each section's captured positions are section-relative ([0,16] on every axis, confirmed from
 * the real logged range) - not world-absolute. Combining sections correctly means adding each
 * one's own real origin (CurrentSectionOrigin, captured via BuildTaskMixin) before placing it
 * into the shared mesh: worldPos = sectionOrigin + localPos. The first captured section's origin
 * is used as this mesh's own local reference point (subtracted back out of every vertex, sections
 * included), keeping the resulting coordinates small and centered near the ortho frustum's
 * origin rather than working in raw (and potentially far-from-zero) world coordinates.
 */
public final class TerrainShadowMesh {

    // Waiting indefinitely for MAX_SECTIONS to fill risks never building at all in a small/sparse
    // world; waiting this many ensureBuilt() calls (driven by ShadowMapPass.render(), once per
    // frame) gives real sections time to accumulate without blocking forever on a full set.
    private static final int MAX_WAIT_FRAMES = 120;

    private static final Logger LOGGER = LoggerFactory.getLogger("vulkanmod-shaders");

    private static Buffer vertexBuffer;
    private static int vertexCount;
    private static boolean built = false;
    private static int waitedFrames = 0;

    public static boolean isReady() {
        return built;
    }

    public static long vertexBufferId() {
        return vertexBuffer.getId();
    }

    public static int vertexCount() {
        return vertexCount;
    }

    public static void ensureBuilt() {
        if (built) {
            return;
        }
        waitedFrames++;
        boolean readyToBuild = TerrainPositionSample.isFull()
                || (TerrainPositionSample.hasAnySample() && waitedFrames >= MAX_WAIT_FRAMES);
        if (!readyToBuild) {
            return;
        }
        built = true;

        int sectionCount = TerrainPositionSample.sectionCount();
        TerrainPositionSample.Section reference = TerrainPositionSample.section(0);
        int refX = reference.originX(), refY = reference.originY(), refZ = reference.originZ();

        int totalVertices = 0;
        for (int s = 0; s < sectionCount; s++) {
            totalVertices += TerrainPositionSample.section(s).vertexCount();
        }
        vertexCount = totalVertices;

        int byteSize = totalVertices * 3 * Float.BYTES;
        FloatBuffer data = MemoryUtil.memAllocFloat(totalVertices * 3);
        for (int s = 0; s < sectionCount; s++) {
            TerrainPositionSample.Section section = TerrainPositionSample.section(s);
            float offsetX = (section.originX() - refX);
            float offsetY = (section.originY() - refY);
            float offsetZ = (section.originZ() - refZ);
            float[] positions = section.positions();
            for (int i = 0; i < section.vertexCount(); i++) {
                data.put(positions[i * 3] + offsetX);
                data.put(positions[i * 3 + 1] + offsetY);
                data.put(positions[i * 3 + 2] + offsetZ);
            }
        }
        data.flip();

        vertexBuffer = new Buffer("vulkanmod_shaders terrain shadow vertices",
                VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, MemoryTypes.HOST_MEM);
        vertexBuffer.createBuffer(byteSize);
        vertexBuffer.copyBuffer(MemoryUtil.memByteBuffer(data), byteSize);

        MemoryUtil.memFree(data);

        LOGGER.info("[vulkanmod_shaders] Terrain shadow mesh built: {} sections, {} total vertices, "
                        + "reference origin=({}, {}, {})",
                sectionCount, totalVertices, refX, refY, refZ);
    }

    private TerrainShadowMesh() {}
}
