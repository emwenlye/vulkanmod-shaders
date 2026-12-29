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
 * The "read" half of the shadow-pass proof: samples ShadowMapPass's depth texture and draws it
 * as a grayscale visualization. Unlike the offscreen depth render, this only writes to the main
 * color framebuffer, which is exactly what VulkanMod's existing Pipeline.Builder/PipelineConfig/
 * GraphicsPipeline already supports fully - no custom Vulkan code needed here, same pattern as
 * MrtCompositePipeline reading back MultiTargetOffscreenPass's color attachments.
 */
public final class ShadowMapViewPipeline {

    private static final String SHADER_DIR = "/assets/vulkanmod_shaders/shaders/shadow_view/shadow_view";

    private static GraphicsPipeline pipeline;

    public static void draw() {
        ShadowMapPass.ensureRendered();

        if (pipeline == null) {
            pipeline = create();
        }

        VTextureSelector.bindTexture(0, ShadowMapPass.depthTexture());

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

    private static GraphicsPipeline create() {
        Pipeline.Builder builder = new Pipeline.Builder(CustomVertexFormat.NONE, "vulkanmod_shaders_shadow_view");

        JsonObject config = readJson(SHADER_DIR + ".json");
        PipelineConfig pipelineConfig = PipelineConfig.fromJson("shadow_view", config);
        builder.applyConfig(pipelineConfig);

        builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER, readText(SHADER_DIR + ".vsh"));
        builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER, readText(SHADER_DIR + ".fsh"));

        return builder.createGraphicsPipeline();
    }

    private static String readText(String path) {
        try (InputStream in = ShadowMapViewPipeline.class.getResourceAsStream(path)) {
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

    private ShadowMapViewPipeline() {}
}
