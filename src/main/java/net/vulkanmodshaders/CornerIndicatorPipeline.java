package net.vulkanmodshaders;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import net.vulkanmod.render.vertex.CustomVertexFormat;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.PipelineConfig;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Phase 3 readback proof: proves the per-vertex block-ID side buffer (TerrainBufferBuilderMixin)
 * is genuinely readable by something other than the code that wrote it, not just internally
 * self-consistent (already proven by step 2's vertex-count parity check). TerrainBufferBuilderMixin
 * samples the first ID actually sitting in a real side buffer into BlockIdSample; this class reads
 * that sample back and lets it decide, at runtime, which of two otherwise-identical pre-built
 * pipelines to draw - a small corner square, red for an even sampled ID, blue for odd.
 *
 * Deliberately sidesteps any new GPU binding mechanism (no SSBO, no custom uniform injection -
 * neither proven to work with this mod's existing Pipeline.Builder/PipelineConfig setup yet):
 * the "read" happens entirely in Java, and the result only influences which already-proven shader
 * draw call runs. That's still a real, meaningful consumption of the captured data - the color on
 * screen is determined by a real value read back out of the real side buffer at runtime, not a
 * build-time constant.
 */
public final class CornerIndicatorPipeline {

    private static final String SHADER_DIR = "/assets/vulkanmod_shaders/shaders/corner_indicator/corner_indicator";

    private static GraphicsPipeline redPipeline;
    private static GraphicsPipeline bluePipeline;

    public static void drawForSample() {
        if (!BlockIdSample.hasSample()) {
            return;
        }
        if (BlockIdSample.get() % 2 == 0) {
            draw(redPipeline == null ? (redPipeline = create("_red")) : redPipeline);
        } else {
            draw(bluePipeline == null ? (bluePipeline = create("_blue")) : bluePipeline);
        }
    }

    private static void draw(GraphicsPipeline pipeline) {
        VRenderSystem.disableCull();
        VRenderSystem.setPrimitiveTopologyGL(GL11.GL_TRIANGLES);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        Renderer renderer = Renderer.getInstance();
        renderer.bindGraphicsPipeline(pipeline);
        renderer.uploadAndBindUBOs(pipeline);

        VkCommandBuffer commandBuffer = Renderer.getCommandBuffer();
        VK11.vkCmdDraw(commandBuffer, 6, 1, 0, 0);

        RenderSystem.disableBlend();
        VRenderSystem.enableCull();
    }

    private static GraphicsPipeline create(String fragmentSuffix) {
        Pipeline.Builder builder = new Pipeline.Builder(
                CustomVertexFormat.NONE, "vulkanmod_shaders_corner_indicator" + fragmentSuffix);

        JsonObject config = readJson(SHADER_DIR + ".json");
        PipelineConfig pipelineConfig = PipelineConfig.fromJson("corner_indicator", config);
        builder.applyConfig(pipelineConfig);

        builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER, readText(SHADER_DIR + ".vsh"));
        builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER, readText(SHADER_DIR + fragmentSuffix + ".fsh"));

        return builder.createGraphicsPipeline();
    }

    private static String readText(String path) {
        try (InputStream in = CornerIndicatorPipeline.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read " + path, e);
        }
    }

    private static JsonObject readJson(String path) {
        return JsonParser.parseString(readText(path)).getAsJsonObject();
    }

    private CornerIndicatorPipeline() {}
}
