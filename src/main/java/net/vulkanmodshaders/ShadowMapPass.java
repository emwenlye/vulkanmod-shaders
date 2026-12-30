package net.vulkanmodshaders;

import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * Phase 4, shadow pass: a depth-only offscreen render, the first piece of real shadow-map
 * infrastructure. VulkanMod's own RenderPass/Framebuffer classes were checked first (decompiled
 * source) and confirmed to have no depth-only support at all, not just an untested gap:
 * RenderPass.createRenderPass() unconditionally dereferences colorAttachmentInfo.finalLayout in
 * its subpass-dependency setup with no null check, and Framebuffer.createFramebuffer() has an
 * explicit `else { throw new IllegalStateException(); }` branch for when there's a depth
 * attachment but no color one. Same situation as Phase 1a/1b's MRT work: VulkanMod's own classes
 * don't support what's needed, so this is a small, self-contained, parallel render
 * pass/framebuffer/pipeline using raw LWJGL Vulkan calls, modeled closely on
 * MultiTargetOffscreenPass.
 *
 * Renders three fixed world-space triangles (still not real scene geometry - nothing feeds that
 * in yet) from a real, per-frame light-space transform (ShadowLight, built from the actual
 * current sun direction) into the shadow map every frame, not just once - the light direction
 * changes with time of day, so a one-shot render (as the first slice proved the depth-only
 * target itself with) would go stale. The light matrix is supplied via a push constant rather
 * than a UBO - simplest option for a single 64-byte value that changes every frame and has no
 * other consumer yet.
 */
public final class ShadowMapPass {

    private static final String SHADER_DIR = "/assets/vulkanmod_shaders/shaders/shadow_offscreen/shadow_offscreen";
    private static final int SIZE = 1024;

    private static VulkanImage depthImage;
    private static long renderPass;
    private static long framebuffer;
    private static long pipelineLayout;
    private static long pipeline;
    private static boolean created = false;

    public static VulkanImage depthTexture() {
        return depthImage;
    }

    public static void render() {
        if (!created) {
            create();
            created = true;
        }

        Matrix4f lightViewProjection = ShadowLight.computeViewProjection();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBuffer commandBuffer = Renderer.getCommandBuffer();

            // Same reason as Phase 1a/1b: this runs mid-frame, while VulkanMod's own main render
            // pass is still open on this command buffer, and Vulkan does not allow nesting
            // vkCmdBeginRenderPass calls. Suspend and resume around this offscreen pass.
            Renderer.getInstance().endRenderPass(commandBuffer);

            VkClearValue.Buffer clearValues = VkClearValue.calloc(1, stack);
            clearValues.get(0).depthStencil().set(1.0f, 0);

            VkRenderPassBeginInfo beginInfo = VkRenderPassBeginInfo.calloc(stack);
            beginInfo.sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO);
            beginInfo.renderPass(renderPass);
            beginInfo.framebuffer(framebuffer);
            VkRect2D renderArea = VkRect2D.calloc(stack);
            renderArea.offset().set(0, 0);
            renderArea.extent().set(SIZE, SIZE);
            beginInfo.renderArea(renderArea);
            beginInfo.pClearValues(clearValues);

