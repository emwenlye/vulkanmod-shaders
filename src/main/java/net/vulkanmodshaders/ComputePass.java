package net.vulkanmodshaders;

import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.memory.MemoryTypes;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * Phase 5, first slice: a real Vulkan compute pipeline - genuinely new infrastructure, not just a
 * new graphics pipeline shape like everything built so far. BSL's own shadowcomp.csh needs this
 * (confirmed from the original plan's survey of BSL's real file set), and VulkanMod itself has no
 * compute pipeline support at all to extend (confirmed: no VK_SHADER_STAGE_COMPUTE/
 * ComputePipeline/vkCreateComputePipelines reference anywhere in its decompiled source) - this is
 * entirely new, raw-Vulkan machinery, the same situation as the shadow pass's depth-only render
 * pass.
 *
 * SPIRVUtils.compileShader already supports ShaderKind.COMPUTE_SHADER (confirmed by reading its
 * source: shaderc's own compute-shader kind constant, wired through identically to how
 * vertex/fragment shaders already compile in this project) - no new shader-compilation machinery
 * needed, just a new pipeline type to feed it into.
 *
 * This is also the first descriptor set built from scratch in this project - every previous
 * custom pipeline used either push constants (ShadowMapPass) or VulkanMod's own sampler
 * convenience layer (PipelineConfig.fromJson + VTextureSelector, for MrtCompositePipeline/
 * ShadowMapViewPipeline) - confirmed by reading Pipeline.Builder's full source that it only
 * supports addUBO/addImageDescriptor, nothing for an arbitrary storage buffer. A compute shader's
 * output has to reach a later stage through an actual descriptor binding; there's no equivalent
 * of "just bind a vertex buffer" for one.
 *
 * Deliberately narrow first proof, scoped even narrower than the depth-only shadow pass's first
 * slice was: prove the compute dispatch and descriptor set themselves work, verified by a delayed
 * CPU-side readback, rather than also building a second raw graphics pipeline sharing VulkanMod's
 * main render pass in the same increment (real compatibility risk - matching its exact
 * attachment/subpass layout without miscounting color/depth attachments - that deserves its own
 * slice once this foundational piece is confirmed). The output buffer uses host-coherent memory
 * (MemoryTypes.HOST_MEM) specifically so the CPU can read it directly without a copy step; reading
 * back only after a generous number of frames have passed (not a real GPU fence/wait - a
 * deliberate, documented simplification for a one-shot debug readback, not correctness-critical
 * production behavior) all but guarantees the dispatch has long since finished.
 */
public final class ComputePass {

    private static final String SHADER_PATH = "/assets/vulkanmod_shaders/shaders/compute_test/compute_test.comp";
    public static final int ELEMENT_COUNT = 16;
    private static final int BUFFER_SIZE_BYTES = ELEMENT_COUNT * Float.BYTES;
    private static final int READBACK_DELAY_FRAMES = 120;

    private static final Logger LOGGER = LoggerFactory.getLogger("vulkanmod-shaders");

    private static Buffer outputBuffer;
    private static boolean dispatched = false;
    private static boolean readBack = false;
    private static int framesSinceDispatch = 0;

    public static void ensureRan() {
        if (!dispatched) {
            dispatch();
            dispatched = true;
            return;
        }
        if (readBack) {
            return;
        }
        framesSinceDispatch++;
        if (framesSinceDispatch >= READBACK_DELAY_FRAMES) {
            readBack = true;
            logReadback();
        }
    }

