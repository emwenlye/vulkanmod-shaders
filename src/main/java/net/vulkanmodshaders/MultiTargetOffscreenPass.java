package net.vulkanmodshaders;

import net.minecraft.client.Minecraft;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.framebuffer.Framebuffer;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * Phase 1a proof of concept: a render pass with TWO color attachments written in a single draw
 * call - something VulkanMod's own RenderPass/GraphicsPipeline/Framebuffer classes cannot do
 * (RenderPass hardcodes exactly one color attachment at the VkAttachmentDescription/
 * VkSubpassDescription level, GraphicsPipeline hardcodes exactly one
 * VkPipelineColorBlendAttachmentState, and Framebuffer.Builder explicitly rejects more than one
 * color attachment with Validate.isTrue(colorAttachments <= 1, "Not supported") - all confirmed
 * by decompiling the actual installed jar).
 *
 * This writes none of VulkanMod's own classes. It's a small, self-contained, parallel
 * implementation using raw LWJGL Vulkan calls against handles VulkanMod already exposes
 * (the device via Vulkan.getVkDevice(), the active command buffer via Renderer.getCommandBuffer()),
 * modeled closely on VulkanMod's own RenderPass.createRenderPass()/GraphicsPipeline's pipeline
 * creation, decompiled from the real jar, as a reference.
 *
 * Renders once (the content is static) and keeps the two resulting textures around for
 * {@link MrtCompositePipeline} to sample every frame.
 */
public final class MultiTargetOffscreenPass {

    private static final String SHADER_DIR = "/assets/vulkanmod_shaders/shaders/mrt_offscreen/mrt_offscreen";

    private static VulkanImage colorA;
    private static VulkanImage colorB;
    private static boolean rendered = false;

    public static VulkanImage colorA() {
        return colorA;
    }

    public static VulkanImage colorB() {
        return colorB;
    }

    public static void ensureRendered() {
        if (rendered) {
            return;
        }
        rendered = true;

        var window = Minecraft.getInstance().getWindow();
        int width = window.getWidth();
        int height = window.getHeight();

        colorA = VulkanImage.builder(width, height)
                .setName("vulkanmod_shaders MRT test A")
                .setFormat(Framebuffer.DEFAULT_FORMAT)
                .setUsage(VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT
                        | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)
                .setLinearFiltering(true)
                .setClamp(true)
                .createVulkanImage();

        colorB = VulkanImage.builder(width, height)
                .setName("vulkanmod_shaders MRT test B")
                .setFormat(Framebuffer.DEFAULT_FORMAT)
                .setUsage(VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT
                        | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)
                .setLinearFiltering(true)
                .setClamp(true)
                .createVulkanImage();

        long renderPass = createRenderPass();
        long framebuffer = createFramebuffer(renderPass, width, height);
        long pipelineLayout = createEmptyPipelineLayout();
        long[] shaderModules = createShaderModules();
        long pipeline = createPipeline(renderPass, pipelineLayout, shaderModules[0], shaderModules[1]);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBuffer commandBuffer = Renderer.getCommandBuffer();

            // Critical: this runs mid-frame, while VulkanMod's own main render pass (covering
            // the whole frame, world + GUI) is still open on this exact command buffer. Vulkan
            // does not allow nesting vkCmdBeginRenderPass calls on one command buffer - doing so
            // anyway is what crashed inside the Intel driver (igvk64.dll) the first time this
            // ran. Suspend it first, exactly how VulkanMod's own DefaultMainPass.bindAsTexture()
            // does when it needs to do something else mid-frame, and resume it with
            // rebindMainTarget() before returning.
            Renderer.getInstance().endRenderPass(commandBuffer);

            VkClearValue.Buffer clearValues = VkClearValue.calloc(2, stack);
            clearValues.get(0).color().float32(stack.floats(0f, 0f, 0f, 1f));
            clearValues.get(1).color().float32(stack.floats(0f, 0f, 0f, 1f));

            VkRenderPassBeginInfo beginInfo = VkRenderPassBeginInfo.calloc(stack);
            beginInfo.sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO);
            beginInfo.renderPass(renderPass);
            beginInfo.framebuffer(framebuffer);
            VkRect2D renderArea = VkRect2D.calloc(stack);
            renderArea.offset().set(0, 0);
            renderArea.extent().set(width, height);
            beginInfo.renderArea(renderArea);
            beginInfo.pClearValues(clearValues);