            vkCmdBeginRenderPass(commandBuffer, beginInfo, VK_SUBPASS_CONTENTS_INLINE);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack);
            viewport.x(0f).y(0f).width((float) SIZE).height((float) SIZE).minDepth(0f).maxDepth(1f);
            vkCmdSetViewport(commandBuffer, 0, viewport);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
            scissor.offset().set(0, 0);
            scissor.extent().set(SIZE, SIZE);
            vkCmdSetScissor(commandBuffer, 0, scissor);

            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);

            FloatBuffer matrixBuffer = stack.mallocFloat(16);
            lightViewProjection.get(matrixBuffer);
            vkCmdPushConstants(commandBuffer, pipelineLayout, VK_SHADER_STAGE_VERTEX_BIT, 0, matrixBuffer);

            // Real terrain, once a section's worth of real positions has been captured
            // (TerrainPositionSample) and turned into an actual GPU vertex buffer
            // (TerrainShadowMesh) - until then, nothing is drawn this frame (the depth target
            // just stays cleared), rather than falling back to the old synthetic triangles,
            // since the real sample is expected within the first second of a world loading.
            TerrainShadowMesh.ensureBuilt();
            if (TerrainShadowMesh.isReady()) {
                LongBuffer vertexBuffers = stack.longs(TerrainShadowMesh.vertexBufferId());
                LongBuffer offsets = stack.longs(0L);
                vkCmdBindVertexBuffers(commandBuffer, 0, vertexBuffers, offsets);
                vkCmdDraw(commandBuffer, TerrainShadowMesh.vertexCount(), 1, 0, 0);
            }

            vkCmdEndRenderPass(commandBuffer);

            depthImage.setCurrentLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            Renderer.getInstance().getMainPass().rebindMainTarget();
        }
    }

    private static void create() {
        // Deliberately NOT Vulkan.getDefaultDepthFormat(): that's hardware/settings-dependent
        // (DeviceManager.findDepthFormat(), confirmed by reading its source) and can resolve to a
        // combined depth+stencil format (VK_FORMAT_D24_UNORM_S8_UINT/D32_SFLOAT_S8_UINT) on some
        // GPUs - VulkanImage.getAspect() then bakes a combined DEPTH+STENCIL aspect mask into the
        // image view. Sampling that combined aspect through a plain sampler2D (as
        // ShadowMapViewPipeline's fragment shader does, to visualize raw depth) is invalid Vulkan
        // usage - only the depth aspect should be isolated and sampled - and drivers differ in how
        // forgiving they are about it (confirmed as the real cause of a user report: this read back
        // correctly on an Intel GPU but came back as solid black on an NVIDIA one, consistent with
        // NVIDIA commonly preferring the combined format while Intel picked a pure-depth one).
        // VK_FORMAT_D32_SFLOAT is a pure depth format (no stencil, aspect = depth-only) and is
        // guaranteed depth-stencil-attachment support on every Vulkan-compliant GPU - the standard,
        // vendor-safe choice for a sampled shadow map for exactly this reason. This image is this
        // mod's own, separate from VulkanMod's shared main depth buffer, so nothing requires it to
        // match VulkanMod's own (format-ambiguous) default.
        depthImage = VulkanImage.builder(SIZE, SIZE)
                .setName("vulkanmod_shaders shadow map test")
                .setFormat(VK_FORMAT_D32_SFLOAT)
                .setUsage(VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT
                        | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                .setLinearFiltering(false)
                .setClamp(true)
                .createVulkanImage();

        renderPass = createRenderPass();
        framebuffer = createFramebuffer(renderPass);
        pipelineLayout = createPipelineLayout();
        long[] shaderModules = createShaderModules();
        pipeline = createPipeline(renderPass, pipelineLayout, shaderModules[0], shaderModules[1]);

        // Resources above are one-time, deliberately not freed - this is a proof of concept, not
        // production cleanup. render() itself now runs every frame (the light direction changes
        // with time of day), unlike Phase 1b's one-shot MRT render.
    }

    private static long createRenderPass() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);
            attachments.get(0)
                    .format(VK_FORMAT_D32_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkAttachmentReference.Buffer depthRef = VkAttachmentReference.calloc(1, stack);
            depthRef.get(0).attachment(0).layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS);
            subpass.colorAttachmentCount(0);
            subpass.pDepthStencilAttachment(depthRef.get(0));

            VkSubpassDependency.Buffer dependency = VkSubpassDependency.calloc(1, stack);
            dependency.get(0)
                    .srcSubpass(0)
                    .dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack);
            renderPassInfo.sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO);
            renderPassInfo.pAttachments(attachments);
            renderPassInfo.pSubpasses(subpass);
            renderPassInfo.pDependencies(dependency);

            LongBuffer pRenderPass = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateRenderPass(Vulkan.getVkDevice(), renderPassInfo, null, pRenderPass),
                    "Failed to create vulkanmod_shaders shadow map render pass");
            return pRenderPass.get(0);
        }
    }

    private static long createFramebuffer(long renderPass) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer attachments = stack.longs(depthImage.getImageView());

            VkFramebufferCreateInfo framebufferInfo = VkFramebufferCreateInfo.calloc(stack);
            framebufferInfo.sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO);
            framebufferInfo.renderPass(renderPass);
            framebufferInfo.pAttachments(attachments);
            framebufferInfo.width(SIZE);
            framebufferInfo.height(SIZE);
            framebufferInfo.layers(1);

            LongBuffer pFramebuffer = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateFramebuffer(Vulkan.getVkDevice(), framebufferInfo, null, pFramebuffer),
                    "Failed to create vulkanmod_shaders shadow map framebuffer");
            return pFramebuffer.get(0);
        }
    }

    private static long createPipelineLayout() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPushConstantRange.Buffer pushConstants = VkPushConstantRange.calloc(1, stack);
            pushConstants.get(0)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT)
                    .offset(0)
                    .size(64);

            VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack);
            layoutInfo.sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO);
            layoutInfo.pPushConstantRanges(pushConstants);

            LongBuffer pLayout = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreatePipelineLayout(Vulkan.getVkDevice(), layoutInfo, null, pLayout),
                    "Failed to create vulkanmod_shaders shadow map pipeline layout");
            return pLayout.get(0);
        }
    }

    private static long[] createShaderModules() {
        String vsh = readText(SHADER_DIR + ".vsh");
        String fsh = readText(SHADER_DIR + ".fsh");

        SPIRVUtils.SPIRV vertSpirv = SPIRVUtils.compileShader("shadow_offscreen.vsh", vsh, SPIRVUtils.ShaderKind.VERTEX_SHADER);
        SPIRVUtils.SPIRV fragSpirv = SPIRVUtils.compileShader("shadow_offscreen.fsh", fsh, SPIRVUtils.ShaderKind.FRAGMENT_SHADER);

        return new long[] { createShaderModule(vertSpirv.bytecode()), createShaderModule(fragSpirv.bytecode()) };
    }

    private static long createShaderModule(ByteBuffer spirvCode) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkShaderModuleCreateInfo createInfo = VkShaderModuleCreateInfo.calloc(stack);
            createInfo.sType(VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO);
            createInfo.pCode(spirvCode);

            LongBuffer pShaderModule = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateShaderModule(Vulkan.getVkDevice(), createInfo, null, pShaderModule),
                    "Failed to create vulkanmod_shaders shadow map shader module");
            return pShaderModule.get(0);
        }
    }

    private static long createPipeline(long renderPass, long pipelineLayout, long vertModule, long fragModule) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer entryPoint = stack.UTF8("main");

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vertModule)
                    .pName(entryPoint);
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(fragModule)
                    .pName(entryPoint);

            // A single vec3 position attribute - real terrain positions (TerrainShadowMesh),
            // tightly packed, no color/UV/normal needed for a depth-only pass.
            VkVertexInputBindingDescription.Buffer bindingDescription = VkVertexInputBindingDescription.calloc(1, stack);
            bindingDescription.get(0)
                    .binding(0)
                    .stride(3 * Float.BYTES)
                    .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

            VkVertexInputAttributeDescription.Buffer attributeDescription = VkVertexInputAttributeDescription.calloc(1, stack);
            attributeDescription.get(0)
                    .location(0)
                    .binding(0)
                    .format(VK_FORMAT_R32G32B32_SFLOAT)
                    .offset(0);

            VkPipelineVertexInputStateCreateInfo vertexInputInfo = VkPipelineVertexInputStateCreateInfo.calloc(stack);
            vertexInputInfo.sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);
            vertexInputInfo.pVertexBindingDescriptions(bindingDescription);
            vertexInputInfo.pVertexAttributeDescriptions(attributeDescription);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack);
            inputAssembly.sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO);
            inputAssembly.topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
            inputAssembly.primitiveRestartEnable(false);

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack);
            viewportState.sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO);
            viewportState.viewportCount(1);
            viewportState.scissorCount(1);

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack);
            rasterizer.sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO);
            rasterizer.depthClampEnable(false);
            rasterizer.rasterizerDiscardEnable(false);
            rasterizer.polygonMode(VK_POLYGON_MODE_FILL);
            rasterizer.lineWidth(1f);
            rasterizer.cullMode(VK_CULL_MODE_NONE);
            rasterizer.frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE);
            rasterizer.depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack);
            multisampling.sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO);
            multisampling.sampleShadingEnable(false);
            multisampling.rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            // No color attachments at all in this render pass - zero-length, not omitted,
            // since VkPipelineColorBlendStateCreateInfo still needs a valid (possibly empty)
            // attachment array matching the subpass's colorAttachmentCount(0).
            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack);
            colorBlending.sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO);
            colorBlending.logicOpEnable(false);
            colorBlending.pAttachments(VkPipelineColorBlendAttachmentState.calloc(0, stack));
            colorBlending.blendConstants(stack.floats(0f, 0f, 0f, 0f));

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack);
            depthStencil.sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO);
            depthStencil.depthTestEnable(true);
            depthStencil.depthWriteEnable(true);
            depthStencil.depthCompareOp(VK_COMPARE_OP_LESS);
            depthStencil.stencilTestEnable(false);

            VkPipelineDynamicStateCreateInfo dynamicStates = VkPipelineDynamicStateCreateInfo.calloc(stack);
            dynamicStates.sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO);
            dynamicStates.pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            pipelineInfo.sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO);
            pipelineInfo.pStages(shaderStages);
            pipelineInfo.pVertexInputState(vertexInputInfo);
            pipelineInfo.pInputAssemblyState(inputAssembly);
            pipelineInfo.pViewportState(viewportState);
            pipelineInfo.pRasterizationState(rasterizer);
            pipelineInfo.pMultisampleState(multisampling);
            pipelineInfo.pDepthStencilState(depthStencil);
            pipelineInfo.pColorBlendState(colorBlending);
            pipelineInfo.pDynamicState(dynamicStates);
            pipelineInfo.layout(pipelineLayout);
            pipelineInfo.renderPass(renderPass);
            pipelineInfo.subpass(0);
            pipelineInfo.basePipelineHandle(VK_NULL_HANDLE);
            pipelineInfo.basePipelineIndex(-1);

            LongBuffer pPipeline = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateGraphicsPipelines(Vulkan.getVkDevice(), VK_NULL_HANDLE, pipelineInfo, null, pPipeline),
                    "Failed to create vulkanmod_shaders shadow map pipeline");
            return pPipeline.get(0);
        }
    }

    private static String readText(String path) {
        try (var in = ShadowMapPass.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled resource: " + path);
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new RuntimeException("Failed to read " + path, e);
        }
    }

    private ShadowMapPass() {}
}