    private static void dispatch() {
        outputBuffer = new Buffer("vulkanmod_shaders compute test output",
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, MemoryTypes.HOST_MEM);
        outputBuffer.createBuffer(BUFFER_SIZE_BYTES);

        long descriptorSetLayout = createDescriptorSetLayout();
        long descriptorPool = createDescriptorPool();
        long descriptorSet = createDescriptorSet(descriptorSetLayout, descriptorPool);

        long pipelineLayout = createPipelineLayout(descriptorSetLayout);
        long shaderModule = createShaderModule();
        long pipeline = createComputePipeline(pipelineLayout, shaderModule);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBuffer commandBuffer = Renderer.getCommandBuffer();

            // Same reason as every other offscreen/compute-adjacent pass in this project
            // (ShadowMapPass, MultiTargetOffscreenPass): vkCmdDispatch is not legal inside an
            // active render pass - VulkanMod's own main render pass is open on this exact command
            // buffer at this point in the frame, so it must be suspended first.
            Renderer.getInstance().endRenderPass(commandBuffer);

            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            LongBuffer sets = stack.longs(descriptorSet);
            vkCmdBindDescriptorSets(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, sets, null);
            vkCmdDispatch(commandBuffer, 1, 1, 1);

            // Resume the main render pass so the rest of this frame (and VulkanMod's own eventual
            // Renderer.endFrame() -> mainPass.end()) finds the state it expects - same pattern as
            // ShadowMapPass/MultiTargetOffscreenPass.
            Renderer.getInstance().getMainPass().rebindMainTarget();
        }
    }

    private static void logReadback() {
        long ptr = outputBuffer.getDataPtr();
        boolean allMatch = true;
        float[] values = new float[ELEMENT_COUNT];
        for (int i = 0; i < ELEMENT_COUNT; i++) {
            values[i] = MemoryUtil.memGetFloat(ptr + (long) i * Float.BYTES);
            float expected = i * 0.1f;
            if (Math.abs(values[i] - expected) > 1.0e-5f) {
                allMatch = false;
            }
        }
        LOGGER.info("[vulkanmod_shaders] Compute test readback ({}): {}",
                allMatch ? "OK, matches expected i*0.1 for every element" : "MISMATCH",
                java.util.Arrays.toString(values));
    }

    private static long createDescriptorSetLayout() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(1, stack);
            bindings.get(0)
                    .binding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);

            VkDescriptorSetLayoutCreateInfo layoutInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack);
            layoutInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO);
            layoutInfo.pBindings(bindings);

            LongBuffer pLayout = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateDescriptorSetLayout(Vulkan.getVkDevice(), layoutInfo, null, pLayout),
                    "Failed to create vulkanmod_shaders compute test descriptor set layout");
            return pLayout.get(0);
        }
    }

    private static long createDescriptorPool() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(1, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(1);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack);
            poolInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO);
            poolInfo.pPoolSizes(poolSizes);
            poolInfo.maxSets(1);

            LongBuffer pPool = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateDescriptorPool(Vulkan.getVkDevice(), poolInfo, null, pPool),
                    "Failed to create vulkanmod_shaders compute test descriptor pool");
            return pPool.get(0);
        }
    }

    private static long createDescriptorSet(long layout, long pool) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack);
            allocInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO);
            allocInfo.descriptorPool(pool);
            allocInfo.pSetLayouts(stack.longs(layout));

            LongBuffer pSet = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkAllocateDescriptorSets(Vulkan.getVkDevice(), allocInfo, pSet),
                    "Failed to allocate vulkanmod_shaders compute test descriptor set");
            long set = pSet.get(0);

            VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack);
            bufferInfo.get(0).buffer(outputBuffer.getId()).offset(0).range(BUFFER_SIZE_BYTES);

            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
            write.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(set)
                    .dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1)
                    .pBufferInfo(bufferInfo);

            vkUpdateDescriptorSets(Vulkan.getVkDevice(), write, null);
            return set;
        }
    }

    private static long createPipelineLayout(long descriptorSetLayout) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack);
            layoutInfo.sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO);
            layoutInfo.pSetLayouts(stack.longs(descriptorSetLayout));

            LongBuffer pLayout = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreatePipelineLayout(Vulkan.getVkDevice(), layoutInfo, null, pLayout),
                    "Failed to create vulkanmod_shaders compute test pipeline layout");
            return pLayout.get(0);
        }
    }

    private static long createShaderModule() {
        String source = readText(SHADER_PATH);
        SPIRVUtils.SPIRV spirv = SPIRVUtils.compileShader("compute_test.comp", source, SPIRVUtils.ShaderKind.COMPUTE_SHADER);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkShaderModuleCreateInfo createInfo = VkShaderModuleCreateInfo.calloc(stack);
            createInfo.sType(VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO);
            createInfo.pCode(spirv.bytecode());

            LongBuffer pShaderModule = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateShaderModule(Vulkan.getVkDevice(), createInfo, null, pShaderModule),
                    "Failed to create vulkanmod_shaders compute test shader module");
            return pShaderModule.get(0);
        }
    }

    private static long createComputePipeline(long pipelineLayout, long shaderModule) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer entryPoint = stack.UTF8("main");

            VkPipelineShaderStageCreateInfo stageInfo = VkPipelineShaderStageCreateInfo.calloc(stack);
            stageInfo.sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO);
            stageInfo.stage(VK_SHADER_STAGE_COMPUTE_BIT);
            stageInfo.module(shaderModule);
            stageInfo.pName(entryPoint);

            VkComputePipelineCreateInfo.Buffer pipelineInfo = VkComputePipelineCreateInfo.calloc(1, stack);
            pipelineInfo.get(0)
                    .sType(VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO)
                    .stage(stageInfo)
                    .layout(pipelineLayout)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pPipeline = stack.mallocLong(1);
            Vulkan.checkResult(
                    vkCreateComputePipelines(Vulkan.getVkDevice(), VK_NULL_HANDLE, pipelineInfo, null, pPipeline),
                    "Failed to create vulkanmod_shaders compute test pipeline");
            return pPipeline.get(0);
        }
    }

    private static String readText(String path) {
        try (var in = ComputePass.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled resource: " + path);
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new RuntimeException("Failed to read " + path, e);
        }
    }

    private ComputePass() {}
}
