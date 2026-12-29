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
import net.vulkanmod.vulkan.texture.VTextureSelector;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The "read many, write one" half of Phase 1b: composites MultiTargetOffscreenPass's five
 * textures onto the main screen. Unlike the offscreen pass, this only writes ONE color
 * attachment (the main framebuffer), which is exactly what VulkanMod's existing
 * Pipeline.Builder/PipelineConfig/GraphicsPipeline already supports fully - no custom Vulkan
 * code needed here, same approach as Phase 0's TintPipeline.
 */
public final class MrtCompositePipeline {

    private static final String SHADER_DIR = "/assets/vulkanmod_shaders/shaders/mrt_composite/mrt_composite";

    private static GraphicsPipeline pipeline;

    public static void draw() {
        MultiTargetOffscreenPass.ensureRendered();

        if (pipeline == null) {
            pipeline = create();
        }

        for (int i = 0; i < MultiTargetOffscreenPass.COUNT; i++) {
            VTextureSelector.bindTexture(i, MultiTargetOffscreenPass.color(i));
        }

        VRenderSystem.disableCull();
        VRenderSystem.setPrimitiveTopologyGL(GL11.GL_TRIANGLES);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        Renderer renderer = Renderer.getInstance();
        renderer.bindGraphicsPipeline(pipeline);
        renderer.uploadAndBindUBOs(pipeline);

        VkCommandBuffer commandBuffer = Renderer.getCommandBuffer();
        VK11.vkCmdDraw(commandBuffer, 3, 1, 0, 0);

        RenderSystem.disableBlend();
        VRenderSystem.enableCull();
    }

    private static GraphicsPipeline create() {
        Pipeline.Builder builder = new Pipeline.Builder(CustomVertexFormat.NONE, "vulkanmod_shaders_mrt_composite");

        JsonObject config = readJson(SHADER_DIR + ".json");
        PipelineConfig pipelineConfig = PipelineConfig.fromJson("mrt_composite", config);
        builder.applyConfig(pipelineConfig);

        builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER, readText(SHADER_DIR + ".vsh"));
        builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER, readText(SHADER_DIR + ".fsh"));

        return builder.createGraphicsPipeline();
    }

    private static String readText(String path) {
        try (InputStream in = MrtCompositePipeline.class.getResourceAsStream(path)) {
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

    private MrtCompositePipeline() {}
}
