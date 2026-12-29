#version 450

// Phase 4 proof: VmsStandardUniforms is a ManualUBO this mod writes real per-frame data into
// from Java (StandardUniforms.writeCurrent()) - not one of VulkanMod's own auto-populated
// uniforms. Every field is a full vec4/ivec4 (16 bytes) even where only one component is real
// data - deliberately wasteful, but it makes std140 packing trivially correct (no manual
// alignment arithmetic for mixed int/float/vec3 fields) while this is still a proof, not
// optimized for size.
layout(binding = 0) uniform VmsStandardUniforms {
    ivec4 vmsFrameCounter;
    ivec4 vmsIsEyeInWater;
    ivec4 vmsMoonPhase;
    ivec4 vmsWorldTime;
    vec4 vmsFrameTimeCounter;
    vec4 vmsNear;
    vec4 vmsFar;
    vec4 vmsRainStrength;
    vec4 vmsScreenBrightness;
    vec4 vmsTimeAngle;
    vec4 vmsViewSize;
    vec4 vmsCameraPos;
};

layout(location = 0) out vec4 fragColor;

void main() {
    // Combine several real values into one signal: a continuous time-driven cycle (proves
    // per-frame updates reach the shader at all, same as the first slice's test did), with
    // timeAngle and rainStrength each nudging it - both real, both change only when real game
    // state actually changes (time of day, weather), unlike frameTimeCounter which always moves.
    float t = vmsFrameTimeCounter.x;
    float shift = t * 0.3 + vmsTimeAngle.x * 2.0 + vmsRainStrength.x * 0.5;
    vec3 color = 0.5 + 0.5 * cos(6.28318 * (shift + vec3(0.0, 0.333, 0.667)));
    fragColor = vec4(color, 0.9);
}
