#version 450

// Phase 1b: five color outputs in one draw, written to five separate attachments in one render
// pass - matching BSL's documented maximum simultaneous DRAWBUFFERS target count. Still
// something VulkanMod's own GraphicsPipeline/RenderPass cannot do today (hardcoded to exactly
// one color attachment).
layout(location = 0) out vec4 outColor0;
layout(location = 1) out vec4 outColor1;
layout(location = 2) out vec4 outColor2;
layout(location = 3) out vec4 outColor3;
layout(location = 4) out vec4 outColor4;

void main() {
    outColor0 = vec4(1.0, 0.0, 0.0, 1.0);
    outColor1 = vec4(0.0, 1.0, 0.0, 1.0);
    outColor2 = vec4(0.0, 0.0, 1.0, 1.0);
    outColor3 = vec4(1.0, 1.0, 0.0, 1.0);
    outColor4 = vec4(0.0, 1.0, 1.0, 1.0);
}
