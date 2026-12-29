#version 450

// Phase 1a: the actual multi-render-target test. Two color outputs in one draw, written to two
// separate attachments in one render pass - this is what VulkanMod's own GraphicsPipeline/
// RenderPass cannot do today (hardcoded to exactly one color attachment).
layout(location = 0) out vec4 outColorA;
layout(location = 1) out vec4 outColorB;

void main() {
    outColorA = vec4(1.0, 0.0, 0.0, 1.0);
    outColorB = vec4(0.0, 1.0, 0.0, 1.0);
}
