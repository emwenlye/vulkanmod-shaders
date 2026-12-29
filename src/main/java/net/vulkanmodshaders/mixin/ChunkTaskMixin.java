package net.vulkanmodshaders.mixin;

import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.build.task.ChunkTask;
import net.vulkanmodshaders.SectionOriginHolder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Exposes ChunkTask's own `section` field (its real RenderSection, declared directly on this
 * class, so @Shadow resolves cleanly here unlike attempting it on the BuildTask subclass) via
 * SectionOriginHolder, for BuildTaskMixin to read the section's real world-space origin.
 */
@Mixin(value = ChunkTask.class, remap = false)
public abstract class ChunkTaskMixin implements SectionOriginHolder {

    @Shadow @Final protected RenderSection section;

    @Override
    public RenderSection vulkanmodShaders$getSection() {
        return this.section;
    }
}
