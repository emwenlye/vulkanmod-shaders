#version 450

layout(binding = 0) uniform sampler2D ShadowMap;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    // Visualize the raw depth value as grayscale. If sampling genuinely reads back what was
    // rendered, this should show three distinct vertical bands of different brightness (closer
    // to the near plane = smaller depth = darker, under this pipeline's reversed depthCompareOp
    // of LESS with a standard 0=near/1=far clip-space convention), not a single flat value.
    float depth = texture(ShadowMap, texCoord).r;
    fragColor = vec4(vec3(depth), 1.0);
}
