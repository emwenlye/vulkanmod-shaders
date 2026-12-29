package net.vulkanmodshaders.mixin;

import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.build.task.BuildTask;
import net.vulkanmod.render.chunk.build.task.CompileResult;
import net.vulkanmod.render.chunk.build.thread.BuilderResources;
import net.vulkanmodshaders.CurrentSectionOrigin;
import net.vulkanmodshaders.SectionOriginHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Feeding real terrain into the shadow pass, step 3: records each section's real world-space
 * origin before its compile runs, via CurrentSectionOrigin - a thread-local bridge to
 * TerrainBufferBuilderMixin's existing capture point, which has no section reference of its own.
 *
 * Found by reading BuildTask.compile()'s real decompiled body: it builds
 * `class_2338 startBlockPos = new class_2338(this.section.xOffset(), this.section.yOffset(),
 * this.section.zOffset())` - the section's real world block coordinate - and separately computes
 * each block's position for BlockRenderer as `blockPos & 0xF` (confirmed: exactly matches the
 * section-relative [0,16] range already observed in the real captured position logs).
 *
 * `section` is declared on `ChunkTask` (BuildTask's superclass), not BuildTask itself - a
 * @Shadow attempt directly on this mixin triggered a real Mixin annotation-processor warning
 * ("Cannot find target for @Shadow field"), so it's read instead via SectionOriginHolder
 * (ChunkTaskMixin, mixed into ChunkTask where the field is actually declared) - the same
 * duck-interface pattern already proven for cross-class communication elsewhere in this project.
 */
@Mixin(value = BuildTask.class, remap = false)
public class BuildTaskMixin {

    @Inject(method = "compile", at = @At("HEAD"))
    private void vulkanmodShaders$captureSectionOrigin(
            float camX, float camY, float camZ, BuilderResources builderResources,
            CallbackInfoReturnable<CompileResult> cir) {
        RenderSection section = ((SectionOriginHolder) this).vulkanmodShaders$getSection();
        CurrentSectionOrigin.set(section.xOffset(), section.yOffset(), section.zOffset());
    }
}
