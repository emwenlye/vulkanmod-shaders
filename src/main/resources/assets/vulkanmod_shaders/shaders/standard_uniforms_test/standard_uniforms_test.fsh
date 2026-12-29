#version 450

// Phase 4 proof: VmsStandardUniforms is a ManualUBO this mod writes real per-frame data into
// from Java (StandardUniforms.writeCurrent()) - not one of VulkanMod's own auto-populated
// uniforms. If this cycles colors over time AND shifts when the camera moves, real per-frame
// data is genuinely reaching the shader, not a build-time constant.
layout(binding = 0) uniform VmsStandardUniforms {
    vec4 vmsFrameData;
    vec4 vmsCameraPos;
};

layout(location = 0) out vec4 fragColor;

void main() {
    float t = vmsFrameData.x;
    float shift = t * 0.3 + vmsCameraPos.x * 0.05;
    vec3 color = 0.5 + 0.5 * cos(6.28318 * (shift + vec3(0.0, 0.333, 0.667)));
    fragColor = vec4(color, 0.9);
}
