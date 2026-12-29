package net.vulkanmodshaders.mixin;

import net.vulkanmod.vulkan.util.DrawUtil;
import net.vulkanmodshaders.ComputePass;
import net.vulkanmodshaders.CornerIndicatorPipeline;
import net.vulkanmodshaders.LegacyTestPipeline;
import net.vulkanmodshaders.MrtCompositePipeline;
import net.vulkanmodshaders.ShadowMapViewPipeline;
import net.vulkanmodshaders.StandardUniformsPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Injects into VulkanMod's own DrawUtil.blitToScreen() - a method belonging to this mod's own
 * dependency, not a vanilla method VulkanMod itself also targets - so this doesn't compete with
 * any of VulkanMod's own mixins for the same injection point (that's exactly the kind of
 * conflict that caused the earlier TextureUtil crashes in this session). blitToScreen() runs
 * once per frame, right before the frame ends and the render pass that's been open for the
 * whole frame (world + GUI) is closed, so injecting at TAIL draws on top of everything already
 * rendered this frame while that render pass is still open.
 */
@Mixin(value = DrawUtil.class, remap = false)
public class DrawUtilMixin {

    @Inject(method = "blitToScreen", at = @At("TAIL"))
    private static void vulkanmodShaders$drawTint(CallbackInfo ci) {
        MrtCompositePipeline.draw();
        LegacyTestPipeline.draw();
        CornerIndicatorPipeline.drawForSample();
        StandardUniformsPipeline.draw();
        ShadowMapViewPipeline.draw();
        ComputePass.ensureRan();
    }
}
