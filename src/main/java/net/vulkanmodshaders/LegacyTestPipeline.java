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
 * Phase 2 in-game proof: runs LegacyGlslTranslator at runtime on a small synthetic (written for
 * this test, not BSL's - no copyright concern) legacy-style shader, then feeds the translated
 * GLSL through VulkanMod's own actual Pipeline.Builder/GraphicsPipeline -> shaderc path, exactly
 * like TintPipeline and MrtCompositePipeline already do. Closes the loop beyond the standalone
 * glslangValidator/spirv-val check LegacyGlslTranslator was proven against: this confirms the
 * translated output also compiles and renders through VulkanMod's real, in-process shaderc
 * binding, not just an external compiler.
 *
 * Deliberately narrow scope: only exercises the varying->in/out and gl_FragData[N]->named-output
 * rules, using the full-screen-triangle trick (no vertex buffer bound, CustomVertexFormat.NONE)
 * so the translated shader has zero vertex-attribute interface to get wrong - confirmed via
 * CustomVertexFormat.NONE's decompiled source that it declares zero pipeline vertex attributes,
 * so any shader-side "in" attribute here would be an interface mismatch. The attribute/
 * gl_Vertex/uniform-matrix rules are already proven at the compile level against real BSL source
 * (see LegacyGlslTranslator's own Javadoc); exercising those live needs real per-vertex data and
 * real UBO wiring, which is Phase 3/4's job.
 */
public final class LegacyTestPipeline {

    private static final String SHADER_DIR = "/assets/vulkanmod_shaders/shaders/legacy_test/legacy_test";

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
        Pipeline.Builder builder = new Pipeline.Builder(CustomVertexFormat.NONE, "vulkanmod_shaders_legacy_test");

        JsonObject config = readJson(SHADER_DIR + ".json");
        PipelineConfig pipelineConfig = PipelineConfig.fromJson("legacy_test", config);
        builder.applyConfig(pipelineConfig);

        String rawVsh = readText(SHADER_DIR + ".vsh");
        String rawFsh = readText(SHADER_DIR + ".fsh");

        builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER,
                LegacyGlslTranslator.translate(rawVsh, LegacyGlslTranslator.Stage.VERTEX));
        builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER,
                LegacyGlslTranslator.translate(rawFsh, LegacyGlslTranslator.Stage.FRAGMENT));

        return builder.createGraphicsPipeline();
    }

    private static String readText(String path) {
        try (InputStream in = LegacyTestPipeline.class.getResourceAsStream(path)) {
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

    private LegacyTestPipeline() {}
}
