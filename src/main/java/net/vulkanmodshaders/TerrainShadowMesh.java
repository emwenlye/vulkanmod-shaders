package net.vulkanmodshaders;

import net.vulkanmod.vulkan.memory.MemoryTypes;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

import static org.lwjgl.vulkan.VK10.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT;

/**
 * Feeding real terrain into the shadow pass, step 2: a real GPU vertex buffer built once from
 * TerrainPositionSample's captured real section positions, replacing ShadowMapPass's fixed
 * test-triangle array.
 *
 * Reuses VulkanMod's own Buffer/MemoryTypes abstractions (found by reading the decompiled
 * net.vulkanmod.vulkan.memory package) rather than hand-rolling raw vkAllocateMemory/memory-type
 * discovery - Buffer.createBuffer()+copyBuffer() already handles that correctly, the same way
 * VulkanImage.builder() was reused for the shadow depth image itself instead of writing new image
 * allocation code.
 *
 * The captured positions are section-relative (confirmed from the real logged range, x/z in
 * [0,16], y bounded within the section) - not world-absolute. Shifted by -8 on x/z (matching the
 * already-proven test triangles' centering convention) so the mesh sits roughly centered in the
 * existing ortho frustum instead of occupying only one quadrant of it.
 */
public final class TerrainShadowMesh {

    private static Buffer vertexBuffer;
    private static int vertexCount;
    private static boolean built = false;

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
        if (!TerrainPositionSample.hasSample()) {
            return;
        }
        built = true;

        int count = TerrainPositionSample.vertexCount();
        float[] positions = TerrainPositionSample.positions();
        vertexCount = count;

        int byteSize = count * 3 * Float.BYTES;
        FloatBuffer data = MemoryUtil.memAllocFloat(count * 3);
        for (int i = 0; i < count; i++) {
            data.put(positions[i * 3] - 8f);
            data.put(positions[i * 3 + 1]);
            data.put(positions[i * 3 + 2] - 8f);
        }
        data.flip();

        vertexBuffer = new Buffer("vulkanmod_shaders terrain shadow vertices",
                VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, MemoryTypes.HOST_MEM);
        vertexBuffer.createBuffer(byteSize);
        vertexBuffer.copyBuffer(MemoryUtil.memByteBuffer(data), byteSize);

        MemoryUtil.memFree(data);
    }

    private TerrainShadowMesh() {}
}
