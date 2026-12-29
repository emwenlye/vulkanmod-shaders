#version 450

// Named Sampler0 to match VTextureSelector.getTextureIdx's fixed, hardcoded list of recognized
// sampler names (confirmed by reading its source after a real crash from using an arbitrary
// name "ShadowMap" - it isn't a free-form string, PipelineConfig.parseSamplerNode looks it up
// via VTextureSelector.getTextureIdx(name), and an unrecognized name resolves to imageIdx=-1,
// which ImageDescriptor's constructor then rejects with an IllegalArgumentException).
layout(binding = 0) uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    // Visualize the raw depth value as grayscale. If sampling genuinely reads back what was
    // rendered, this should show three distinct vertical bands of different brightness (closer
    // to the near plane = smaller depth = darker, under this pipeline's reversed depthCompareOp
    // of LESS with a standard 0=near/1=far clip-space convention), not a single flat value.
    float depth = texture(Sampler0, texCoord).r;
    fragColor = vec4(vec3(depth), 1.0);
}