            vkCmdBeginRenderPass(commandBuffer, beginInfo, VK_SUBPASS_CONTENTS_INLINE);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack);
            viewport.x(0f).y(0f).width((float) width).height((float) height).minDepth(0f).maxDepth(1f);
            vkCmdSetViewport(commandBuffer, 0, viewport);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
            scissor.offset().set(0, 0);
            scissor.extent().set(width, height);
            vkCmdSetScissor(commandBuffer, 0, scissor);

            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
            vkCmdDraw(commandBuffer, 3, 1, 0, 0);

            vkCmdEndRenderPass(commandBuffer);

            // The render pass's own finalLayout transition already moved both images to
            // SHADER_READ_ONLY_OPTIMAL - this just keeps VulkanImage's own bookkeeping field
            // consistent, matching the pattern VulkanMod's own RenderPass.endRenderPass() uses.
            colorA.setCurrentLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            colorB.setCurrentLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            // Resume the main render pass so the rest of this frame (and VulkanMod's own
            // eventual Renderer.endFrame() -> mainPass.end()) finds the state it expects.
            Renderer.getInstance().getMainPass().rebindMainTarget();
        }

        // One-time resources: the pipeline/layout/shader modules/render pass/framebuffer are not
        // needed again since this only ever renders once. Deliberately not freed here - Phase 1a
        // is a proof of concept, not production cleanup, and this runs exactly once per game
        // session.
    }

    private static long createRenderPass() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(2, stack);
            for (int i = 0; i < 2; i++) {
                attachments.get(i)
                        .format(Framebuffer.DEFAULT_FORMAT)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            }

            VkAttachmentReference.Buffer colorRefs = VkAttachmentReference.calloc(2, stack);
            colorRefs.get(0).attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            colorRefs.get(1).attachment(1).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS);
            subpass.colorAttachmentCount(2);
            subpass.pColorAttachments(colorRefs);

            VkSubpassDependency.Buffer dependency = VkSubpassDependency.calloc(1, stack);
            dependency.get(0)
                    .srcSubpass(0)
                    .dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack);
            renderPassInfo.sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO);
            renderPassInfo.pAttachments(attachments);
            renderPassInfo.pSubpasses(subpass);
            renderPassInfo.pDependencies(dependency);

            LongBuffer pRenderPass = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateRenderPass(Vulkan.getVkDevice(), renderPassInfo, null, pRenderPass),
                    "Failed to create vulkanmod_shaders MRT test render pass");
            return pRenderPass.get(0);
        }
    }

    private static long createFramebuffer(long renderPass, int width, int height) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer attachments = stack.longs(colorA.getImageView(), colorB.getImageView());

            VkFramebufferCreateInfo framebufferInfo = VkFramebufferCreateInfo.calloc(stack);
            framebufferInfo.sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO);
            framebufferInfo.renderPass(renderPass);
            framebufferInfo.pAttachments(attachments);
            framebufferInfo.width(width);
            framebufferInfo.height(height);
            framebufferInfo.layers(1);

            LongBuffer pFramebuffer = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateFramebuffer(Vulkan.getVkDevice(), framebufferInfo, null, pFramebuffer),
                    "Failed to create vulkanmod_shaders MRT test framebuffer");
            return pFramebuffer.get(0);
        }
    }

    private static long createEmptyPipelineLayout() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack);
            layoutInfo.sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO);

            LongBuffer pLayout = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreatePipelineLayout(Vulkan.getVkDevice(), layoutInfo, null, pLayout),
                    "Failed to create vulkanmod_shaders MRT test pipeline layout");
            return pLayout.get(0);
        }
    }

    private static long[] createShaderModules() {
        String vsh = readText(SHADER_DIR + ".vsh");
        String fsh = readText(SHADER_DIR + ".fsh");

        SPIRVUtils.SPIRV vertSpirv = SPIRVUtils.compileShader("mrt_offscreen.vsh", vsh, SPIRVUtils.ShaderKind.VERTEX_SHADER);
        SPIRVUtils.SPIRV fragSpirv = SPIRVUtils.compileShader("mrt_offscreen.fsh", fsh, SPIRVUtils.ShaderKind.FRAGMENT_SHADER);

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
                    "Failed to create vulkanmod_shaders MRT test shader module");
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

            // No vertex buffer - same as the full-screen-triangle trick used throughout.
            VkPipelineVertexInputStateCreateInfo vertexInputInfo = VkPipelineVertexInputStateCreateInfo.calloc(stack);
            vertexInputInfo.sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);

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

            // One blend-attachment-state per color attachment - this is the exact spot
            // GraphicsPipeline.createGraphicsPipeline() hardcodes to calloc(1, ...).
            VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachments = VkPipelineColorBlendAttachmentState.calloc(2, stack);
            for (int i = 0; i < 2; i++) {
                colorBlendAttachments.get(i)
                        .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                        .blendEnable(false);
            }

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack);
            colorBlending.sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO);
            colorBlending.logicOpEnable(false);
            colorBlending.pAttachments(colorBlendAttachments);
            colorBlending.blendConstants(stack.floats(0f, 0f, 0f, 0f));

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack);
            depthStencil.sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO);
            depthStencil.depthTestEnable(false);
            depthStencil.depthWriteEnable(false);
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
                    "Failed to create vulkanmod_shaders MRT test pipeline");
            return pPipeline.get(0);
        }
    }

    private static String readText(String path) {
        try (var in = MultiTargetOffscreenPass.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled resource: " + path);
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new RuntimeException("Failed to read " + path, e);
        }
    }

    private MultiTargetOffscreenPass() {}
}
