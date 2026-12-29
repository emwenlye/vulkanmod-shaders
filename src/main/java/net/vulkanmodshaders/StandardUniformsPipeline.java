package net.vulkanmodshaders;

import com.mojang.blaze3d.systems.RenderSystem;
import net.vulkanmod.render.vertex.CustomVertexFormat;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import net.vulkanmod.vulkan.shader.descriptor.ManualUBO;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Phase 4, first slice: proves a custom UBO this mod writes real per-frame data into (not one of
 * VulkanMod's own auto-populated standard uniforms) actually reaches a shader. Built via
 * Pipeline.Builder directly rather than PipelineConfig.fromJson's "ManualUBOs" JSON option -
 * tracing that path (PipelineConfig.parseManualUboNode -> Pipeline.Builder.parseUboNode's empty-
 * uniforms branch) shows it constructs a plain UBO, not an actual ManualUBO instance, so it
 * wouldn't give this mod anywhere to write data into. Constructing the ManualUBO directly and
 * adding it via Builder.addUBO(...) is the real extension point the class is for.
 */
public final class StandardUniformsPipeline {

    private static final String SHADER_DIR =
            "/assets/vulkanmod_shaders/shaders/standard_uniforms_test/standard_uniforms_test";
    private static final int UBO_BINDING = 0;
    private static final int FRAGMENT_STAGE = 16;

    private static GraphicsPipeline pipeline;
    private static ManualUBO manualUbo;

    public static void draw() {
        if (pipeline == null) {
            pipeline = create();
        }

        StandardUniforms.writeCurrent();
        manualUbo.setSrc(StandardUniforms.ptr(), StandardUniforms.sizeBytes());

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
        Pipeline.Builder builder = Pipeline.builder(CustomVertexFormat.NONE, "vulkanmod_shaders_standard_uniforms_test");

        manualUbo = new ManualUBO(UBO_BINDING, FRAGMENT_STAGE, StandardUniforms.sizeBytes() / 4);
        builder.addUBO(manualUbo);

        builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER, readText(SHADER_DIR + ".vsh"));
        builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER, readText(SHADER_DIR + ".fsh"));

        return builder.createGraphicsPipeline();
    }

    private static String readText(String path) {
        try (InputStream in = StandardUniformsPipeline.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read " + path, e);
        }
    }

    private StandardUniformsPipeline() {}
}
