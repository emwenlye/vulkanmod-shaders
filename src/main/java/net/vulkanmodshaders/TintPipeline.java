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
 * Phase 0 proof of concept: a brand new Vulkan graphics pipeline, built entirely from this
 * mod's own resources via VulkanMod's own Pipeline.Builder/PipelineConfig (the same classes
 * VulkanMod uses internally for its "basic" pipelines - see PipelineManager in its source),
 * drawn as one extra full-screen pass. No VulkanMod source is modified.
 */
public final class TintPipeline {

    private static final String SHADER_DIR = "/assets/vulkanmod_shaders/shaders/tint/tint";

    private static GraphicsPipeline pipeline;

    public static void draw() {
        if (pipeline == null) {
            pipeline = create();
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
        Pipeline.Builder builder = new Pipeline.Builder(CustomVertexFormat.NONE, "vulkanmod_shaders_tint");

        JsonObject config = readJson(SHADER_DIR + ".json");
        PipelineConfig pipelineConfig = PipelineConfig.fromJson("tint", config);
        builder.applyConfig(pipelineConfig);

        builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER, readText(SHADER_DIR + ".vsh"));
        builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER, readText(SHADER_DIR + ".fsh"));

        return builder.createGraphicsPipeline();
    }

    private static String readText(String path) {
        try (InputStream in = TintPipeline.class.getResourceAsStream(path)) {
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

    private TintPipeline() {}
}
