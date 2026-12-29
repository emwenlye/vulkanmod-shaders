package net.vulkanmodshaders;

import net.vulkanmod.render.chunk.RenderSection;

/**
 * Duck interface exposing ChunkTask's own `section` field (its real RenderSection) to
 * BuildTaskMixin. Mixing @Shadow directly onto BuildTaskMixin for this field triggered a real
 * Mixin annotation-processor warning ("Cannot find target for @Shadow field in ... BuildTask") -
 * the field is declared on ChunkTask, BuildTask's superclass, not BuildTask itself, and Mixin's
 * shadow matching for the `@Mixin(BuildTask.class)` target didn't resolve it there. Rather than
 * risk relying on uncertain cross-superclass @Shadow resolution, this exposes it via the same
 * duck-interface pattern already proven elsewhere in this project (BlockIdHolder,
 * QuadAttributeHolder): ChunkTaskMixin mixes into ChunkTask itself (where the field really lives,
 * so its own @Shadow resolves cleanly) and implements this interface; since BuildTask extends
 * ChunkTask, every BuildTask instance is also a SectionOriginHolder once woven.
 */
public interface SectionOriginHolder {
    RenderSection vulkanmodShaders$getSection();
}
